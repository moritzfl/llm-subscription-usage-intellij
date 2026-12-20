package de.moritzf.quota.idea.completion

import de.moritzf.proxy.fim.FimContext

/** One editor, one suggestion. Keep only a short-lived match for typing and backspacing. */
internal class CompletionHistory(private val now: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private data class Last(
        val context: FimContext,
        val position: Int,
        val text: String,
        val at: Long,
        val sources: List<SourceVersion>,
    )

    private data class Dismissed(val before: String, val after: String, val position: Int)

    private var last: Last? = null
    private var dismissed: Dismissed? = null

    @Synchronized
    fun remember(
        context: FimContext,
        text: String,
        position: Int = context.prefix.length,
        sources: List<SourceVersion> = emptyList(),
    ) {
        if (text.isNotBlank()) last = Last(context, position, text, now(), sources)
    }

    @Synchronized
    fun hasSuggestion(): Boolean {
        val saved = last ?: return false
        if (now() - saved.at > 30_000 || saved.sources.any { !it.current() }) last = null
        return last != null
    }

    @Synchronized
    fun popup(context: FimContext, position: Int): String? {
        val saved = last ?: return null
        if (saved.sources.size != saved.context.extraFiles.size) return null
        return remaining(context.copy(extraFiles = saved.context.extraFiles), position)
    }

    @Synchronized
    fun remaining(context: FimContext, position: Int = context.prefix.length): String? {
        if (!hasSuggestion()) return null
        val saved = last ?: return null
        val original = saved.context
        if (context.copy(prefix = original.prefix) != original) return null
        val typed =
            continuation(original.prefix, context.prefix, position - saved.position) ?: return null
        if (!saved.text.startsWith(typed)) return null
        return saved.text.substring(typed.length).takeIf { it.isNotBlank() }
    }

    @Synchronized
    fun dismiss(before: String, after: String, position: Int = before.length) {
        last = null
        dismissed = Dismissed(before, after, position)
    }

    @Synchronized
    fun suppressed(
        context: FimContext,
        manual: Boolean,
        position: Int = context.prefix.length,
    ): Boolean {
        val (before, after, start) = dismissed ?: return false
        if (!manual && context.suffix == after && position - start in 0..3) {
            val typed = continuation(before, context.prefix, position - start)
            if (typed != null && '\n' !in typed) return true
        }
        dismissed = null
        return false
    }

    /** In a large file every typed character also drops one character from the left edge. */
    private fun continuation(before: String, prefix: String, count: Int): String? {
        if (count !in 0..prefix.length) return null
        val common = prefix.length - count
        val skipped = before.length - common
        if (skipped !in 0..count || !prefix.regionMatches(0, before, skipped, common)) return null
        return prefix.takeLast(count)
    }
}

internal class CompletionPacing {
    @Volatile private var latency = 0L

    fun observe(elapsedMillis: Long) {
        latency = if (latency == 0L) elapsedMillis else (3 * latency + elapsedMillis) / 4
    }

    fun delayMillis(manual: Boolean, frequent: Boolean): Long {
        if (manual) return 0
        val delay = if (latency == 0L) 350L else (150L + latency / 5).coerceIn(180, 850)
        return if (frequent) delay * 2 / 3 else delay
    }
}

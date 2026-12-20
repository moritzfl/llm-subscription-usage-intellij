package de.moritzf.quota.idea.completion

import de.moritzf.proxy.fim.CompletionSanitizer.unmatchedClosers
import de.moritzf.proxy.fim.FimContext
import de.moritzf.quota.idea.settings.CompletionPolicy

/** Reconcile the insertion with punctuation the editor has already paired at the caret. */
internal object InsertionFilter {
    fun shouldRequest(prefix: String, suffix: String, policy: CompletionPolicy): Boolean {
        if (prefix.isBlank()) return false
        return when (policy) {
            CompletionPolicy.CREATIVE -> true
            CompletionPolicy.BALANCED -> suffix.firstOrNull()?.isJavaIdentifierPart() != true
            CompletionPolicy.FOCUSED ->
                suffix.substringBefore('\n').trim().all { it in ")]};,'\"`" }
        }
    }

    fun apply(
        context: FimContext,
        suggestion: String,
        multiline: Boolean,
        policy: CompletionPolicy = CompletionPolicy.BALANCED,
    ): String {
        val suffix = context.suffix
        val rest = suffix.substringBefore('\n').trimEnd()
        val candidate =
            if (multiline && rest.isBlank()) suggestion else suggestion.substringBefore('\n')
        val limited =
            when (policy) {
                CompletionPolicy.CREATIVE -> candidate
                CompletionPolicy.BALANCED -> candidate.lineSequence().take(12).joinToString("\n")
                CompletionPolicy.FOCUSED ->
                    candidate.lineSequence().take(4).joinToString("\n").substringBefore("\n\n")
            }
        val text = limited.trimEnd()
        if (text.isEmpty()) return ""
        if (rest.isEmpty()) return trimEchoedLines(text, suffix)
        val unmatched = unmatchedClosers(text)
        for (size in minOf(128, text.length, rest.length) downTo 1) {
            val start = text.length - size
            if (!text.regionMatches(start, rest, 0, size)) continue
            val first = rest.first()
            if (first in ")]}" && start !in unmatched) continue
            if (
                first in "\"'`" &&
                    context.prefix.substringAfterLast('\n').hasOpenQuote(first) &&
                    !text.take(start).endsWith("\\")
            )
                return text.take(start)
            if (
                first in ")]};," ||
                    (size >= 3 &&
                        rest.first().isJavaIdentifierPart() &&
                        text.getOrNull(start - 1)?.isJavaIdentifierPart() != true)
            ) {
                return text.take(start)
            }
        }
        if (limited.endsWith(' ') && !rest.first().isWhitespace() && rest.first() !in ")]};,")
            return "$text "
        return text
    }

    private fun String.hasOpenQuote(delimiter: Char): Boolean {
        var open = false
        var escaped = false
        for (c in this) {
            if (c == delimiter && !escaped) open = !open
            escaped = !escaped && c == '\\'
        }
        return open
    }

    private fun trimEchoedLines(text: String, suffix: String): String {
        val nextLine = suffix.lineSequence().firstOrNull { it.isNotBlank() } ?: return text
        val next = nextLine.trim()
        val unmatched = unmatchedClosers(text)
        var offset = 0
        for (line in text.lineSequence()) {
            if (
                offset > 0 &&
                    line.trim() == next &&
                    (next.length >= 3 ||
                        (next.length == 1 &&
                            next.first() in ")]}" &&
                            line.length <= nextLine.length &&
                            offset + line.indexOf(next.first()) in unmatched))
            ) {
                return text.take(offset).trimEnd()
            }
            offset += line.length + 1
        }
        return text
    }
}

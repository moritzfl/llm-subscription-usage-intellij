package de.moritzf.quota.idea.completion

import de.moritzf.proxy.fim.FimContext

/** Bounded lexical fallback when an identifier is incomplete or indexes are unavailable. */
internal class RelatedSymbols(context: FimContext) {
    // Mask import declarations without shifting offsets so only nearby uses count toward relevance.
    private val before = maskImports(context.prefix.takeLast(3000))
    private val after = maskImports(context.suffix.take(512))
    private val nearby = symbols("$before $after")
    private val atCaret = symbols(before.takeLast(256) + " " + after.take(128))

    fun mentions(name: String) = name in nearby

    /** The receiver of a member access, including partial names such as `cart?.sub`. */
    fun receiverOffset(pos: Int): Int? {
        val near = before.takeLast(256)
        val receiver = memberAccess.find(near)?.groups?.get(1) ?: return null
        return pos - near.length + receiver.range.first
    }

    fun referenceOffsets(pos: Int, head: String) = buildSet {
        val near = before.takeLast(256)
        if (near.lastOrNull()?.isWhitespace() == false) add(pos - 1)
        identifier
            .findAll(near)
            .filter { it.value !in common }
            .toList()
            .takeLast(6)
            .asReversed()
            .forEach {
                add(pos - near.length + it.range.first)
            }
        importName
            .findAll(head)
            .filter { mentions(it.groupValues[1].substringAfterLast('.')) }
            .take(6)
            .forEach { add(it.range.last) }
    }

    private fun maskImports(text: String) = importLine.replace(text) { " ".repeat(it.value.length) }

    /** Prefer a named file and distinct shared symbols. Repeating one name adds no weight. */
    fun score(name: String, excerpt: String): Int {
        val shared = symbols(excerpt).intersect(nearby)
        val named = mentions(name)
        if (!named && shared.size < 2 && shared.none { it in atCaret && it.length >= 6 }) return 0
        val nameScore =
            when (name) {
                in atCaret -> 16
                in nearby -> 8
                else -> 0
            }
        return nameScore + shared.size + 2 * shared.count { it in atCaret }
    }

    private fun symbols(text: String): Set<String> =
        identifier
            .findAll(text)
            .map { it.value }
            .filter { it.length in 3..100 && it !in common }
            .toSet()

    private companion object {
        val memberAccess = Regex("""([\p{L}_][\p{L}\p{N}_]*)\??\.[\p{L}\p{N}_]*$""")
        val importLine = Regex("""(?m)^[ \t]*(?:from|import|using)[ \t]+[^\n;]*""")
        val importName =
            Regex("""(?m)^[ \t]*(?:from|import|using)[ \t]+(?:static[ \t]+)?([\w.]+)""")
        val identifier = Regex("""[\p{L}_][\p{L}\p{N}_]*""")
        val common =
            ("abstract and boolean class const data def double else export false final float for " +
                    "from fun function get import int interface let list new null object override package " +
                    "private protected public return self set static string this true type using val var " +
                    "void when with Int String List Double Boolean None True False")
                .split(' ')
                .toSet()
    }
}

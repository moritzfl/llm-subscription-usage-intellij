package de.moritzf.quota.idea.completion

import de.moritzf.proxy.fim.FimContext

/** Bounded lexical fallback when an identifier is incomplete or indexes are unavailable. */
internal class RelatedSymbols(context: FimContext) {
    private val nearby = symbols(context.prefix.takeLast(3000) + " " + context.suffix.take(512))
    private val atCaret = symbols(context.prefix.takeLast(256) + " " + context.suffix.take(128))

    fun mentions(name: String) = name in nearby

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

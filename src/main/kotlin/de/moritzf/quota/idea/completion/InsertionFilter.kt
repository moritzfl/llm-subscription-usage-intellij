package de.moritzf.quota.idea.completion

import de.moritzf.proxy.fim.CompletionSanitizer.dropRedundantCommentCloser
import de.moritzf.proxy.fim.CompletionSanitizer.unmatchedClosers
import de.moritzf.proxy.fim.FimContext
import de.moritzf.quota.idea.settings.CompletionPolicy

/** Reconcile the insertion with punctuation the editor has already paired at the caret. */
internal object InsertionFilter {
    fun shouldRequest(prefix: String, suffix: String, policy: CompletionPolicy) =
        prefix.isNotBlank() && allowsSuffix(suffix, 0, policy)

    /** Also used during provider selection. Inspect only a bounded part of the current line. */
    fun allowsSuffix(text: CharSequence, pos: Int, policy: CompletionPolicy): Boolean {
        if (pos !in 0..text.length) return false
        return when (policy) {
            CompletionPolicy.CREATIVE -> true
            CompletionPolicy.BALANCED -> text.getOrNull(pos)?.isJavaIdentifierPart() != true
            CompletionPolicy.FOCUSED -> {
                for (i in pos until minOf(text.length, pos + 256)) {
                    val c = text[i]
                    if (c == '\n') return true
                    if (!c.isWhitespace() && c !in ")]};,'\"`") return false
                }
                text.length - pos <= 256
            }
        }
    }

    /** A popup can contain arbitrary text from another plugin. Only extend a typed identifier. */
    fun lookupContinuation(prefix: String, lookup: String): String? {
        if (lookup.length !in 1..256 || !lookup.all { it.isJavaIdentifierPart() }) return null
        val typed = prefix.takeLastWhile { it.isJavaIdentifierPart() }
        if (typed.isEmpty() || !lookup.startsWith(typed)) return null
        return lookup.substring(typed.length)
    }

    fun apply(
        context: FimContext,
        suggestion: String,
        multiline: Boolean,
        policy: CompletionPolicy = CompletionPolicy.BALANCED,
    ): String {
        val suffix = context.suffix
        val rest = suffix.substringBefore('\n').trimEnd()
        val insertion =
            if (context.isCommitMessage) suggestion
            else
                trimMemberEcho(
                    context.prefix,
                    dropRedundantCommentCloser(
                        suggestion,
                        context.prefix,
                        context.suffix,
                        context.languageHint,
                    ),
                )
        val candidate =
            if (multiline && rest.isBlank()) insertion else insertion.substringBefore('\n')
        val limited =
            when (policy) {
                CompletionPolicy.CREATIVE -> candidate
                CompletionPolicy.BALANCED -> candidate.lineSequence().take(12).joinToString("\n")
                CompletionPolicy.FOCUSED ->
                    candidate.lineSequence().take(4).joinToString("\n").substringBefore("\n\n")
            }
        val text =
            if (policy == CompletionPolicy.CREATIVE) limited.trimEnd()
            else stopRepetition(limited.trimEnd())
        if (text.isEmpty()) return ""
        if (rest.isEmpty())
            return trimEchoedLines(text, suffix, context.prefix.substringAfterLast('\n').isBlank())
        val unmatched = unmatchedClosers(text)
        for (size in minOf(128, text.length, rest.length) downTo 1) {
            val start = text.length - size
            if (!text.regionMatches(start, rest, 0, size)) continue
            val first = rest.first()
            if (first.isWhitespace() && size == rest.length && rest.trimStart().length >= 3)
                return text.take(start)
            if (
                first == '(' &&
                    size >= 2 &&
                    (text.endsWith(')') || text.endsWith(");")) &&
                    (text.getOrNull(start - 1) ?: context.prefix.lastOrNull())
                        ?.isJavaIdentifierPart() == true
            )
                return text.take(start)
            if (first in ")]}" && start !in unmatched) continue
            if (
                first in "\"'`" &&
                    context.prefix.substringAfterLast('\n').hasOpenQuote(first) &&
                    text.take(start).takeLastWhile { it == '\\' }.length % 2 == 0
            )
                return text.take(start)
            if (first in ")]};,") return text.take(start)
            if (size < 3 || !first.isJavaIdentifierPart()) continue
            val wholeWord = text.getOrNull(start - 1)?.isJavaIdentifierPart() != true
            val splitWord =
                context.prefix.lastOrNull()?.isJavaIdentifierPart() == true &&
                    rest.getOrNull(size)?.isJavaIdentifierPart() != true
            if (wholeWord || splitWord) return text.take(start)
        }
        if (limited.endsWith(' ') && !rest.first().isWhitespace() && rest.first() !in ")]};,")
            return "$text "
        return text
    }

    /** A model can return `subtotal()` or `cart.subtotal()` for `return cart.sub<caret>`. */
    private fun trimMemberEcho(prefix: String, suggestion: String): String {
        val access = RelatedSymbols.memberAccess(prefix) ?: return suggestion
        if (suggestion.startsWith(access.value)) return suggestion.drop(access.value.length)
        val typed = access.groupValues[2]
        if (typed.length >= 2 && suggestion.startsWith(typed)) return suggestion.drop(typed.length)
        return suggestion
    }

    /** Stop a model looping on the same statement. Repeated closing delimiters are common. */
    private fun stopRepetition(text: String): String {
        var previous = ""
        var start = 0
        var count = 0
        var offset = 0
        for (line in text.lineSequence()) {
            if (line != previous) {
                previous = line
                start = offset
                count = 1
            } else if (++count == 3 && line.any(Char::isLetterOrDigit)) {
                return text.take(start + line.length).trimEnd()
            }
            offset += line.length + 1
        }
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

    private fun trimEchoedLines(text: String, suffix: String, startsLine: Boolean): String {
        val nextLine = suffix.lineSequence().firstOrNull { it.isNotBlank() } ?: return text
        val next = nextLine.trim()
        val unmatched = unmatchedClosers(text)
        var offset = 0
        for (line in text.lineSequence()) {
            if (
                (offset > 0 || startsLine) &&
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

package de.moritzf.quota.idea.completion

import de.moritzf.proxy.fim.FimContext
import de.moritzf.proxy.fim.FimSchema
import de.moritzf.quota.idea.settings.CompletionPolicy
import kotlin.test.Test
import kotlin.test.assertEquals

class InsertionFilterTest {
    private fun fill(
        prefix: String,
        model: String,
        suffix: String,
        multiline: Boolean = true,
    ): String {
        val context = FimContext(FimSchema.UNKNOWN_CHAT, prefix, suffix)
        return prefix + InsertionFilter.apply(context, model, multiline) + suffix
    }

    @Test
    fun dropsEchoedIdentifierTailWithoutMatchingPartialWords() {
        assertEquals("getUserName()", fill("getUs", "erName", "Name()"))
        assertEquals("getUserName()", fill("getUs", "er", "Name()"))
        assertEquals("someUserNameNamespace", fill("some", "UserName", "Namespace"))
    }

    @Test
    fun fitsMemberCompletionsBetweenTypedNamesAndExistingArguments() {
        for (answer in listOf("total()", "subtotal()", "cart.subtotal()", "subtotal();")) {
            assertEquals("return cart.subtotal();", fill("return cart.sub", answer, "();"))
        }
        assertEquals("cart?.save(item)", fill("cart?.sa", "save(item)", "(item)"))
        assertEquals(
            "return cart?.save(item)",
            fill("return cart?.sa", "cart?.save(item)", "(item)"),
        )
        assertEquals("return cart().subtotal()", fill("return cart().", "cart().subtotal()", ""))
        assertEquals("return cart.subtotal()", fill("return cart.", "cart.subtotal()", ""))
        assertEquals("obj.add()", fill("obj.a", "dd()", ""))
        assertEquals("obj.add()", fill("obj.add", "add()", "()"))
        assertEquals("0.00001", fill("0.00", "001", ""))
        assertEquals("foo()()", fill("foo", "()()", ""))
        assertEquals("return net + tax;", fill("return ", "net + tax;", " + tax;"))
        assertEquals(
            "Fix totals before checkout",
            fill("Fix ", "totals before checkout", " before checkout"),
        )
    }

    @Test
    fun avoidsDuplicateFollowingStatementAndRepetitionLoops() {
        assertEquals("    \n    return value", fill("    ", "return value", "\n    return value"))
        assertEquals("work()", fill("", "work()\nwork()\nwork()\nwork()", ""))
        assertEquals("}\n}\n}", fill("", "}\n}\n}", ""))
        val context = FimContext(FimSchema.UNKNOWN_CHAT, "fun foo() {\n", "")
        val loop = "work()\nwork()\nwork()"
        assertEquals(loop, InsertionFilter.apply(context, loop, true, CompletionPolicy.CREATIVE))
    }

    @Test
    fun earlySelectionUsesTheTypingOffsetAndStopsAtLineBoundaries() {
        val text = "val a = f())\nval other = 1"
        assertEquals(true, InsertionFilter.allowsSuffix(text, 10, CompletionPolicy.FOCUSED))
        assertEquals(false, InsertionFilter.allowsSuffix(text, 7, CompletionPolicy.FOCUSED))
        assertEquals(false, InsertionFilter.allowsSuffix(text, 8, CompletionPolicy.BALANCED))
        assertEquals(true, InsertionFilter.allowsSuffix(text, 8, CompletionPolicy.CREATIVE))
        assertEquals(
            false,
            InsertionFilter.allowsSuffix(" ".repeat(512), 0, CompletionPolicy.FOCUSED),
        )
    }

    @Test
    fun popupOnlyExtendsTheSameIdentifier() {
        assertEquals("Name", InsertionFilter.lookupContinuation("val x = user", "userName"))
        assertEquals("", InsertionFilter.lookupContinuation("user", "user"))
        for (lookup in listOf("other", "user\nanother", "user: value", "user" + "x".repeat(256))) {
            assertEquals(null, InsertionFilter.lookupContinuation("user", lookup))
        }
        assertEquals(null, InsertionFilter.lookupContinuation("val ", "user"))
    }

    @Test
    fun policyControlsWhereAutomaticRequestsAreSent() {
        assertEquals(false, InsertionFilter.shouldRequest("foo", " + b", CompletionPolicy.FOCUSED))
        assertEquals(true, InsertionFilter.shouldRequest("foo", " + b", CompletionPolicy.BALANCED))
        assertEquals(true, InsertionFilter.shouldRequest("foo", "bar", CompletionPolicy.CREATIVE))
        assertEquals(false, InsertionFilter.shouldRequest("foo", "bar", CompletionPolicy.BALANCED))
        assertEquals(true, InsertionFilter.shouldRequest("foo(", ")", CompletionPolicy.FOCUSED))
    }

    @Test
    fun preservesInnerCallsAndRemovesOnlyUnmatchedTerminators() {
        assertEquals("if (x > 0) {", fill("if (", "x > 0)", ") {"))
        assertEquals("if (x > 0) {", fill("if (", "x > 0) {", ") {"))
        assertEquals("print(foo())", fill("print(", "foo()", ")"))
        assertEquals("print(foo())", fill("print(", "foo())", ")"))
        assertEquals("foo(bar(baz()))", fill("foo(bar(", "baz())", "))"))
        assertEquals("list[items[i]]", fill("list[", "items[i]", "]"))
        assertEquals("int x = value();", fill("int x = v", "alue();", ";"))
        assertEquals("f(g(\"(\"))", fill("f(", "g(\"(\"))", ")"))
        assertEquals("val s = \"text\"", fill("val s = \"", "text\"", "\""))
        assertEquals("x = n + 1", fill("x = ", "n ", "+ 1"))
    }

    @Test
    fun doesNotCloseCommentAlreadyClosedBySuffix() {
        val prefix = "/**\n * Returns "
        val suffix = "\n * @param value input\n */\nfun read(value: Int) {}"
        val expected = "/**\n * Returns the input value.$suffix"
        for (answer in
            listOf(
                "the input value. */",
                "the input value.\n */",
                "the input value.\n */\n * @param value input\n */",
            )) {
            assertEquals(expected, fill(prefix, answer, suffix))
        }

        assertEquals(
            "/**\n * Returns the input value. */\nfun read(value: Int) {}",
            fill(prefix, "the input value. */", "\nfun read(value: Int) {}"),
        )
    }

    @Test
    fun limitsLinesAndRemovesEchoedBlocks() {
        assertEquals("a\nbar", fill("", "a\nbar\nc", "\nbar"))
        assertEquals("a\n}", fill("", "a\n}\nnext()", "\n}"))
        assertEquals("if (ok) {\n}\n}", fill("", "if (ok) {\n}", "\n}"))
        assertEquals("a(\"{\")\n}", fill("", "a(\"{\")\n}\nnext()", "\n}"))
        assertEquals("a", fill("", "a\nmore", "", multiline = false))
    }
}

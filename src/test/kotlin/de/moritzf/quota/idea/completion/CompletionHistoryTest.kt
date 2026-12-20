package de.moritzf.quota.idea.completion

import de.moritzf.proxy.fim.FimContext
import de.moritzf.proxy.fim.FimFileSlice
import de.moritzf.proxy.fim.FimSchema
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CompletionHistoryTest {
    private val context = FimContext(FimSchema.UNKNOWN_CHAT, "fun f() {\n    ", "\n}")

    @Test
    fun slidingWindowRequiresBothCaretProgressAndMatchingText() {
        val history = CompletionHistory()
        history.remember(context, "print(x)", 10000)
        val next = context.copy(prefix = context.prefix.drop(2) + "pr")
        assertEquals("int(x)", history.remaining(next, 10002))
        assertNull(history.remaining(next, 10001))
        assertNull(history.remaining(next.copy(prefix = "x" + next.prefix.drop(1)), 10002))
        history.dismiss(context.prefix, context.suffix, 10000)
        assertTrue(history.suppressed(next, false, 10002))
    }

    @Test
    fun reusesMatchingTypingAndBackspaceOnlyWhileContextIsCurrent() {
        var time = 0L
        val history = CompletionHistory { time }
        history.remember(context, "print(x)")
        assertEquals("nt(x)", history.remaining(context.copy(prefix = context.prefix + "pri")))
        assertEquals("rint(x)", history.remaining(context.copy(prefix = context.prefix + "p")))
        assertNull(history.remaining(context.copy(prefix = context.prefix + "pub")))
        assertNull(history.remaining(context.copy(suffix = ")")))
        assertNull(
            history.remaining(context.copy(extraFiles = listOf(FimFileSlice("A.kt", "class A")))),
        )
        time = 30_001
        assertNull(history.remaining(context))
    }

    @Test
    fun escapeClearsCacheAndHoldsUntilManualRequestOrMeaningfulChange() {
        val history = CompletionHistory()
        history.remember(context, "abc")
        history.dismiss(context.prefix, context.suffix)
        assertNull(history.remaining(context))
        assertTrue(history.suppressed(context.copy(prefix = context.prefix + "ab"), false))
        assertFalse(history.suppressed(context, true))
        assertFalse(history.suppressed(context, false))
        history.dismiss(context.prefix, context.suffix)
        assertFalse(history.suppressed(context.copy(prefix = context.prefix + "\n"), false))
    }

    @Test
    fun adaptsToSlowModelsAndSkipsDelayForManualCalls() {
        val pacing = CompletionPacing()
        pacing.observe(130)
        val fast = pacing.delayMillis(false, false)
        pacing.observe(5_000)
        assertTrue(pacing.delayMillis(false, false) > fast)
        assertTrue(pacing.delayMillis(false, true) < pacing.delayMillis(false, false))
        assertEquals(0, pacing.delayMillis(true, false))
    }
}

package de.moritzf.proxy.fim

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CompletionsGuardTest {
    @Test
    fun skipsWhenDisabled() {
        val guard = CompletionsGuard()
        val decision =
            guard.tryStart(
                "k",
                CompletionsConfig(enabled = false, modelLocalId = "oa-gpt-5.5"),
            )
        assertIs<GuardDecision.Skip>(decision)
        assertEquals("disabled", decision.reason)
    }

    @Test
    fun skipsWhenNoModel() {
        val guard = CompletionsGuard()
        val decision = guard.tryStart("k", CompletionsConfig(enabled = true, modelLocalId = ""))
        assertIs<GuardDecision.Skip>(decision)
    }

    @Test
    fun budgetsExtraFilesThenPrefix() {
        val ctx =
            FimContext(
                schema = FimSchema.QWEN,
                prefix = "ABCDEFGHIJ",
                suffix = "XYZ",
                extraFiles = listOf(FimFileSlice("big.kt", "x".repeat(50))),
            )

        val budgeted = CompletionsGuard.budget(ctx, maxChars = 8)

        assertTrue(budgeted.extraFiles.isEmpty())
        assertEquals("XYZ".take(8 / 3), budgeted.suffix)
        assertTrue(budgeted.prefix.length <= 8)
        assertTrue(budgeted.prefix.isEmpty() || "ABCDEFGHIJ".endsWith(budgeted.prefix))
    }

    @Test
    fun enforcesMinInterval() {
        var now = 1_000L
        val guard = CompletionsGuard { now }
        val config =
            CompletionsConfig(
                enabled = true,
                modelLocalId = "oa-gpt-5.5",
                minIntervalMillis = 500,
                maxRequestsPerMinute = 20,
            )
        assertIs<GuardDecision.Allow>(guard.tryStart("k", config))
        now = 1_200L
        val skip = guard.tryStart("k", config)
        assertIs<GuardDecision.Skip>(skip)
        assertEquals("min-interval", skip.reason)
    }

    @Test
    fun manualRequestsShareTheAccountWindowAndExpireAfterOneMinute() {
        var now = 1_000L
        val guard = CompletionsGuard { now }
        val config =
            CompletionsConfig(
                enabled = true,
                modelLocalId = "oa-gpt-5.5",
                minIntervalMillis = 0,
                maxRequestsPerMinute = 1,
            )
        assertIs<GuardDecision.Allow>(guard.tryStart("k", config))
        assertIs<GuardDecision.Allow>(guard.tryStart("other", config))
        now += 59_999
        assertEquals(GuardDecision.Skip("rpm"), guard.tryStart("k", config))
        now++
        assertIs<GuardDecision.Allow>(guard.tryStart("k", config))
    }
}

package de.moritzf.quota.idea.ui.indicator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class QuotaDisplayPolicyTest {
    @Test
    fun remainingPercentCountsDownAndPreservesUnknown() {
        assertEquals(100, displayQuotaPercent(0, showRemaining = true))
        assertEquals(75, displayQuotaPercent(25, showRemaining = true))
        assertEquals(0, displayQuotaPercent(100, showRemaining = true))
        assertEquals(0, displayQuotaPercent(140, showRemaining = true))
        assertEquals(-1, displayQuotaPercent(-1, showRemaining = true))
        assertNull(displayQuotaPercentOrNull(null, showRemaining = true))
    }

    @Test
    fun usedPercentRemainsTheDefaultPolicy() {
        assertEquals(0, displayQuotaPercent(0, showRemaining = false))
        assertEquals(25, displayQuotaPercent(25, showRemaining = false))
        assertEquals(100, displayQuotaPercent(100, showRemaining = false))
        assertEquals("25%", formatQuotaPercent(25, showRemaining = false))
        assertEquals("75%", formatQuotaPercent(25, showRemaining = true))
    }

    @Test
    fun tooltipUsesRemainingPercentAndLabel() {
        assertEquals(
            "OpenAI • 75% remaining",
            formatIndicatorTooltip(
                provider = "OpenAI",
                percent = 25,
                windowKind = "used",
                showRemaining = true,
            ),
        )
        assertEquals(
            "Antigravity • 60% remaining (weekly)",
            formatIndicatorTooltip(
                provider = "Antigravity",
                percent = 40,
                windowKind = "used (weekly)",
                showRemaining = true,
            ),
        )
    }
}

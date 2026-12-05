package de.moritzf.quota.idea.ui.popup

import de.moritzf.quota.mistral.MistralApiUsage
import de.moritzf.quota.mistral.MistralQuota
import de.moritzf.quota.mistral.MistralUsageWindow
import javax.swing.JLabel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MistralPopupContentBuilderTest {
    @Test
    fun showsPercentOnlyAndMovesTheEuroAllowanceToTheTooltip() {
        val section = MistralPopupSection()

        section.update(
            MistralQuota(
                includedApiUsage = window(percent = 42.0),
                monthlyUsage = window(percent = 12.0),
            ),
            null,
            true,
        )

        val api = block(section, "Monthly API limit")
        val vibe = block(section, "Monthly Mistral Vibe limit")
        assertEquals(
            listOf("42% used"),
            api.components.filterIsInstance<JLabel>().map { it.text }.filter { "% used" in it },
        )
        assertEquals(
            listOf("12% used"),
            vibe.components.filterIsInstance<JLabel>().map { it.text }.filter { "% used" in it },
        )
        assertFalse(api.components.filterIsInstance<JLabel>().any { "€" in it.text })
        assertEquals("Included: €1.23 / €12.75", tooltip(api))
        assertEquals("Included: €1.23 / €12.75", tooltip(vibe))
    }

    @Test
    fun keepsApiActivityInTheSameTooltip() {
        val section = MistralPopupSection()

        section.update(
            MistralQuota(
                includedApiUsage = window(percent = 100.0),
                apiUsage = MistralApiUsage(spendEur = 3.5, tokens = 1234),
            ),
            null,
            true,
        )

        val tooltip = tooltip(block(section, "Monthly API limit"))
        assertTrue(tooltip!!.startsWith("Included: €1.23 / €12.75"), tooltip)
        assertTrue(tooltip.contains("Spend €3.50"), tooltip)
        assertTrue(tooltip.contains("tokens"), tooltip)
    }

    private fun window(percent: Double): MistralUsageWindow =
        MistralUsageWindow(
            usagePercent = percent,
            usedAmount = 1.23,
            limitAmount = 12.75,
            currency = "EUR",
        )

    private fun block(section: MistralPopupSection, title: String): WindowBlockPanel =
        section.components.filterIsInstance<WindowBlockPanel>().single { candidate ->
            candidate.components.filterIsInstance<JLabel>().any { it.text == title }
        }

    private fun tooltip(block: WindowBlockPanel): String? =
        block.components.filterIsInstance<TruncatingPopupLabel>().last().detailTooltip
}

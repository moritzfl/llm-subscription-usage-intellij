package de.moritzf.quota.idea.ui.popup

import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.ui.indicator.JetBrainsUi
import de.moritzf.quota.idea.ui.indicator.ProviderAuthState
import de.moritzf.quota.idea.ui.indicator.buildIndicatorTooltip
import de.moritzf.quota.jetbrains.JetBrainsCreditPool
import de.moritzf.quota.jetbrains.JetBrainsQuota
import java.awt.Container
import javax.swing.JLabel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class JetBrainsPopupContentBuilderTest {
    @Test
    fun periodPercentAndBalancesStaySeparate() {
        val quota =
            JetBrainsQuota(
                "cli",
                accessName = "Pro",
                period = JetBrainsCreditPool(2.0, 10.0, 8.0),
                topUp = JetBrainsCreditPool(null, null, 3.0),
            )
        val section = JetBrainsPopupSection()
        section.update(quota, null, true)
        val labels = visible(section).filterIsInstance<JLabel>().map { it.text }
        assertTrue(labels.any { it.contains("20% used") }, "$labels")
        assertTrue(labels.any { it.contains("Period credits remaining: 8") }, "$labels")
        assertTrue(labels.any { it.contains("Top-up credits remaining: 3") }, "$labels")
        assertEquals(20, JetBrainsUi.displayPercent(quota, null))
        val tooltip =
            buildIndicatorTooltip(
                QuotaProviderType.JETBRAINS,
                quota,
                null,
                ProviderAuthState.UNKNOWN,
            )
        assertTrue(tooltip.contains("20% used"), tooltip)
        section.update(quota, "error", true)
        assertFalse(
            visible(section).filterIsInstance<JLabel>().any {
                it.text.contains("credits remaining")
            },
        )
    }

    private fun visible(root: Container): List<java.awt.Component> =
        root.components
            .filter { it.isVisible }
            .flatMap { listOf(it) + ((it as? Container)?.let(::visible) ?: emptyList()) }
}

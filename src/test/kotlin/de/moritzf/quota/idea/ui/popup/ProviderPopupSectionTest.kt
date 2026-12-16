package de.moritzf.quota.idea.ui.popup

import com.intellij.ui.components.ActionLink
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.ui.indicator.ProviderUiRegistry
import de.moritzf.quota.openai.OpenAiCodexQuota
import de.moritzf.quota.openai.UsageWindow
import java.awt.Component
import java.awt.Container
import javax.swing.JLabel
import javax.swing.JProgressBar
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProviderPopupSectionTest {
    @Test
    fun allSectionsIdentifyTheAccountWhileLoadingAndOnFailure() = SwingUtilities.invokeAndWait {
        ProviderUiRegistry.all.values
            .mapNotNull { it.createPopupSection() }
            .forEach { section ->
                section.accountTitle = "Work"
                section.update(null, null, true)
                val title = section.labels().first()
                assertTrue(title.endsWith("(Work)"), title)
                assertEquals(listOf(title, message("quota.popup.loading")), section.labels())
                assertFalse(visible(section).any { it is JProgressBar })
                section.update(null, "Sign in again", true)
                assertEquals(listOf(title, "Sign in again"), section.labels())
            }
    }

    @Test
    fun errorsHidePreviousLimitsAndResetActionsUntilRecovery() = SwingUtilities.invokeAndWait {
        val section = OpenAiPopupSection().apply { accountTitle = "Private" }
        val reading =
            OpenAiCodexQuota(
                primary = UsageWindow(usedPercent = 35.0),
                reviewPrimary = UsageWindow(usedPercent = 60.0),
                resetCreditsAvailableCount = 1,
            )
        section.update(reading, null, true)
        assertTrue("Code Review (Private)" in section.labels())
        assertEquals(2, visible(section).count { it is JProgressBar })
        assertTrue(visible(section).any { it is ActionLink })
        section.update(reading, "Account disconnected", true)
        assertEquals(listOf("Codex (Private)", "Account disconnected"), section.labels())
        assertFalse(visible(section).any { it is ActionLink || it is JProgressBar })
        section.update(OpenAiCodexQuota(), null, true)
        assertEquals(listOf("Codex (Private)", message("quota.popup.noData")), section.labels())
        section.update(reading, null, true)
        assertEquals(2, visible(section).count { it is JProgressBar })
        assertTrue(visible(section).any { it is ActionLink })
        assertFalse(section.labels().contains(message("quota.popup.noData")))
    }

    private fun Container.labels() = visible(this).filterIsInstance<JLabel>().map { it.text }

    private fun visible(root: Container): List<Component> =
        root.components
            .filter { it.isVisible }
            .flatMap { listOf(it) + ((it as? Container)?.let(::visible) ?: emptyList()) }
}

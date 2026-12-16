package de.moritzf.quota.idea.ui.popup

import com.intellij.ui.components.ActionLink
import de.moritzf.quota.claude.ClaudeQuota
import de.moritzf.quota.claude.ClaudeResets
import de.moritzf.quota.claude.ClaudeSessionReset
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.ui.indicator.ProviderUiRegistry
import de.moritzf.quota.idea.ui.writeUiSnapshot
import de.moritzf.quota.openai.OpenAiCodexQuota
import de.moritzf.quota.openai.UsageWindow
import de.moritzf.quota.supergrok.SuperGrokQuota
import de.moritzf.quota.supergrok.SuperGrokResetToken
import java.awt.Component
import java.awt.Container
import javax.swing.JLabel
import javax.swing.JProgressBar
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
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
    fun resetLinksIdentifyTheAccountAndKeepFocusTargetsAcrossRefreshes() =
        SwingUtilities.invokeAndWait {
            val sections =
                listOf(
                    OpenAiPopupSection() to OpenAiCodexQuota(resetCreditsAvailableCount = 1),
                    ClaudePopupSection() to
                        ClaudeQuota(resets = ClaudeResets(sessionReset = ClaudeSessionReset(null))),
                    SuperGrokPopupSection() to
                        SuperGrokQuota(resetTokens = listOf(SuperGrokResetToken("token"))),
                )
            for ((section, reading) in sections) {
                section.accountTitle = "Work"
                section.update(reading, null, true)
                val link = visible(section).filterIsInstance<ActionLink>().single()
                val provider = section.labels().first().substringBefore(" (")
                assertEquals(
                    "Use reset for $provider (Work)…",
                    link.accessibleContext.accessibleName,
                )
                assertTrue("Resets: 1" in section.labels())
                section.accountTitle = "Personal"
                section.update(reading, null, true)
                assertSame(link, visible(section).filterIsInstance<ActionLink>().single())
                assertEquals(
                    "Use reset for $provider (Personal)…",
                    link.accessibleContext.accessibleName,
                )
            }
        }

    @Test
    fun longResetCountsWrapWithoutLosingTheAction() = SwingUtilities.invokeAndWait {
        val section = ClaudePopupSection()
        val row = section.components.filterIsInstance<ResetActionPanel>().single()
        row.showResets(120, 115, "Reset details") { _, _, _ -> error("Unexpected activation") }
        row.setSize(195, 0)
        row.setSize(row.width, row.preferredSize.height)
        row.writeUiSnapshot("reset-row")
        val link = visible(row).filterIsInstance<ActionLink>().single()
        val summary = visible(row).filterIsInstance<JLabel>().single()
        assertTrue(link.y >= summary.y + summary.height)
        assertTrue(link.y + link.height <= row.height)
        assertTrue(link.width >= link.preferredSize.width)
        row.showResets(120, 0, "Restricted") { _, _, _ -> error("Unexpected activation") }
        assertFalse(visible(row).any { it is ActionLink })
        assertTrue("Available at limit" in row.labels())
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

package de.moritzf.quota.idea.settings

import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.ui.onFormEdt
import de.moritzf.quota.idea.ui.writeUiSnapshot
import java.util.concurrent.Executor
import javax.swing.JButton
import javax.swing.JLabel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CompletionSetupCheckTest {
    private val setup =
        CompletionSetupCheck(
            registered = true,
            earlier = listOf("Provider <A>"),
            later = listOf("Provider B"),
            accept = "Tab",
            manual = listOf("Ctrl+Space", "Alt+F9"),
            shared = listOf("Ctrl+Space"),
            autoPopup = false,
            powerSave = true,
        )

    @Test
    fun distinguishesRegistrationFromConflictsAndIgnoresUnrelatedPopupSettings() {
        val lines = setup.messages(InlinePreferences())
        assertTrue(message("settings.completion.check.earlier", "Provider <A>") in lines)
        assertTrue(message("settings.completion.check.order") in lines)
        assertFalse(message("settings.completion.check.first") in lines)
        assertTrue(message("settings.completion.check.others", "Provider B") in lines)
        assertTrue(message("settings.completion.check.priority") in lines)
        assertTrue(message("settings.completion.check.prefer") in lines)
        assertTrue(message("settings.completion.check.shared", "Ctrl+Space") in lines)
        assertFalse(message("settings.completion.check.powerSave") in lines)
        assertFalse(message("settings.completion.check.popupOff") in lines)
        val sync = setup.messages(InlinePreferences(syncLookup = true))
        assertTrue(message("settings.completion.check.powerSave") in sync)
        assertTrue(message("settings.completion.check.popupOff") in sync)
    }

    @Test
    fun explainsFirstRegistrationWithoutSuggestingChangesForManualRequests() {
        val first = setup.copy(earlier = emptyList())
        val lines = first.messages(InlinePreferences(automatic = false))
        assertTrue(message("settings.completion.check.first") in lines)
        assertTrue(message("settings.completion.check.others", "Provider B") in lines)
        assertTrue(message("settings.completion.check.manualOnly") in lines)
        assertFalse(message("settings.completion.check.order") in lines)
        assertFalse(message("settings.completion.check.prefer") in lines)
        val missing = first.copy(registered = false).messages(InlinePreferences())
        assertFalse(message("settings.completion.check.first") in missing)
        assertFalse(message("settings.completion.check.prefer") in missing)
    }

    @Test
    fun projectBlocksAndMissingBindingsHaveSeparateGuidance() {
        val plain =
            setup.copy(
                earlier = emptyList(),
                later = emptyList(),
                accept = null,
                shared = emptyList(),
                manual = emptyList(),
                paused = true,
                noAi = true,
                untrusted = true,
            )
        val lines = plain.messages(InlinePreferences(automatic = false))
        for (key in
            listOf(
                "alone",
                "unbound",
                "manualOnly",
                "noAccept",
                "paused",
                "noai",
                "untrusted",
            )) assertTrue(message("settings.completion.check.$key") in lines)
        val missing = plain.copy(registered = false).messages(InlinePreferences())
        assertTrue(message("settings.completion.check.missing") in missing)
        assertFalse(message("settings.completion.check.alone") in missing)
    }

    @Test
    fun contentRootRestrictionsExplainWhyCommitSuggestionsAreUnavailable() {
        val report = setup.copy(restrictedRoot = true)
        val fileOnly = report.messages(InlinePreferences())
        val commits = report.messages(InlinePreferences(commitMessages = true))
        assertTrue(message("settings.completion.check.root") in fileOnly)
        assertFalse(message("settings.completion.check.noai") in fileOnly)
        assertFalse(message("settings.completion.check.root.commits") in fileOnly)
        assertTrue(message("settings.completion.check.root.commits") in commits)
        val blocked = report.copy(noAi = true).messages(InlinePreferences(commitMessages = true))
        assertTrue(message("settings.completion.check.noai") in blocked)
        assertFalse(message("settings.completion.check.root") in blocked)
    }

    @Test
    fun groupsGuidanceAndHidesEmptySections() {
        val preferences = InlinePreferences(syncLookup = true)
        val sections = setup.sections(preferences)
        assertEquals(
            listOf(
                message("settings.completion.check.section.project"),
                message("settings.completion.check.section.providers"),
                message("settings.completion.check.section.shortcuts"),
            ),
            sections.map { it.title },
        )
        assertEquals(setup.messages(preferences), sections.flatMap { it.items })
        assertEquals(
            listOf(
                message("settings.completion.check.section.providers"),
                message("settings.completion.check.section.shortcuts"),
            ),
            setup.sections(InlinePreferences()).map { it.title },
        )
    }

    @Test
    fun setupRunsOnDemandWithoutReadingCredentialsOrChangingDrafts() = onFormEdt {
        val state = QuotaSettingsState()
        val updates = mutableListOf<() -> Unit>()
        var calls = 0
        val panel =
            CompletionSettingsPanel(
                { error("Editor checks must not capture API keys") },
                {},
                checks = TestDialogTask(Executor { it.run() }, { updates += it }),
                inspect = {
                    if (++calls == 3) error("private diagnostic")
                    setup
                },
            )
        try {
            panel.reset(state.completionProfile)
            val components = panel.component.descendants()
            val check =
                components.filterIsInstance<JButton>().single {
                    it.text == message("settings.completion.check")
                }
            fun labels() = panel.component.descendants().filterIsInstance<JLabel>()
            assertEquals(0, calls)
            check.doClick(0)
            assertFalse(check.isEnabled)
            panel.reset(state.completionProfile)
            updates.removeFirst()()
            assertTrue(check.isEnabled)
            assertFalse(labels().any { "Provider B" in it.text.orEmpty() })
            check.doClick(0)
            updates.removeFirst()()
            assertTrue(labels().any { "Provider B" in it.text.orEmpty() })
            assertTrue(labels().any { "Provider &lt;A&gt;" in it.text.orEmpty() })
            assertTrue(
                labels().any { it.text == message("settings.completion.check.section.providers") },
            )
            assertTrue(
                labels().any { it.text == message("settings.completion.check.section.shortcuts") },
            )
            assertTrue(labels().any { it.text.orEmpty().startsWith("<html>•") })
            val tab = verticalScrollPane(panel.component)
            for (width in listOf(460, 520, 760)) {
                tab.setSize(width, 800)
                layoutHeadless(tab)
                // HTML labels learn their wrapped width while painting, as they do in a real
                // window.
                tab.writeUiSnapshot("editor-completion-check-$width")
                assertFalse(tab.horizontalScrollBar.isVisible, "Report overflows at $width px")
            }
            check.doClick(0)
            updates.removeFirst()()
            assertTrue(
                labels().any {
                    it.text == wrappingHtml(message("settings.completion.check.failed"))
                },
            )
            assertTrue(check.isEnabled)
            assertFalse(panel.isModified(state))
        } finally {
            panel.dispose()
        }
    }
}

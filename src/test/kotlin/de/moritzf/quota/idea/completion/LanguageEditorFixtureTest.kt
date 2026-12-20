package de.moritzf.quota.idea.completion

import com.intellij.codeInsight.inline.completion.InlineCompletionEvent
import com.intellij.codeInsight.inline.completion.session.InlineCompletionContext
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileTypes.LanguageFileType
import com.intellij.openapi.util.UserDataHolderBase
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.testFramework.runInEdtAndWait
import com.intellij.ui.SearchTextField
import com.intellij.ui.table.JBTable
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.settings.CompletionLanguageSettings
import de.moritzf.quota.idea.settings.InlinePreferences
import de.moritzf.quota.idea.settings.QuotaSettingsState
import de.moritzf.quota.idea.settings.SubscriptionInlineConfigurable
import de.moritzf.quota.idea.settings.descendants
import de.moritzf.quota.idea.settings.layoutHeadless
import de.moritzf.quota.idea.ui.writeUiSnapshot
import java.awt.event.KeyEvent
import javax.swing.AbstractButton
import javax.swing.JCheckBox
import javax.swing.JScrollPane
import javax.swing.SwingUtilities

class LanguageEditorFixtureTest : BasePlatformTestCase() {
    override fun runInDispatchThread() = false

    @Suppress("UnstableApiUsage")
    fun testUnlistedLanguageRequiresOptInBeforeProviderSelectionAndCapture() {
        withEditorModel(InlinePreferences(), answer = { "42" }) { requests ->
            runInEdtAndWait {
                myFixture.configureByText("example.toml", "answer = <caret>\n")
                val editor = myFixture.editor
                val language = myFixture.file.language.id
                assertTrue(CompletionLanguages.defaultExtensions(language).isEmpty())
                val state = QuotaSettingsState.getInstance()
                val provider = SubscriptionInlineProvider()
                val event =
                    InlineCompletionEvent.ManualCall(editor, provider.id, UserDataHolderBase())
                fun context() =
                    checkNotNull(CompletionFiles.forPreferences(state.inlinePreferences))
                        .localContext(
                            myFixture.file,
                            editor.document,
                            editor.caretModel.offset,
                            4096,
                        )
                assertFalse(provider.isEnabled(event))
                assertNull(context())
                myFixture.performEditorAction(IdeActions.ACTION_CALL_INLINE_COMPLETION)
                RequestSubscriptionCompletion().invoke(editor)
                assertTrue(requests.isEmpty())

                state.inlinePreferences = state.inlinePreferences.copy(allOtherLanguages = true)
                assertTrue(provider.isEnabled(event))
                assertNotNull(context())
                RequestSubscriptionCompletion().invoke(editor)
                PlatformTestUtil.waitWithEventsDispatching(
                    "Missing opted-in suggestion",
                    { InlineCompletionContext.getOrNull(editor)?.textToInsert() == "42" },
                    30,
                )
                assertEquals("answer = ", requests.single().prefix)
                myFixture.performEditorAction("EditorEscape")
                state.inlinePreferences = state.inlinePreferences.copy(disabledLanguages = language)
                assertFalse(provider.isEnabled(event))
                assertNull(context())
            }
        }
    }

    fun testFileTypeAndDialectBothRespectLanguageExclusions() = runInEdtAndWait {
        for ((extension, type, dialect) in
            listOf(
                Triple("js", "JavaScript", "ECMAScript 6"),
                Triple("sql", "SQL", "GenericSQL"),
            )) {
            val psi = myFixture.addFileToProject("Example.$extension", " ")
            val file = psi.virtualFile
            assertEquals(type, (file.fileType as LanguageFileType).language.id)
            assertEquals(dialect, psi.language.id)
            val defaults = CompletionFiles(InlinePreferences())
            assertTrue(defaults.accepts(project, file, dialect))
            assertFalse(defaults.accepts(project, file, "NewDialect"))
            for (disabled in listOf(type, dialect)) {
                val rules =
                    CompletionFiles(
                        InlinePreferences(disabledLanguages = disabled, allOtherLanguages = true),
                    )
                assertFalse(rules.accepts(project, file, dialect))
            }
        }
    }

    fun testRelatedUnlistedFileIsOmittedByDefault() = checkRelatedFile(false)

    fun testRelatedUnlistedFileIsIncludedAfterOptIn() = checkRelatedFile(true)

    private fun checkRelatedFile(optIn: Boolean) {
        val preferences = InlinePreferences(relatedFiles = true, allOtherLanguages = optIn)
        withEditorModel(preferences, answer = { "42" }) { requests ->
            runInEdtAndWait {
                val other = myFixture.addFileToProject("Config.toml", "subscriptionLimit = 42")
                FileEditorManager.getInstance(project).openFile(other.virtualFile, false)
                myFixture.configureByText("Example.txt", "Config.subscriptionLimit = <caret>")
                RequestSubscriptionCompletion().invoke(myFixture.editor)
                PlatformTestUtil.waitWithEventsDispatching(
                    "Missing suggestion in allowed file",
                    { InlineCompletionContext.getOrNull(myFixture.editor)?.textToInsert() == "42" },
                    30,
                )
                val files = requests.single().extraFiles
                if (optIn) {
                    assertEquals("Config.toml", files.single().path)
                    assertTrue("subscriptionLimit = 42" in files.single().content)
                } else assertTrue(files.isEmpty())
            }
        }
    }

    fun testAllOthersIsAnIndependentDraftAndPreservesLanguageExclusions() = runInEdtAndWait {
        val state = QuotaSettingsState.getInstance()
        val saved = state.state
        val panel = SubscriptionInlineConfigurable()
        try {
            val disabled = "JAVA,UnavailableLanguage"
            state.inlinePreferences = InlinePreferences(disabledLanguages = disabled)
            val fields = panel.createComponent().descendants()
            val allOthers =
                fields.filterIsInstance<JCheckBox>().single {
                    it.text == message("settings.completion.languages.others")
                }
            val search = fields.filterIsInstance<SearchTextField>().single()
            val table = fields.filterIsInstance<JBTable>().single()
            val selectVisible =
                fields.filterIsInstance<AbstractButton>().single {
                    it.text == message("settings.completion.all")
                }
            panel.reset()
            assertFalse(allOthers.isSelected)
            search.text = "*.java"
            assertEquals(1, table.rowCount)
            assertEquals("Java", table.getValueAt(0, 1))
            assertEquals("*.java", table.getValueAt(0, 2))
            assertEquals(false, table.getValueAt(0, 0))
            selectVisible.doClick(0)
            assertEquals(true, table.getValueAt(0, 0))
            assertFalse(allOthers.isSelected)
            panel.reset()
            assertFalse(panel.isModified)
            search.text = ".toml"
            assertEquals(0, table.rowCount)
            assertFalse(selectVisible.isEnabled)
            assertEquals(
                message("settings.completion.languages.empty.others"),
                table.emptyText.text,
            )
            assertFalse(panel.isModified)
            allOthers.doClick(0)
            assertEquals(1, table.rowCount)
            assertTrue(selectVisible.isEnabled)
            assertEquals("TOML", table.getValueAt(0, 1))
            assertTrue("*.toml" in table.getValueAt(0, 2).toString())
            selectVisible.doClick(0)
            search.text = "*.java"
            assertEquals(false, table.getValueAt(0, 0))
            assertTrue(panel.isModified)
            assertFalse(state.inlinePreferences.allOtherLanguages)
            panel.reset()
            assertFalse(allOthers.isSelected)
            allOthers.doClick(0)
            panel.apply()
            assertTrue(state.inlinePreferences.allOtherLanguages)
            assertEquals(disabled, state.inlinePreferences.disabledLanguages)
            panel.reset()
            assertTrue(allOthers.isSelected)
            assertFalse(panel.isModified)
            allOthers.doClick(0)
            panel.apply()
            assertFalse(state.inlinePreferences.allOtherLanguages)
            assertEquals(disabled, state.inlinePreferences.disabledLanguages)
        } finally {
            panel.disposeUIResources()
            state.loadState(saved)
        }
    }

    fun testSortedLanguageTableKeepsSelectionByIdAndFitsANarrowWindow() = runInEdtAndWait {
        val settings = CompletionLanguageSettings()
        val root = settings.component
        val fields = root.descendants()
        val search = fields.filterIsInstance<SearchTextField>().single()
        val table = fields.filterIsInstance<JBTable>().single()
        val scroll =
            SwingUtilities.getAncestorOfClass(JScrollPane::class.java, table) as JScrollPane
        // JTable normally installs its header in addNotify when the window opens.
        scroll.setColumnHeaderView(table.tableHeader)
        settings.reset(InlinePreferences())
        root.setSize(460, 420)
        layoutHeadless(root)
        val height = scroll.height
        assertTrue(height > 0 && height < table.preferredSize.height)
        assertFalse(scroll.horizontalScrollBar.isVisible)
        val searchBox = SwingUtilities.convertRectangle(search.parent, search.bounds, root)
        val tableBox = SwingUtilities.convertRectangle(scroll.parent, scroll.bounds, root)
        assertTrue(
            "Search: $searchBox, table: $tableBox",
            kotlin.math.abs(searchBox.x - tableBox.x) <= 4,
        )
        root.writeUiSnapshot("completion-languages")
        settings.reset(InlinePreferences(allOtherLanguages = true))
        layoutHeadless(root)
        assertEquals(height, scroll.height)
        assertFalse(scroll.horizontalScrollBar.isVisible)
        table.rowSorter.toggleSortOrder(1)
        table.rowSorter.toggleSortOrder(1)
        val java = (0 until table.rowCount).single { table.getValueAt(it, 1) == "Java" }
        table.setRowSelectionInterval(java, java)
        val space = KeyEvent(table, KeyEvent.KEY_PRESSED, 0, 0, KeyEvent.VK_SPACE, ' ')
        table.keyListeners.forEach { it.keyPressed(space) }
        assertEquals("JAVA", settings.disabledLanguages)
        search.text = ".js"
        assertTrue((0 until table.rowCount).any { table.getValueAt(it, 1) == "JavaScript" })
        assertTrue((0 until table.rowCount).any { table.getValueAt(it, 1) == "ECMAScript 6" })
        val clear =
            fields.filterIsInstance<AbstractButton>().single {
                it.text == message("settings.completion.none")
            }
        clear.doClick(0)
        assertTrue(settings.allOtherLanguages)
        search.text = ""
        val disabled = settings.disabledLanguages.split(',')
        assertTrue("JAVA" in disabled && "JavaScript" in disabled && "ECMAScript 6" in disabled)
        assertFalse("TOML" in disabled)
    }
}

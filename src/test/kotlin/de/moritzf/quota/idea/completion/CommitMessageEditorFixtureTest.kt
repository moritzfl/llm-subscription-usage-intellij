package de.moritzf.quota.idea.completion

import com.intellij.codeInsight.inline.completion.InlineCompletion
import com.intellij.codeInsight.inline.completion.InlineCompletionEvent
import com.intellij.codeInsight.inline.completion.InlineCompletionProvider
import com.intellij.codeInsight.inline.completion.InlineCompletionProviderID
import com.intellij.codeInsight.inline.completion.InlineCompletionRequest
import com.intellij.codeInsight.inline.completion.suggestion.InlineCompletionSuggestion
import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileTypes.FileTypes
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.UserDataHolderBase
import com.intellij.openapi.vcs.ui.CommitMessage
import com.intellij.testFramework.EditorTestUtil
import com.intellij.testFramework.ExtensionTestUtil
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.testFramework.runInEdtAndWait
import com.intellij.ui.EditorTextField
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.settings.CompletionSetupCheck
import de.moritzf.quota.idea.settings.InlinePreferences
import de.moritzf.quota.idea.settings.QuotaSettingsState
import de.moritzf.quota.idea.settings.SubscriptionInlineConfigurable
import de.moritzf.quota.idea.settings.descendants
import de.moritzf.quota.idea.settings.layoutHeadless
import de.moritzf.quota.idea.ui.writeUiSnapshot
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.JCheckBox
import javax.swing.SwingUtilities
import kotlinx.coroutines.runBlocking

class CommitMessageEditorFixtureTest : BasePlatformTestCase() {
    override fun runInDispatchThread() = false

    override fun setUp() {
        super.setUp()
        // The default headless manager ignores the real panel's data provider.
        HeadlessDataManager.fallbackToProductionDataManager(testRootDisposable)
    }

    private fun draft(text: String, parent: Disposable = testRootDisposable): Editor {
        val panel = CommitMessage(project, false, false, true)
        Disposer.register(parent, panel)
        panel.editorField.setDisposedWith(panel)
        panel.setCommitMessage(text)
        val editor = checkNotNull(panel.editorField.getEditor(true))
        editor.caretModel.moveToOffset(text.length)
        check(CommitMessage.isCommitMessage(editor.document))
        assertTrue("VCS draft not recognized in ${editor.editorKind}", editor.isCommitMessage())
        return editor
    }

    private fun shortcut(editor: Editor, id: String) =
        ActionUtil.getActions(editor.contentComponent).singleOrNull {
            it.shortcutSet === ActionManager.getInstance().getAction(id).shortcutSet
        }

    private fun runShortcut(
        editor: Editor,
        id: String = IdeActions.ACTION_INSERT_INLINE_COMPLETION,
    ) {
        val action = checkNotNull(shortcut(editor, id))
        assertTrue(action.shortcutSet.shortcuts.isNotEmpty())
        EditorTestUtil.executeAction(editor, true, action)
    }

    private fun request(editor: Editor, action: String? = "openai.usage.quota.requestCompletion") {
        if (action == null) EditorTestUtil.performTypingAction(editor, ' ')
        else EditorTestUtil.executeAction(editor, action, true)
        PlatformTestUtil.waitWithEventsDispatching(
            "Missing commit completion",
            { shortcut(editor, IdeActions.ACTION_INSERT_INLINE_COMPLETION) != null },
            15,
        )
    }

    fun testOptInDoesNotEnableOtherTextFields() {
        val prefs = InlinePreferences(allOtherLanguages = true)
        withEditorModel(prefs, answer = { "unexpected" }) { requests ->
            runInEdtAndWait {
                val editor = draft("Fix")
                assertNull(CommitMessageOrigin(editor).capture(3, 4096, CompletionFiles(prefs)))
                val other = EditorTextField("Private input", project, FileTypes.PLAIN_TEXT)
                other.setDisposedWith(testRootDisposable)
                val textEditor = checkNotNull(other.getEditor(true))
                val enabled = prefs.copy(commitMessages = true)
                QuotaSettingsState.getInstance().inlinePreferences = enabled
                assertNotNull(
                    CommitMessageOrigin(editor).capture(3, 4096, CompletionFiles(enabled)),
                )
                assertNull(
                    CommitMessageOrigin(textEditor).capture(4, 4096, CompletionFiles(enabled)),
                )
                assertTrue(requests.isEmpty())
            }
        }
    }

    fun testAutomaticCommitSuggestionUsesOnlyDraftAndAcceptsInsertion() = verifyDraft(null)

    fun testManualCommitSuggestionPreservesSuffix() =
        verifyDraft("openai.usage.quota.requestCompletion")

    fun testStandardManualActionWithoutMainEditorHandler() =
        verifyDraft(IdeActions.ACTION_CALL_INLINE_COMPLETION)

    private fun verifyDraft(action: String?) {
        val automatic = action == null
        val prefs =
            InlinePreferences(
                automatic = automatic,
                commitMessages = true,
                relatedFiles = true,
                disabledLanguages = "TEXT",
                comments = false,
                syncLookup = true,
            )
        withEditorModel(prefs, answer = { "invoices" }) { requests ->
            runInEdtAndWait {
                val file =
                    myFixture.addFileToProject("Billing.txt", "class Billing { private data }")
                FileEditorManager.getInstance(project).openFile(file.virtualFile, false)
                val prefix = "fix: Billing should validate "
                val suffix = if (automatic) "" else " before checkout"
                val editor = draft(if (automatic) prefix.trimEnd() else prefix + suffix)
                // Unit test mode auto-installs handlers even in UNTYPED editors.
                InlineCompletion.remove(editor)
                if (!automatic) editor.caretModel.moveToOffset(prefix.length)
                request(editor, action)
                val prompt = requests.single()
                assertEquals(prefix, prompt.prefix)
                assertEquals(suffix, prompt.suffix)
                assertTrue(prompt.extraFiles.isEmpty())
                assertNull(prompt.filePath)
                assertEquals("$prefix$suffix", editor.document.text)
                runShortcut(editor)
                assertEquals("${prefix}invoices$suffix", editor.document.text)
                assertNull(shortcut(editor, IdeActions.ACTION_INSERT_INLINE_COMPLETION))
            }
        }
    }

    fun testPartialAcceptanceAndEscapeStayLocalToTheDraft() {
        withEditorModel(
            InlinePreferences(commitMessages = true),
            answer = { "invoice totals\nHandle partial refunds" },
        ) { requests ->
            runInEdtAndWait {
                val editor = draft("Fix ")
                InlineCompletion.remove(editor)
                request(editor)
                runShortcut(editor, IdeActions.ACTION_INSERT_INLINE_COMPLETION_WORD)
                assertEquals("Fix invoice", editor.document.text)
                runShortcut(editor, IdeActions.ACTION_INSERT_INLINE_COMPLETION_LINE)
                assertEquals("Fix invoice totals", editor.document.text)
                runShortcut(editor, "EditorEscape")
                assertEquals("Fix invoice totals", editor.document.text)
                assertNull(shortcut(editor, IdeActions.ACTION_INSERT_INLINE_COMPLETION))
                assertEquals(1, requests.size)
            }
        }
    }

    fun testEditPauseAndDisposalInvalidateDraftAndRemoveShortcuts() {
        val prefs = InlinePreferences(commitMessages = true)
        withEditorModel(prefs, answer = { "invoices" }) { requests ->
            runInEdtAndWait {
                val owner = Disposer.newDisposable(testRootDisposable)
                val editor = draft("Fix ", owner)
                InlineCompletion.remove(editor)
                request(editor)
                val original = CommitMessageOrigin(editor)
                WriteCommandAction.runWriteCommandAction(project) {
                    editor.document.insertString(0, "Draft: ")
                }
                assertFalse(original.current())
                assertNull(shortcut(editor, IdeActions.ACTION_INSERT_INLINE_COMPLETION))
                request(editor)
                val pause = "openai.usage.quota.pauseCompletion"
                try {
                    EditorTestUtil.executeAction(editor, pause, true)
                    assertTrue(project.completionPaused())
                    assertNull(shortcut(editor, IdeActions.ACTION_INSERT_INLINE_COMPLETION))
                } finally {
                    if (project.completionPaused())
                        EditorTestUtil.executeAction(editor, pause, true)
                }
                request(editor)
                val updated = CommitMessageOrigin(editor)
                assertTrue(updated.current())
                val component = editor.contentComponent
                val accept =
                    checkNotNull(shortcut(editor, IdeActions.ACTION_INSERT_INLINE_COMPLETION))
                Disposer.dispose(owner)
                assertFalse(ActionUtil.getActions(component).contains(accept))
                PlatformTestUtil.waitWithEventsDispatching(
                    "Commit field did not release its editor",
                    { editor.isDisposed },
                    5,
                )
                assertFalse(updated.current())
                assertEquals(3, requests.size)
            }
        }
    }

    fun testCommitFieldYieldsToAnExistingHandlerOnRequest() {
        withEditorModel(InlinePreferences(commitMessages = true), answer = { "invoices" }) {
            requests ->
            runInEdtAndWait {
                val editor = draft("Fix ")
                val handler = checkNotNull(InlineCompletion.getHandlerOrNull(editor))
                val called = AtomicBoolean()
                val competitor =
                    object : InlineCompletionProvider {
                        override val id = InlineCompletionProviderID("fixture.vcs")

                        override fun isEnabled(event: InlineCompletionEvent) = true

                        override suspend fun getSuggestion(
                            request: InlineCompletionRequest,
                        ): InlineCompletionSuggestion {
                            called.set(true)
                            return InlineCompletionSuggestion.Empty
                        }
                    }
                ExtensionTestUtil.maskExtensions(
                    InlineCompletionProvider.EP_NAME,
                    listOf(competitor),
                    testRootDisposable,
                )
                request(editor)
                handler.invokeEvent(
                    InlineCompletionEvent.ManualCall(editor, competitor.id, UserDataHolderBase()),
                )
                PlatformTestUtil.waitWithEventsDispatching(
                    "Commit completion did not yield to IntelliJ",
                    {
                        called.get() &&
                            shortcut(editor, IdeActions.ACTION_INSERT_INLINE_COMPLETION) == null
                    },
                    15,
                )
                assertSame(handler, InlineCompletion.getHandlerOrNull(editor))
                assertEquals(1, requests.size)
            }
        }
    }

    fun testMarkerBlocksCommitCaptureAndInvalidatesAlreadyCapturedDraft() {
        val rules = CompletionFiles(InlinePreferences(commitMessages = true))
        lateinit var editor: Editor
        lateinit var snapshot: EditorSnapshot
        runInEdtAndWait {
            editor = draft("Fix")
            snapshot = checkNotNull(CommitMessageOrigin(editor).capture(3, 4096, rules))
        }
        runBlocking { assertTrue(snapshot.canSend(project, rules)) }
        val before = CompletionSetupCheck.inspect(project)
        assertFalse(before.noAi || before.restrictedRoot)
        runInEdtAndWait {
            myFixture.addFileToProject(".noai", "")
            assertNull(CommitMessageOrigin(editor).capture(3, 4096, rules))
        }
        runBlocking { assertFalse(snapshot.canSend(project, rules)) }
        val after = CompletionSetupCheck.inspect(project)
        assertTrue(after.noAi || after.restrictedRoot)
    }

    fun testDetachedDraftLosesPermissionEvenBeforeEditorDisposal() {
        val rules = CompletionFiles(InlinePreferences(commitMessages = true))
        lateinit var snapshot: EditorSnapshot
        runInEdtAndWait {
            val editor = draft("Fix")
            snapshot = checkNotNull(CommitMessageOrigin(editor).capture(3, 4096, rules))
            val panel =
                SwingUtilities.getAncestorOfClass(
                    CommitMessage::class.java,
                    editor.contentComponent,
                ) as CommitMessage
            panel.removeAll()
            assertTrue(snapshot.current())
            assertFalse(editor.isCommitMessage())
        }
        runBlocking { assertFalse(snapshot.canSend(project, rules)) }
    }

    fun testCommitFieldOptInIsAnIndependentDraft() = runInEdtAndWait {
        val state = QuotaSettingsState.getInstance()
        val saved = state.state
        val panel = SubscriptionInlineConfigurable()
        try {
            state.inlinePreferences = InlinePreferences()
            val component = panel.createComponent()
            val checkBox =
                component.descendants().filterIsInstance<JCheckBox>().single {
                    it.text == message("settings.completion.commits")
                }
            panel.reset()
            assertFalse(checkBox.isSelected)
            component.setSize(520, 720)
            layoutHeadless(component)
            component.writeUiSnapshot("completion-inline")
            checkBox.doClick(0)
            assertTrue(panel.isModified)
            assertFalse(state.inlinePreferences.commitMessages)
            panel.reset()
            assertFalse(checkBox.isSelected)
            checkBox.doClick(0)
            panel.apply()
            assertTrue(state.inlinePreferences.commitMessages)
            assertFalse(state.inlinePreferences.allOtherLanguages)
            assertFalse(panel.isModified)
            checkBox.doClick(0)
            panel.apply()
            assertFalse(state.inlinePreferences.commitMessages)
        } finally {
            panel.disposeUIResources()
            state.loadState(saved)
        }
    }
}

package de.moritzf.quota.idea.completion

import com.intellij.codeInsight.inline.completion.InlineCompletionEvent
import com.intellij.codeInsight.inline.completion.InlineCompletionProvider
import com.intellij.codeInsight.inline.completion.InlineCompletionProviderID
import com.intellij.codeInsight.inline.completion.InlineCompletionRequest
import com.intellij.codeInsight.inline.completion.options.InlineCompletionConfigurable
import com.intellij.codeInsight.inline.completion.session.InlineCompletionContext
import com.intellij.codeInsight.inline.completion.suggestion.InlineCompletionSuggestion
import com.intellij.codeInsight.inline.completion.testInlineCompletion
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.openapi.actionSystem.KeyboardShortcut
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.keymap.KeymapManager
import com.intellij.testFramework.ExtensionTestUtil
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.testFramework.runInEdtAndWait
import de.moritzf.proxy.fim.FimContext
import de.moritzf.proxy.fim.FimSchema
import de.moritzf.quota.idea.settings.CompletionProfile
import de.moritzf.quota.idea.settings.CompletionSetupCheck
import de.moritzf.quota.idea.settings.InlinePreferences
import de.moritzf.quota.idea.settings.QuotaSettingsState
import de.moritzf.quota.idea.settings.SubscriptionInlineConfigurable
import javax.swing.KeyStroke
import kotlinx.coroutines.runBlocking

/** Run with ./gradlew test -PeditorFixture. The platform test DSL dispatches Tab on the EDT. */
class SubscriptionEditorFixtureTest : BasePlatformTestCase() {
    override fun runInDispatchThread() = false

    fun testSettings() = verifySettings()

    private class CompetingProvider : InlineCompletionProvider {
        var calls = 0
        override val id = InlineCompletionProviderID("fixture.competing")

        override fun isEnabled(event: InlineCompletionEvent): Boolean {
            calls++
            return true
        }

        override suspend fun getSuggestion(request: InlineCompletionRequest) =
            InlineCompletionSuggestion.Empty
    }

    fun testEditorSetupCheck() {
        val competing = CompetingProvider()
        val keymap = KeymapManager.getInstance().activeKeymap.deriveKeymap("Setup check fixture")
        val request = "openai.usage.quota.requestCompletion"
        val shortcut = KeyboardShortcut(KeyStroke.getKeyStroke("ctrl shift F11"), null)
        keymap.addShortcut(request, shortcut)
        keymap.addShortcut(IdeActions.ACTION_CALL_INLINE_COMPLETION, shortcut)
        runInEdtAndWait {
            installCompetingProvider(competing)
        }
        val report = CompletionSetupCheck.inspect(project, keymap)
        check(report.registered && report.earlier.size == 1 && report.later.isEmpty())
        check(report.manual.isNotEmpty() && report.shared == report.manual)
        check(report.accept != null)
        check(competing.calls == 0)
    }

    private fun installCompetingProvider(competing: CompetingProvider, oursFirst: Boolean = false) {
        val ours = InlineCompletionProvider.extensions().single { it is SubscriptionInlineProvider }
        ExtensionTestUtil.maskExtensions(
            InlineCompletionProvider.EP_NAME,
            if (oursFirst) listOf(ours, competing) else listOf(competing, ours),
            testRootDisposable,
        )
    }

    fun testFocusedTypingYieldsToOtherProvidersInsideWords() =
        verifyTypingYields("Example.txt", "val x = get<caret>Name()")

    fun testTypingYieldsToOtherProvidersForUnlistedLanguages() =
        verifyTypingYields("example.toml", "answer = <caret>")

    private fun verifyTypingYields(name: String, text: String) {
        val state = QuotaSettingsState.getInstance()
        val saved = state.state
        try {
            state.completionProfile = CompletionProfile(true, "fixture", "fixture")
            state.inlinePreferences = InlinePreferences()
            runInEdtAndWait {
                myFixture.configureByText(name, text)
                val competing = CompetingProvider()
                installCompetingProvider(competing, oursFirst = true)
                myFixture.type('U')
                check(competing.calls > 0)
            }
        } finally {
            state.loadState(saved)
        }
    }

    fun testNewPrivacyMarkerBlocksAlreadyCapturedCode() {
        val rules = CompletionFiles(InlinePreferences())
        lateinit var snapshot: EditorSnapshot
        runInEdtAndWait {
            myFixture.configureByText("Example.txt", "val x = <caret>")
            val doc = myFixture.editor.document
            val pos = myFixture.editor.caretModel.offset
            val context = checkNotNull(rules.localContext(myFixture.file, doc, pos, 4096))
            snapshot =
                EditorSnapshot(
                    context,
                    "",
                    pos,
                    SourceVersion(myFixture.file.virtualFile, doc),
                    emptyList(),
                )
        }
        runBlocking { check(snapshot.canSend(project, rules)) }
        runInEdtAndWait {
            myFixture.addFileToProject(".noai", "")
        }
        check(snapshot.current())
        runBlocking { check(!snapshot.canSend(project, rules)) }
    }

    private fun verifySettings() = runInEdtAndWait {
        val settings = InlineCompletionConfigurable()
        try {
            check(settings.configurables.any { it is SubscriptionInlineConfigurable })
            checkNotNull(settings.createComponent())
            settings.reset()
            check(
                !settings.configurables
                    .filterIsInstance<SubscriptionInlineConfigurable>()
                    .single()
                    .isModified,
            )
        } finally {
            settings.disposeUIResources()
        }
    }

    fun testTab() = verify("tab")

    fun testAutomatic() = verify("automatic")

    fun testManual() = verify("manual")

    fun testEscape() = verify("escape")

    fun testWord() = verify("word")

    fun testLine() = verify("line")

    fun testContinuation() = verify("continuation")

    fun testProjectContext() = verify("project")

    fun testExcluded() = verify("excluded")

    fun testNoAiMarker() = verify("noai")

    fun testDisabledLanguage() = verify("language")

    fun testComment() = verify("comment")

    fun testSingleLine() = verify("single")

    fun testCachedPopup() = verify("popup")

    fun testPopupWithProjectContext() = verify("relatedPopup")

    fun testEditedRelatedFileInvalidatesPopup() = verify("stalePopup")

    fun testProjectPause() = verify("pause")

    private fun verify(mode: String) {
        val popup = mode in setOf("popup", "relatedPopup", "stalePopup")
        val related = mode in setOf("project", "relatedPopup", "stalePopup")
        val prefix =
            if (mode == "comment") "// return"
            else "// Helper and Private\nfun add(a: Int, b: Int): Int {\n    return"
        val suffix = "\n}\n"
        val insert = if (mode == "line") "a + b\n    // end" else "a + b"
        val preferences =
            InlinePreferences(
                automatic = mode != "manual",
                relatedFiles = related,
                comments = mode != "comment",
                multiline = mode != "single",
                syncLookup = popup,
                exclusions = if (mode == "excluded") "Example.txt" else "Private.txt",
            )
        withEditorModel(
            preferences,
            answer = { insert + if (mode == "single") "\nsecond()" else "" },
        ) { requests ->
            fun ghost() = InlineCompletionContext.getOrNull(myFixture.editor)?.textToInsert()
            runInEdtAndWait {
                if (related) {
                    project.service<ProjectCompletionContext>()
                    for (name in listOf("Helper", "Private", "Unrelated", "Shared")) {
                        val file = myFixture.addFileToProject("$name.txt", "class $name { }")
                        FileEditorManager.getInstance(project).openFile(file.virtualFile, false)
                        if (name == "Unrelated" || name == "Shared") {
                            val document =
                                checkNotNull(
                                    FileDocumentManager.getInstance().getDocument(file.virtualFile),
                                )
                            WriteCommandAction.runWriteCommandAction(project) {
                                document.insertString(
                                    0,
                                    if (name == "Shared") "fun fromHelper(x: Helper)\n"
                                    else "// different topic\n",
                                )
                            }
                        }
                    }
                }
                if (mode == "noai") myFixture.addFileToProject(".noai", "")
                val space = if (mode == "automatic") "" else " "
                myFixture.configureByText("Example.txt", "$prefix$space<caret>$suffix")
                if (mode == "pause") {
                    val action =
                        checkNotNull(
                            ActionManager.getInstance()
                                .getAction("openai.usage.quota.pauseCompletion"),
                        )
                    myFixture.testAction(action)
                    try {
                        check(project.completionPaused())
                        myFixture.performEditorAction(IdeActions.ACTION_CALL_INLINE_COMPLETION)
                        check(ghost() == null && requests.isEmpty())
                    } finally {
                        if (project.completionPaused()) myFixture.testAction(action)
                    }
                    check(!project.completionPaused())
                }
                if (mode == "language") preferences.disabledLanguages = myFixture.file.language.id
                when (mode) {
                    "manual" -> {
                        val competing = CompetingProvider()
                        installCompetingProvider(competing)
                        myFixture.testAction(
                            checkNotNull(
                                ActionManager.getInstance()
                                    .getAction("openai.usage.quota.requestCompletion"),
                            ),
                        )
                        check(competing.calls == 0)
                    }
                    "automatic" -> myFixture.type(' ')
                    else -> myFixture.performEditorAction(IdeActions.ACTION_CALL_INLINE_COMPLETION)
                }
                if (mode in setOf("excluded", "language", "comment", "noai")) {
                    PlatformTestUtil.waitWithEventsDispatching(
                        "Filtered session still active",
                        { ghost() == null },
                        8,
                    )
                    check(requests.isEmpty())
                    if (mode == "noai") {
                        check(
                            CompletionFiles(preferences)
                                .localContext(
                                    myFixture.file,
                                    myFixture.editor.document,
                                    myFixture.editor.caretModel.offset,
                                    4096,
                                ) == null,
                        )
                    }
                    return@runInEdtAndWait
                }
                PlatformTestUtil.waitWithEventsDispatching(
                    "Missing suggestion",
                    { ghost() == insert },
                    8,
                )
                check(myFixture.editor.document.text == "$prefix $suffix")
                when (mode) {
                    "popup",
                    "relatedPopup",
                    "stalePopup" -> {
                        val local =
                            FimContext(
                                FimSchema.UNKNOWN_CHAT,
                                "$prefix ",
                                suffix,
                                "Example.txt",
                                languageHint = "txt",
                            )
                        check(
                            service<EditorCompletionService>().lookup(myFixture.editor, local) ==
                                insert,
                        )
                        if (related) {
                            val body = requests.single().extraFiles.joinToString { it.content }
                            check("class Helper" in body && "class Shared" in body)
                            check("class Private" !in body && "class Unrelated" !in body)
                        }
                        if (mode == "stalePopup") {
                            val helper =
                                FileEditorManager.getInstance(project).openFiles.single {
                                    it.name == "Helper.txt"
                                }
                            val doc =
                                checkNotNull(FileDocumentManager.getInstance().getDocument(helper))
                            WriteCommandAction.runWriteCommandAction(project) {
                                doc.insertString(0, "// changed\n")
                            }
                            check(
                                service<EditorCompletionService>()
                                    .lookup(myFixture.editor, local) == null,
                            )
                            return@runInEdtAndWait
                        }
                        val items = myFixture.completeBasic()
                        check(
                            items?.any {
                                it.getUserData(SubscriptionPopupContributor.OWN_ITEM) == true &&
                                    it.lookupString == insert
                            } == true,
                        )
                        myFixture.performEditorAction("EditorEscape")
                    }
                    "escape" -> myFixture.performEditorAction("EditorEscape")
                    "word",
                    "line" -> {
                        myFixture.performEditorAction(
                            if (mode == "line") IdeActions.ACTION_INSERT_INLINE_COMPLETION_LINE
                            else IdeActions.ACTION_INSERT_INLINE_COMPLETION_WORD,
                        )
                        val part =
                            myFixture.editor.document.text
                                .removePrefix("$prefix ")
                                .removeSuffix(suffix)
                        check(part.isNotEmpty() && part != insert && part + ghost() == insert)
                        if (mode == "line") check(part.trimEnd() == "a + b")
                    }
                    "continuation" -> {
                        myFixture.type('a')
                        check(ghost() == " + b")
                    }
                }
            }
            if (popup || mode in setOf("excluded", "language", "comment", "noai"))
                return@withEditorModel
            if (mode == "tab") myFixture.testInlineCompletion { insertWithTab() }
            runInEdtAndWait {
                if (mode != "tab" && mode != "escape")
                    myFixture.performEditorAction(IdeActions.ACTION_INSERT_INLINE_COMPLETION)
                check(ghost() == null)
                myFixture.checkResult(
                    "$prefix ${if (mode == "escape") "" else insert}<caret>$suffix",
                )
            }
            val request = requests.single()
            check(
                request.schema == FimSchema.QWEN &&
                    request.prefix == "$prefix " &&
                    request.suffix == suffix,
            )
            check(request.extraFiles.any { "class Helper" in it.content } == related)
            check(
                request.extraFiles.none {
                    "class Private" in it.content || "class Unrelated" in it.content
                },
            )
        }
    }
}

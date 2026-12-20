package de.moritzf.quota.idea.completion

import com.intellij.codeInsight.inline.completion.options.InlineCompletionConfigurable
import com.intellij.codeInsight.inline.completion.session.InlineCompletionContext
import com.intellij.codeInsight.inline.completion.testInlineCompletion
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.testFramework.EdtTestUtil
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.sun.net.httpserver.HttpServer
import de.moritzf.proxy.fim.FimContext
import de.moritzf.proxy.fim.FimSchema
import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.compatible.CompatibleApiKeyStore
import de.moritzf.quota.idea.settings.CompletionProfile
import de.moritzf.quota.idea.settings.InlinePreferences
import de.moritzf.quota.idea.settings.ProviderAccount
import de.moritzf.quota.idea.settings.QuotaSettingsState
import de.moritzf.quota.idea.settings.SubscriptionInlineConfigurable
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

/** Run with ./gradlew test -PeditorFixture. The platform test DSL dispatches Tab on the EDT. */
class SubscriptionEditorFixtureTest : BasePlatformTestCase() {
    override fun runInDispatchThread() = false

    fun testSettings() = verifySettings()

    private fun verifySettings() =
        EdtTestUtil.runInEdtAndWait<Throwable> {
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

    fun testDisabledLanguage() = verify("language")

    fun testComment() = verify("comment")

    fun testSingleLine() = verify("single")

    fun testCachedPopup() = verify("popup")

    fun testProjectPause() = verify("pause")

    private fun verify(mode: String) {
        val prefix =
            if (mode == "comment") "// return"
            else "// Helper and Private\nfun add(a: Int, b: Int): Int {\n    return"
        val suffix = "\n}\n"
        val insert = if (mode == "line") "a + b\n    // end" else "a + b"
        val requests = CopyOnWriteArrayList<String>()
        val upstream = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        upstream.createContext("/v1/completions") { exchange ->
            requests += exchange.requestBody.bufferedReader().readText()
            val text = insert.replace("\n", "\\n") + if (mode == "single") "\\nsecond()" else ""
            val body = """{"choices":[{"text":"$text"}]}""".toByteArray()
            exchange.responseHeaders.set("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        val state = QuotaSettingsState.getInstance()
        val saved = state.state
        val account = ProviderAccount.create(QuotaProviderType.OPENAI_COMPATIBLE, "Fixture", false)
        val store = CompatibleApiKeyStore.forAccount(account.id)
        upstream.start()
        try {
            account.setExtra(
                ProviderAccount.EXTRA_COMPATIBLE_BASE_URL,
                "http://127.0.0.1:${upstream.address.port}/v1",
            )
            account.setExtra(ProviderAccount.EXTRA_COMPATIBLE_MODELS, "qwen2.5-coder")
            store.save("test")
            state.accounts = mutableListOf(account)
            state.openAiProxyEnabled = false
            state.completionProfile =
                CompletionProfile(true, account.id, "api-${account.id}/qwen2.5-coder")
            state.inlinePreferences =
                InlinePreferences(
                    automatic = mode != "manual",
                    relatedFiles = mode == "project",
                    comments = mode != "comment",
                    multiline = mode != "single",
                    syncLookup = mode == "popup",
                    exclusions = if (mode == "excluded") "Example.txt" else "Private.txt",
                )
            fun ghost() = InlineCompletionContext.getOrNull(myFixture.editor)?.textToInsert()
            EdtTestUtil.runInEdtAndWait<Throwable> {
                if (mode == "project") {
                    for (name in listOf("Helper", "Private")) {
                        val file = myFixture.addFileToProject("$name.txt", "class $name { }")
                        FileEditorManager.getInstance(project).openFile(file.virtualFile, false)
                    }
                }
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
                if (mode == "language")
                    state.inlinePreferences.disabledLanguages = myFixture.file.language.id
                when (mode) {
                    "manual" ->
                        myFixture.testAction(
                            checkNotNull(
                                ActionManager.getInstance()
                                    .getAction("openai.usage.quota.requestCompletion"),
                            ),
                        )
                    "automatic" -> myFixture.type(' ')
                    else -> myFixture.performEditorAction(IdeActions.ACTION_CALL_INLINE_COMPLETION)
                }
                if (mode in setOf("excluded", "language", "comment")) {
                    PlatformTestUtil.waitWithEventsDispatching(
                        "Filtered session still active",
                        { ghost() == null },
                        8,
                    )
                    check(requests.isEmpty())
                    return@runInEdtAndWait
                }
                PlatformTestUtil.waitWithEventsDispatching(
                    "Missing suggestion",
                    { ghost() == insert },
                    8,
                )
                check(myFixture.editor.document.text == "$prefix $suffix")
                when (mode) {
                    "popup" -> {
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
            if (mode in setOf("excluded", "language", "comment", "popup")) return
            if (mode == "tab") myFixture.testInlineCompletion { insertWithTab() }
            EdtTestUtil.runInEdtAndWait<Throwable> {
                if (mode != "tab" && mode != "escape")
                    myFixture.performEditorAction(IdeActions.ACTION_INSERT_INLINE_COMPLETION)
                check(ghost() == null)
                myFixture.checkResult(
                    "$prefix ${if (mode == "escape") "" else insert}<caret>$suffix",
                )
            }
            check(requests.single().contains("return <|fim_suffix|>\\n}"))
            check(requests.single().contains("class Helper") == (mode == "project"))
            check(!requests.single().contains("class Private"))
        } finally {
            upstream.stop(0)
            store.clear()
            state.loadState(saved)
        }
    }
}

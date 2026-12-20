package de.moritzf.quota.idea.completion

import com.intellij.openapi.util.JDOMUtil
import com.intellij.util.xmlb.XmlSerializer
import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.settings.CompletionPolicy
import de.moritzf.quota.idea.settings.CompletionProfile
import de.moritzf.quota.idea.settings.InlinePreferences
import de.moritzf.quota.idea.settings.ProviderAccount
import de.moritzf.quota.idea.settings.ProxyTestSettings
import de.moritzf.quota.idea.settings.QuotaSettingsDraft
import de.moritzf.quota.idea.settings.QuotaSettingsState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CompletionSettingsTest {
    @Test
    fun allOthersRequiresOptInForNewLanguagesAndUnfamiliarExtensions() {
        val defaults = CompletionLanguages(InlinePreferences())
        val enabled = CompletionLanguages(InlinePreferences(allOtherLanguages = true))
        for ((language, extension) in
            listOf(
                "JAVA" to "java",
                "kotlin" to "kts",
                "TEXT" to "txt",
                "Python" to "PY",
                "TypeScript JSX" to "tsx",
                "Scala 3" to "scala",
                "sbt" to "sbt",
                "HCL-Terraform" to "tf",
                "Markdown" to "md",
                "Properties" to "properties",
            )) {
            assertTrue(defaults.accepts(language, extension))
        }
        for ((language, extension) in
            listOf(
                "NewPlugin" to "java",
                "NewPlugin" to "example",
                "TEXT" to "log",
                "TEXT" to null,
                "Python" to "pyw",
                "JAVA" to "txt",
                "TOML" to "toml",
            )) {
            assertFalse(defaults.accepts(language, extension))
            assertTrue(enabled.accepts(language, extension))
        }
        val excluded =
            CompletionLanguages(
                InlinePreferences(disabledLanguages = "JAVA,NewPlugin", allOtherLanguages = true),
            )
        assertFalse(excluded.accepts("JAVA", "java"))
        assertFalse(excluded.accepts("NewPlugin", "example"))
    }

    @Test
    fun legacySettingsDefaultToListedLanguagesAndPersistExplicitOptIn() {
        fun load(xml: String) =
            QuotaSettingsState().apply {
                loadState(
                    XmlSerializer.deserialize(JDOMUtil.load(xml), QuotaSettingsState::class.java),
                )
            }
        val state =
            load(
                """
                <component name="OpenAiUsageQuotaSettings">
                  <option name="inlinePreferences">
                    <InlinePreferences><option name="disabledLanguages" value="JAVA,NewPlugin" /></InlinePreferences>
                  </option>
                </component>
                """
                    .trimIndent(),
            )
        val original = InlinePreferences(disabledLanguages = "JAVA,NewPlugin")
        assertEquals(original, state.inlinePreferences)
        assertFalse(state.inlinePreferences.commitMessages)
        for (enabled in listOf(true, false)) {
            val preferences = original.copy(allOtherLanguages = enabled, commitMessages = !enabled)
            QuotaSettingsDraft.from(state).copy(inlinePreferences = preferences).applyTo(state)
            val xml = JDOMUtil.write(XmlSerializer.serialize(state.state))
            assertEquals(preferences, load(xml).inlinePreferences)
        }
    }

    @Test
    fun retiredProxyOptionsCannotOptUsersIntoEditorCompletion() {
        val old =
            JDOMUtil.load(
                """<component name="OpenAiUsageQuotaSettings">
                <option name="openAiProxyEnabled" value="true" />
                <option name="openAiProxyPort" value="14500" />
                <option name="proxyCompletionsEnabled" value="true" />
                <option name="proxyCompletionsModelId" value="gh-gpt-41-copilot" />
                <option name="proxyCompletionsPriorityTier" value="true" />
            </component>""",
            )
        val state = QuotaSettingsState()
        state.loadState(XmlSerializer.deserialize(old, QuotaSettingsState::class.java))
        assertTrue(state.openAiProxyEnabled)
        assertEquals(14500, state.openAiProxyPort)
        assertEquals(CompletionProfile(), state.completionProfile)
        assertFalse("proxyCompletions" in JDOMUtil.write(XmlSerializer.serialize(state.state)))
    }

    @Test
    fun profileIsOptInAndIndependentOfServerAndRemovedAccount() {
        val state = QuotaSettingsState()
        state.openAiProxyEnabled = true
        assertFalse(state.completionProfile.config().enabled)
        val account = ProviderAccount.create(QuotaProviderType.GITHUB, "Test", true)
        val profile =
            CompletionProfile(true, account.id, "model", inputTokens = 2048, outputTokens = 128)
        val prefs =
            InlinePreferences(CompletionPolicy.BALANCED, automatic = false, comments = false)
        val draft =
            QuotaSettingsDraft.from(state)
                .copy(
                    accounts = listOf(account),
                    proxyEnabled = false,
                    completionProfile = profile,
                    inlinePreferences = prefs,
                )
        draft.applyTo(state)
        assertTrue(state.completionProfile.config().enabled)
        assertEquals(6144, state.completionProfile.config().maxPromptChars)
        assertFalse(state.openAiProxyEnabled)
        val saved = state.state
        state.completionProfile.modelId = "changed"
        state.inlinePreferences.comments = true
        state.loadState(saved)
        assertEquals(profile, state.completionProfile)
        assertEquals(prefs, state.inlinePreferences)
        draft.copy(accounts = emptyList()).applyTo(state)
        assertFalse(state.completionProfile.config().enabled)
    }

    @Test
    fun discoveryUsesOnlySelectedDraftAccountWithProxyOff() {
        val state = QuotaSettingsState()
        val accounts =
            listOf("first", "second").map { id ->
                ProviderAccount(id, QuotaProviderType.OPENAI_COMPATIBLE.id, id).apply {
                    setExtra(ProviderAccount.EXTRA_COMPATIBLE_BASE_URL, "https://$id.invalid/v1")
                    setExtra(ProviderAccount.EXTRA_COMPATIBLE_MODELS, "qwen2.5-coder")
                }
            }
        state.accounts = accounts.toMutableList()
        state.subscriptionProxyEnabledProviders.clear()
        val draft = ProxyTestSettings(state, accounts.associate { it.id to "draft" })
        val model = draft.editorCatalog("second").models.single()
        assertEquals("api-second/qwen2.5-coder", model.localId)
        assertEquals(CompletionFormat.QWEN, CompletionFormat.AUTO.resolve(model))
        assertFalse(state.openAiProxyEnabled)
    }

    @Test
    fun importedInvalidGlobsBlockCompletionUntilFixed() {
        val prefs = InlinePreferences(exclusions = "[")
        assertNull(CompletionFiles.forPreferences(prefs))
        prefs.exclusions = "private/**"
        assertFalse(
            checkNotNull(CompletionFiles.forPreferences(prefs)).allowedPath("private/name.kt"),
        )
    }

    @Test
    fun exclusionsCoverSensitiveFilesAndProjectRelativePatterns() {
        val files =
            CompletionFiles(
                InlinePreferences(
                    exclusions = "*.txt, config/**, **/*.generated.kt, **/private/**",
                ),
            )
        for (path in
            listOf(
                ".env",
                ".env.prod",
                "app/.env",
                "src/id_rsa",
                "test/key.PEM",
                ".idea/workspace.xml",
                "docs/note.txt",
                "config/local/data.kt",
                "private/name.kt",
                "src/private/name.kt",
                "code.generated.kt",
                "src/code.generated.kt",
            )) {
            assertFalse(files.allowedPath(path), path)
        }
        assertTrue(files.allowedPath("src/A.kt"))
    }
}

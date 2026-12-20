package de.moritzf.quota.idea.completion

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
    fun profileIsOptInAndIndependentOfServerAndRemovedAccount() {
        val state = QuotaSettingsState()
        state.openAiProxyEnabled = true
        state.proxyCompletionsModelId = "legacy"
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
        assertFalse(state.completionsConfig().enabled)
        val saved = state.state
        state.completionProfile.modelId = "changed"
        state.inlinePreferences.comments = true
        state.loadState(saved)
        assertEquals(profile, state.completionProfile)
        assertEquals(prefs, state.inlinePreferences)
        draft.copy(accounts = emptyList()).applyTo(state)
        assertFalse(state.completionProfile.config().enabled)
        assertEquals("legacy", state.proxyCompletionsModelId)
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

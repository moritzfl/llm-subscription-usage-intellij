package de.moritzf.quota.idea.settings

import com.intellij.openapi.diagnostic.Logger
import de.moritzf.quota.idea.auth.QuotaAuthService
import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.cursor.CursorCredentialsStore
import de.moritzf.quota.idea.github.GitHubAuthService
import de.moritzf.quota.idea.github.GitHubCredentialsStore
import de.moritzf.quota.idea.kimi.KimiAuthService
import de.moritzf.quota.idea.kimi.KimiCredentialsStore
import de.moritzf.quota.idea.minimax.MiniMaxApiKeyStore
import de.moritzf.quota.idea.mistral.MistralApiKeyStore
import de.moritzf.quota.idea.mistral.MistralSessionCookieStore
import de.moritzf.quota.idea.ollama.OllamaApiKeyStore
import de.moritzf.quota.idea.opencode.LegacyOpenCodeSecrets
import de.moritzf.quota.idea.opencode.OpenCodeAuthService
import de.moritzf.quota.idea.zai.ZaiApiKeyStore

internal object AccountSecrets {
    fun clear(account: ProviderAccount) {
        val id = account.id
        when (account.providerType()) {
            QuotaProviderType.ANTIGRAVITY ->
                Unit // Removing the entry never logs out the external CLI.
            QuotaProviderType.AZURE -> Unit // Removing the entry never logs out Azure CLI.
            QuotaProviderType.OPEN_AI,
            QuotaProviderType.CLAUDE,
            QuotaProviderType.JETBRAINS,
            QuotaProviderType.SUPERGROK -> runCatching {
                    val type = account.providerType()!!
                    QuotaAuthService.getInstance().clearCredentials(id, type)
                    QuotaAuthService.getInstance().forgetAccount(id)
                }
                    .onFailure { LOG.warn("Failed to clear OAuth credentials for account $id", it) }
            QuotaProviderType.MISTRAL -> {
                MistralSessionCookieStore.forAccount(id).clear()
                MistralApiKeyStore.forAccount(id).clear()
            }
            QuotaProviderType.OLLAMA -> OllamaApiKeyStore.forAccount(id).clear()
            QuotaProviderType.ZAI -> ZaiApiKeyStore.forAccount(id).clear()
            QuotaProviderType.MINIMAX -> {
                MiniMaxApiKeyStore.forAccount(id).clear()
                runCatching {
                    QuotaAuthService.getInstance().clearCredentials(id, QuotaProviderType.MINIMAX)
                    QuotaAuthService.getInstance().forgetAccount(id)
                }
                    .onFailure {
                        LOG.warn("Failed to clear MiniMax Code login for account $id", it)
                    }
            }
            QuotaProviderType.OPENAI_COMPATIBLE,
            QuotaProviderType.LITELLM ->
                de.moritzf.quota.idea.compatible.CompatibleApiKeyStore.forAccount(id).clear()
            QuotaProviderType.CURSOR -> CursorCredentialsStore.forAccount(id).clearSessionCookie()
            QuotaProviderType.OPEN_CODE -> {
                OpenCodeAuthService.getInstance().clearCredentials(id)
                LegacyOpenCodeSecrets.clear(id)
            }
            QuotaProviderType.GITHUB -> {
                runCatching { GitHubAuthService.forAccount(id).clearCredentials() }
                    .onFailure {
                        LOG.warn("Failed to clear GitHub credentials for account $id", it)
                    }
                GitHubCredentialsStore.forAccount(id).clear()
                GitHubAuthService.forgetAccount(id)
            }
            QuotaProviderType.KIMI -> {
                runCatching { KimiAuthService.forAccount(id).clearCredentials() }
                    .onFailure { LOG.warn("Failed to clear Kimi credentials for account $id", it) }
                KimiCredentialsStore.forAccount(id).clear()
                KimiAuthService.forgetAccount(id)
            }
            null -> Unit
        }
    }

    private val LOG = Logger.getInstance(AccountSecrets::class.java)
}

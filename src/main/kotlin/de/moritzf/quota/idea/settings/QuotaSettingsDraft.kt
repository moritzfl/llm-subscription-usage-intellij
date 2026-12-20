package de.moritzf.quota.idea.settings

import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.compatible.isCompatibleConnection
import de.moritzf.quota.idea.mcp.McpServerSyncTarget

internal class InvalidAccountSettings(
    val accountId: String,
    reason: String,
    cause: Throwable? = null,
) : IllegalArgumentException(reason, cause)

internal fun ProviderAccount.nameError(accounts: List<ProviderAccount>): String? {
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return message("settings.account.name.required")
    if (
        accounts.any { it.id != id && it.typeId == typeId && it.name.trim().equals(trimmed, true) }
    ) {
        return message("settings.account.name.duplicate", providerType()?.displayName ?: typeId)
    }
    return null
}

/** Editable configuration only: applying a dialog must never overwrite live quota caches. */
internal data class QuotaSettingsDraft(
    val location: String,
    val displayMode: String,
    val showRemainingQuota: Boolean,
    val indicatorColorMode: QuotaColorMode,
    val popupColorMode: QuotaColorMode,
    val source: String,
    val compactProviders: List<String>,
    val accounts: List<ProviderAccount>,
    val syncMcp: Boolean,
    val syncTargets: List<McpServerSyncTarget>,
    val proxyEnabled: Boolean,
    val proxyPort: Int,
    val proxyLogging: Boolean,
    val proxyProviders: List<String>,
    val completionsEnabled: Boolean,
    val completionsModel: String,
    val completionsTokens: Int,
    val completionsRpm: Int,
    val completionsTimeout: Int,
    val completionsPriority: Boolean,
    val completionProfile: CompletionProfile,
    val inlinePreferences: InlinePreferences,
) {
    fun validate() {
        var cliAccountSeen = false
        accounts.forEach { account ->
            account.nameError(accounts)?.let { throw InvalidAccountSettings(account.id, it) }
            if (
                account.providerType() == QuotaProviderType.JETBRAINS && account.jetBrainsUsesCli()
            ) {
                if (cliAccountSeen) {
                    throw InvalidAccountSettings(account.id, message("settings.jetbrains.oneCli"))
                }
                cliAccountSeen = true
            }
        }
        accounts
            .filter { it.providerType().isCompatibleConnection() }
            .forEach { account ->
                try {
                    de.moritzf.quota.compatible.CompatibleEndpoint.parse(
                        account.extra(ProviderAccount.EXTRA_COMPATIBLE_BASE_URL).orEmpty(),
                        account.extra(ProviderAccount.EXTRA_COMPATIBLE_MODELS).orEmpty(),
                    )
                } catch (failure: IllegalArgumentException) {
                    throw InvalidAccountSettings(account.id, "${account.name}: ${failure.message}")
                }
            }
        accounts
            .filter { it.providerType() == QuotaProviderType.OLLAMA }
            .forEach { account ->
                val reset = account.extra(ProviderAccount.EXTRA_OLLAMA_MONTHLY_RESET)
                if (
                    !reset.isNullOrBlank() &&
                        de.moritzf.quota.ollama.OllamaResetSchedule.parseMonthlyAnchor(reset) ==
                            null
                ) {
                    throw InvalidAccountSettings(
                        account.id,
                        message("settings.ollama.reset.invalid", account.name),
                    )
                }
            }
    }

    fun applyTo(state: QuotaSettingsState) =
        synchronized(state) {
            state.indicatorLocation = location
            state.statusBarDisplayMode = displayMode
            state.showRemainingQuota = showRemainingQuota
            state.indicatorColorMode = indicatorColorMode
            state.popupColorMode = popupColorMode
            state.indicatorSource = source
            state.compactIndicatorProviders = compactProviders.toMutableList()
            state.accounts = QuotaSettingsState.sanitizeAccounts(accounts).toMutableList()
            state.syncLegacyAccountFields()
            state.syncIntellijMcpServerUrl = syncMcp
            state.mcpServerSyncTargets = syncTargets.map { it.copy() }.toMutableList()
            state.openAiProxyEnabled = proxyEnabled
            state.openAiProxyPort = proxyPort
            state.openAiProxyLogRequests = proxyLogging
            state.subscriptionProxyEnabledProviders = proxyProviders.toMutableList()
            state.proxyCompletionsEnabled = completionsEnabled
            state.proxyCompletionsModelId = completionsModel
            state.proxyCompletionsMaxOutputTokens = completionsTokens
            state.proxyCompletionsMaxRequestsPerMinute = completionsRpm
            state.proxyCompletionsTimeoutSeconds = completionsTimeout
            state.proxyCompletionsPriorityTier = completionsPriority
            state.completionProfile = completionProfile.forAccounts(state.accounts)
            state.inlinePreferences = inlinePreferences.copy()
        }

    companion object {
        fun from(state: QuotaSettingsState): QuotaSettingsDraft =
            synchronized(state) {
                QuotaSettingsDraft(
                    state.indicatorLocation,
                    state.statusBarDisplayMode,
                    state.showRemainingQuota,
                    state.indicatorColorMode,
                    state.popupColorMode,
                    state.indicatorSource,
                    state.compactIndicatorProviders.toList(),
                    state.accounts.map { it.snapshot() },
                    state.syncIntellijMcpServerUrl,
                    state.mcpServerSyncTargets.map { it.normalized() },
                    state.openAiProxyEnabled,
                    state.openAiProxyPort,
                    state.openAiProxyLogRequests,
                    state.subscriptionProxyEnabledProviders.toList(),
                    state.proxyCompletionsEnabled,
                    state.proxyCompletionsModelId,
                    state.proxyCompletionsMaxOutputTokens,
                    state.proxyCompletionsMaxRequestsPerMinute,
                    state.proxyCompletionsTimeoutSeconds,
                    state.proxyCompletionsPriorityTier,
                    state.completionProfile.copy(),
                    state.inlinePreferences.copy(),
                )
            }
    }
}

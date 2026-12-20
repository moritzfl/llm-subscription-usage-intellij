package de.moritzf.quota.idea.settings

import de.moritzf.proxy.fim.CompletionsConfig
import de.moritzf.proxy.subscription.SubscriptionModelCatalog
import de.moritzf.quota.idea.common.IdeProxyBuildContext
import de.moritzf.quota.idea.common.ProviderCatalog
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.completion.CompletionFormat

/** Separate opt-in: existing proxy users must never start sending editor text on upgrade. */
data class CompletionProfile(
    var enabled: Boolean = false,
    var accountId: String = "",
    var modelId: String = "",
    var format: CompletionFormat = CompletionFormat.AUTO,
    var inputTokens: Int = 4096,
    var outputTokens: Int = CompletionsConfig.DEFAULT_MAX_OUTPUT_TOKENS,
    var requestsPerMinute: Int = CompletionsConfig.DEFAULT_MAX_REQUESTS_PER_MINUTE,
    var timeoutSeconds: Int = CompletionsConfig.DEFAULT_TIMEOUT_SECONDS,
    var priority: Boolean = false,
) {
    internal fun forAccounts(accounts: List<ProviderAccount>): CompletionProfile =
        if (accountId.isBlank() || accounts.any { it.id == accountId }) copy()
        else copy(enabled = false, accountId = "", modelId = "", format = CompletionFormat.AUTO)

    fun config(): CompletionsConfig {
        return CompletionsConfig(
            enabled = enabled && accountId.isNotBlank() && modelId.isNotBlank(),
            modelLocalId = modelId,
            maxPromptChars = inputTokens.coerceIn(INPUT_RANGE) * CHARS_PER_TOKEN,
            maxOutputTokens = CompletionsConfig.clampMaxOutputTokens(outputTokens),
            maxRequestsPerMinute = CompletionsConfig.clampMaxRequestsPerMinute(requestsPerMinute),
            timeoutMillis = timeoutSeconds.coerceIn(TIMEOUT_RANGE) * 1000L,
            priorityTier = priority,
        )
    }

    companion object {
        internal const val CHARS_PER_TOKEN = 3
        internal val INPUT_RANGE = 1024..65536
        internal val TIMEOUT_RANGE = 1..120
    }
}

enum class CompletionPolicy {
    FOCUSED,
    BALANCED,
    CREATIVE,
}

data class InlinePreferences(
    var policy: CompletionPolicy = CompletionPolicy.FOCUSED,
    var automatic: Boolean = true,
    var multiline: Boolean = true,
    var comments: Boolean = true,
    var syncLookup: Boolean = false,
    var relatedFiles: Boolean = false,
    var disabledLanguages: String = "",
    var exclusions: String = "",
    var allOtherLanguages: Boolean = false,
    var commitMessages: Boolean = false,
)

/** Pin discovery and inference to the exact selected login, including draft credentials. */
internal fun QuotaSettingsState.completionCatalog(
    accountId: String,
    keys: Map<String, String> = emptyMap(),
): SubscriptionModelCatalog {
    val selected = synchronized(this) { account(accountId)?.snapshot() }
    val factory = selected?.providerType()?.let { ProviderCatalog.get(it).ideProxyFactory }
    require(selected != null && factory != null) {
        message("modelTest.completion.configureAccount")
    }
    val provider =
        factory(
            IdeProxyBuildContext(
                settings = this,
                logRequests = false,
                requestLogDir = System.getProperty("java.io.tmpdir"),
                account = selected,
                apiKeyOverrides = keys,
            ),
        )
    return SubscriptionModelCatalog(listOf(provider))
}

package de.moritzf.quota.idea.common

import de.moritzf.quota.idea.auth.OAuthConnectionState
import de.moritzf.quota.idea.auth.QuotaAuthService
import de.moritzf.quota.idea.settings.ProviderAccount
import de.moritzf.quota.idea.settings.QuotaSettingsState
import de.moritzf.quota.jetbrains.JetBrainsCliQuotaClient
import de.moritzf.quota.jetbrains.JetBrainsNativeQuotaClient
import de.moritzf.quota.jetbrains.JetBrainsQuota
import de.moritzf.quota.jetbrains.JetBrainsQuotaException
import de.moritzf.quota.shared.auth.OAuthCredentials

/** Quota reads and the settings source picker share the same account-scoped browser login. */
internal fun <T : Any> QuotaAuthService.withJetBrainsLogin(
    accountId: String,
    request: (OAuthCredentials) -> T,
): T? {
    val type = QuotaProviderType.JETBRAINS
    val credentials = getCredentialsForRequestBlocking(accountId, type) ?: return null
    return try {
        request(credentials)
    } catch (failure: JetBrainsQuotaException) {
        failure.rethrowIfCancellation()
        val replacement =
            when (failure.rejectedCredential) {
                // A license can reject the ID token while the access token is still valid.
                JetBrainsQuotaException.Credential.ID_TOKEN -> {
                    val fresh =
                        forceRefreshCredentialsBlocking(accountId, type, credentials.accessToken)
                            ?: return null
                    if (fresh.idToken.isNullOrBlank() || fresh.idToken == credentials.idToken)
                        throw failure
                    fresh
                }
                // Another IDE may have rotated the login during the audience exchange.
                JetBrainsQuotaException.Credential.REFRESH_TOKEN -> {
                    val fresh = awaitCurrentCredentialsBlocking(accountId, type) ?: return null
                    if (
                        fresh.refreshToken.isNullOrBlank() ||
                            fresh.refreshToken == credentials.refreshToken
                    )
                        throw failure
                    fresh
                }
                null -> throw failure
            }
        if (credentials.accountId != replacement.accountId) throw failure
        request(replacement)
    }
}

class JetBrainsQuotaProvider(
    override val accountId: String = QuotaProviderType.JETBRAINS.id,
    private val account: () -> ProviderAccount? = {
        QuotaSettingsState.getInstance().account(accountId)?.snapshot()
    },
    private val cli: (String?) -> JetBrainsQuota = { path ->
        JetBrainsCliQuotaClient({ JetBrainsCliQuotaClient.findExecutable(path) }).fetchQuota()
    },
    private val login: (String?) -> JetBrainsQuota? = { source ->
        QuotaAuthService.getInstance().withJetBrainsLogin(accountId) { credentials ->
            JetBrainsNativeQuotaClient().fetchQuota(credentials, source)
        }
    },
    private val connectionState: () -> OAuthConnectionState = {
        QuotaAuthService.getInstance().connectionState(accountId, QuotaProviderType.JETBRAINS)
    },
) : CachedQuotaProvider<JetBrainsQuota>() {
    override val type = QuotaProviderType.JETBRAINS
    override val notConfiguredMessage = "Configure JetBrains AI in settings."
    private val lock = Any()
    private var generation = 0L
    @Volatile private var rateLimited = false

    override fun refresh() {
        val started = synchronized(lock) { generation }
        fun update(action: () -> Unit) = synchronized(lock) { if (generation == started) action() }
        var cliUsed = false
        try {
            val settings = account() ?: return
            cliUsed = settings.jetBrainsUsesCli()
            val quota =
                if (cliUsed) cli(settings.extra(ProviderAccount.EXTRA_JETBRAINS_EXECUTABLE))
                else login(settings.extra(ProviderAccount.EXTRA_JETBRAINS_SOURCE))
            update {
                rateLimited = false
                if (quota == null) {
                    storeMissingAccessToken(
                        connectionState(),
                        QuotaBundle.message("settings.status.retrying"),
                    )
                } else storeQuota(quota, quota.rawJson)
            }
        } catch (exception: InterruptedException) {
            exception.rethrowIfCancellation()
        } catch (exception: JetBrainsQuotaException) {
            exception.rethrowIfCancellation()
            update {
                // A failed CLI read cannot prove that the current login matches the old report.
                if (cliUsed) super.clearData(null)
                rateLimited = exception.statusCode == 429
                storeFetchFailure(exception.statusCode, exception.message, exception.rawBody)
            }
        } catch (exception: Exception) {
            exception.rethrowIfCancellation()
            update {
                if (cliUsed) super.clearData(null)
                rateLimited = false
                storeError("Could not read JetBrains AI quota.", transient = true)
            }
        }
    }

    override fun hasResponseForLastRefresh(): Boolean =
        !rateLimited && super.hasResponseForLastRefresh()

    override fun clearData(error: String?) =
        synchronized(lock) {
            generation++
            rateLimited = false
            super.clearData(error)
        }

    // CLI reports do not identify their login reliably; never restore a different account's data.
    override fun hydrateFromCache(settings: QuotaSettingsState) {
        settings.dropAccountData(accountId)
    }

    override fun persistToCache(settings: QuotaSettingsState) {
        settings.updateTimestamp(accountId)
    }

    override fun cachedUsageFraction(settings: QuotaSettingsState): Double? = null

    override fun cachedActivityWindows(settings: QuotaSettingsState): Map<String, Double> =
        emptyMap()

    companion object {
        fun configured(accountId: String): Boolean {
            val account =
                runCatching { QuotaSettingsState.getInstance().account(accountId) }.getOrNull()
                    ?: return false
            return if (account.jetBrainsUsesCli())
                JetBrainsCliQuotaClient.findExecutable(
                    account.extra(ProviderAccount.EXTRA_JETBRAINS_EXECUTABLE),
                ) != null
            else
                QuotaAuthService.getInstance()
                    .hasCredentialsBlocking(accountId, QuotaProviderType.JETBRAINS)
        }
    }
}

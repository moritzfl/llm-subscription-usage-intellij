package de.moritzf.quota.idea.operations

import de.moritzf.quota.idea.auth.QuotaAuthService
import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.common.rethrowIfCancellation
import de.moritzf.quota.idea.minimax.MiniMaxApiKeyStore
import de.moritzf.quota.idea.settings.AccountCapability
import de.moritzf.quota.idea.settings.AccountResolver
import de.moritzf.quota.idea.settings.ProviderAccount
import de.moritzf.quota.idea.settings.QuotaSettingsState
import de.moritzf.quota.minimax.MiniMaxQuotaException
import de.moritzf.quota.minimax.MiniMaxRegion
import de.moritzf.quota.minimax.MiniMaxRegionPreference
import de.moritzf.quota.supergrok.SuperGrokQuotaException
import kotlinx.coroutines.ensureActive

/** Account selection and auth policy shared by MCP operations and proxy media adapters. */
internal class AccountOperations(
    private val resolve: (QuotaProviderType, AccountCapability) -> ProviderAccount =
        { type, capability ->
            AccountResolver.resolve(type, capability = capability).snapshot()
        },
    private val token: (String) -> String? = {
        QuotaAuthService.getInstance().getAccessTokenBlocking(it, QuotaProviderType.SUPERGROK)
    },
    private val refresh: (String, String) -> String? = { id, stale ->
        QuotaAuthService.getInstance().forceRefreshBlocking(id, QuotaProviderType.SUPERGROK, stale)
    },
    private val miniMaxKey: (String) -> String? = {
        MiniMaxApiKeyStore.forAccount(it).loadBlocking()
    },
    private val miniMaxRegion: (String) -> MiniMaxRegionPreference = {
        QuotaSettingsState.getInstance().miniMaxRegionFor(it)
    },
    private val markLimited: (String) -> Unit = { AccountResolver.markRateLimited(it) },
) {
    fun select(
        type: QuotaProviderType,
        capability: AccountCapability,
        account: String? = null,
    ): ProviderAccount =
        if (account.isNullOrBlank()) resolve(type, capability)
        else AccountResolver.resolve(type, account, capability).snapshot()

    suspend fun <T> withSuperGrok(capability: AccountCapability, block: suspend (String) -> T): T =
        withSuperGrok(select(QuotaProviderType.SUPERGROK, capability), block)

    suspend fun <T> withSuperGrok(account: ProviderAccount, block: suspend (String) -> T): T {
        require(account.providerType() == QuotaProviderType.SUPERGROK)
        val accessToken =
            token(account.id)?.takeIf { it.isNotBlank() }
                ?: error("Grok login required. Log in from SuperGrok settings.")
        try {
            return block(accessToken)
        } catch (failure: SuperGrokQuotaException) {
            failure.rethrowIfCancellation()
            if (failure.statusCode == 429) markLimited(account.id)
            if (failure.statusCode != 401 && failure.statusCode != 403) throw failure
            val refreshed =
                refresh(account.id, accessToken)?.takeIf { it.isNotBlank() } ?: throw failure
            try {
                return block(refreshed)
            } catch (retry: SuperGrokQuotaException) {
                retry.rethrowIfCancellation()
                if (retry.statusCode == 429) markLimited(account.id)
                throw retry
            }
        }
    }

    suspend fun <T> withMiniMax(
        capability: AccountCapability,
        block: suspend (String, MiniMaxRegion) -> T,
    ): T = withMiniMax(select(QuotaProviderType.MINIMAX, capability), block)

    suspend fun <T> withMiniMax(
        account: ProviderAccount,
        block: suspend (String, MiniMaxRegion) -> T,
    ): T {
        require(account.providerType() == QuotaProviderType.MINIMAX)
        val key =
            miniMaxKey(account.id)?.takeIf { it.isNotBlank() }
                ?: error("MiniMax API key missing. Add a MiniMax API key in settings.")
        return withMiniMaxRegion(miniMaxRegion(account.id)) { region ->
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            block(key, region)
        }
    }
}

/** Generation is not idempotent. Only a rejected key warrants trying the other region. */
internal inline fun <T> withMiniMaxRegion(
    preference: MiniMaxRegionPreference,
    block: (MiniMaxRegion) -> T,
): T {
    val region =
        if (preference == MiniMaxRegionPreference.CN) MiniMaxRegion.CN else MiniMaxRegion.GLOBAL
    return try {
        block(region)
    } catch (failure: MiniMaxQuotaException) {
        failure.rethrowIfCancellation()
        if (preference != MiniMaxRegionPreference.AUTO || !failure.isRejectedKey()) throw failure
        block(MiniMaxRegion.CN)
    }
}

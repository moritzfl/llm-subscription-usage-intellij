package de.moritzf.quota.idea.settings

import de.moritzf.quota.idea.common.QuotaProviderType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QuotaSettingsStateTest {
    @Test
    fun subscriptionProxyProvidersDefaultToSupportedProviders() {
        val state = QuotaSettingsState()

        assertEquals(
            QuotaSettingsState.SUBSCRIPTION_PROXY_SUPPORTED_PROVIDERS.toSet(),
            state.enabledSubscriptionProxyProviders(),
        )
    }

    @Test
    fun subscriptionProxyProvidersCanAllBeDisabled() {
        val state = QuotaSettingsState()
        QuotaSettingsState.SUBSCRIPTION_PROXY_SUPPORTED_PROVIDERS.forEach { provider ->
            state.setSubscriptionProxyProviderEnabled(provider, false)
        }

        val reloaded = QuotaSettingsState()
        reloaded.loadState(state)

        assertEquals(emptySet(), reloaded.enabledSubscriptionProxyProviders())
    }

    @Test
    fun subscriptionProxyProvidersIgnoreUnsupportedAndDuplicateIds() {
        val state =
            QuotaSettingsState().apply {
                subscriptionProxyEnabledProviders =
                    mutableListOf(
                        QuotaProviderType.GITHUB.id,
                        QuotaProviderType.CURSOR.id,
                        QuotaProviderType.GITHUB.id,
                        QuotaProviderType.OPEN_AI.id,
                    )
            }

        val reloaded = QuotaSettingsState()
        reloaded.loadState(state)

        assertTrue(reloaded.isSubscriptionProxyProviderEnabled(QuotaProviderType.GITHUB))
        assertTrue(reloaded.isSubscriptionProxyProviderEnabled(QuotaProviderType.OPEN_AI))
        assertFalse(reloaded.isSubscriptionProxyProviderEnabled(QuotaProviderType.CURSOR))
        assertEquals(
            listOf(QuotaProviderType.GITHUB.id, QuotaProviderType.OPEN_AI.id),
            reloaded.subscriptionProxyEnabledProviders,
        )
    }

    @Test
    fun remainingQuotaDefaultsOffAndSurvivesStateRoundTrip() {
        val state = QuotaSettingsState()
        assertFalse(state.showRemainingQuota)

        state.showRemainingQuota = true
        val reloaded = QuotaSettingsState().apply { loadState(state.state) }

        assertTrue(reloaded.showRemainingQuota)
    }

    @Test
    fun quotaColorModesDefaultToUsageAndSurviveStateRoundTrip() {
        val state = QuotaSettingsState()
        assertEquals(QuotaColorMode.USAGE, state.indicatorColorMode)
        assertEquals(QuotaColorMode.USAGE, state.popupColorMode)

        state.indicatorColorMode = QuotaColorMode.MONOCHROME
        state.popupColorMode = QuotaColorMode.IDE_PROGRESS
        val reloaded = QuotaSettingsState().apply { loadState(state.state) }

        assertEquals(QuotaColorMode.MONOCHROME, reloaded.indicatorColorMode)
        assertEquals(QuotaColorMode.IDE_PROGRESS, reloaded.popupColorMode)
    }

    @Test
    fun lastActiveWindowSurvivesRoundTripAndIsPrunedWithAccount() {
        val state = QuotaSettingsState()
        val account = state.addAccount(QuotaProviderType.MISTRAL)
        state.setLastActiveAccount(account.id, "monthly")

        val reloaded = QuotaSettingsState().apply { loadState(state.state) }
        assertEquals("monthly", reloaded.lastActiveWindow(account.id))

        state.removeAccount(account.id)
        state.dropAccountData(account.id)
        state.pruneOrphanAccountData()
        assertEquals(null, state.lastActiveWindow(account.id))
    }
}

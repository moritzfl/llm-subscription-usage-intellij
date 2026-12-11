package de.moritzf.quota.idea.ui.indicator

import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.common.QuotaUsageService
import de.moritzf.quota.idea.ui.popup.JetBrainsPopupSection
import de.moritzf.quota.jetbrains.JetBrainsQuota
import de.moritzf.quota.shared.ProviderQuota
import kotlin.math.roundToInt

internal object JetBrainsUi : ProviderUi {
    override val type = QuotaProviderType.JETBRAINS
    override val icon
        get() = QuotaIcons.JETBRAINS

    override fun barText(quota: ProviderQuota?, error: String?): String {
        if (error != null) return "error"
        if (quota == null) return "loading..."
        val reading = quota as? JetBrainsQuota ?: return "no data"
        val percent = reading.usageFraction()?.times(100)?.roundToInt() ?: return "no data"
        return formatPercentWithOptionalTime(
            percent,
            reading.resetsAt,
            reading.periodMillis?.let(java.time.Duration::ofMillis),
        )
    }

    override fun displayPercent(quota: ProviderQuota?, error: String?): Int =
        if (error != null) -1
        else (quota as? JetBrainsQuota)?.usageFraction()?.times(100)?.roundToInt() ?: -1

    override fun periodElapsedFraction(quota: ProviderQuota?, error: String?): Double? {
        if (error != null) return null
        val reading = quota as? JetBrainsQuota ?: return null
        return computePeriodElapsedFraction(
            reading.periodMillis ?: return null,
            reading.resetsAt ?: return null,
        )
    }

    override fun authState(accountId: String): ProviderAuthState {
        val service = QuotaUsageService.getInstance()
        return if (
            service.getLastQuota(accountId) != null || service.getLastError(accountId) != null
        )
            ProviderAuthState.AUTHENTICATED
        else ProviderAuthState.UNKNOWN
    }

    override fun createPopupSection() = JetBrainsPopupSection()
}

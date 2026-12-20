package de.moritzf.quota.idea.ui.indicator

import de.moritzf.quota.idea.settings.QuotaColorMode
import de.moritzf.quota.idea.settings.QuotaSettingsState

/** Display-only policy. Provider readings and quota-selection logic always keep used semantics. */
internal fun remainingQuotaEnabled(): Boolean =
    runCatching { QuotaSettingsState.getInstance() }.getOrNull()?.showRemainingQuota == true

internal fun indicatorColorMode(): QuotaColorMode =
    runCatching { QuotaSettingsState.getInstance() }.getOrNull()?.indicatorColorMode
        ?: QuotaColorMode.USAGE

internal fun popupColorMode(): QuotaColorMode =
    runCatching { QuotaSettingsState.getInstance() }.getOrNull()?.popupColorMode
        ?: QuotaColorMode.USAGE

internal fun displayQuotaPercent(
    usedPercent: Int,
    showRemaining: Boolean = remainingQuotaEnabled(),
): Int {
    if (usedPercent < 0) return -1
    val used = clampPercent(usedPercent)
    return if (showRemaining) 100 - used else used
}

internal fun displayQuotaPercentOrNull(
    usedPercent: Int?,
    showRemaining: Boolean = remainingQuotaEnabled(),
): Int? = usedPercent?.takeIf { it >= 0 }?.let { displayQuotaPercent(it, showRemaining) }

internal fun formatQuotaPercent(
    usedPercent: Int,
    showRemaining: Boolean = remainingQuotaEnabled(),
): String = "${displayQuotaPercent(usedPercent, showRemaining)}%"

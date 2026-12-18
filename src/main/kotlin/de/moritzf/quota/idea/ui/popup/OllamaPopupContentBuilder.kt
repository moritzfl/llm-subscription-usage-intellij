package de.moritzf.quota.idea.ui.popup

import com.intellij.util.ui.JBUI
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.ui.QuotaUiUtil
import de.moritzf.quota.idea.ui.indicator.QuotaIcons
import de.moritzf.quota.idea.ui.indicator.QuotaPeriodDurations
import de.moritzf.quota.idea.ui.indicator.clampPercent
import de.moritzf.quota.ollama.OllamaQuota
import de.moritzf.quota.ollama.OllamaUsageWindow
import kotlin.math.roundToInt

internal class OllamaPopupSection :
    ProviderPopupSection<OllamaQuota>(OllamaQuota::class.java, "Ollama Cloud", QuotaIcons.OLLAMA) {
    private val sessionBlock = WindowBlockPanel(3)
    private val weeklyBlock = WindowBlockPanel(5)
    private val monthlyBlock = WindowBlockPanel(5)
    private val purchasedLabel = createMutedLabel("").apply { border = JBUI.Borders.emptyTop(2) }

    init {
        add(sessionBlock)
        add(weeklyBlock)
        add(monthlyBlock)
        add(purchasedLabel)
    }

    override fun showQuota(quota: OllamaQuota) {
        // Bought credits take over once the monthly included credits run out.
        val limitReached =
            (quota.sessionUsage?.usagePercent ?: 0.0) >= 100.0 ||
                (quota.weeklyUsage?.usagePercent ?: 0.0) >= 100.0 ||
                ((quota.monthlyUsage?.usagePercent ?: 0.0) >= 100.0 && !quota.hasPurchasedCredits())
        if (limitReached) showLimitReached()

        quota.sessionUsage?.let {
            sessionBlock.updateOllama(it, "Session", QuotaPeriodDurations.ROLLING_5H)
        } ?: sessionBlock.clear()
        quota.weeklyUsage?.let {
            weeklyBlock.updateOllama(it, "Weekly", QuotaPeriodDurations.WEEKLY)
        } ?: weeklyBlock.clear()
        quota.monthlyUsage?.let {
            monthlyBlock.updateOllama(it, "Monthly", QuotaPeriodDurations.MONTHLY)
        } ?: monthlyBlock.clear()
        val purchased = quota.purchasedBalanceUsd
        purchasedLabel.isVisible = purchased != null
        if (purchased != null) {
            purchasedLabel.text =
                message("quota.credit.balance", QuotaUiUtil.formatMoney(purchased))
        }
    }

    private fun WindowBlockPanel.updateOllama(
        window: OllamaUsageWindow,
        label: String,
        period: java.time.Duration,
    ) {
        val percent = clampPercent(window.usagePercent.roundToInt())
        val resetText = QuotaUiUtil.formatReset(window.resetsAt)
        var info = quotaPercentText(percent)
        val moneyTooltip =
            if (window.usedAmountUsd != null && window.allowanceUsd != null) {
                String.format(
                    java.util.Locale.ROOT,
                    "$%.2f used of $%.2f",
                    window.usedAmountUsd,
                    window.allowanceUsd,
                )
            } else null
        if (resetText != null) {
            info += " - $resetText"
        } else {
            // API omits resets_at; show known window length instead of leaving time
            // blank/"unknown".
            QuotaUiUtil.formatCompactDuration(period)?.let { info += " ($it)" }
        }
        update("$label limit", info, percent, detailTooltip = moneyTooltip)
    }
}

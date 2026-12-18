package de.moritzf.quota.idea.ui.popup

import com.intellij.util.ui.JBUI
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.ui.QuotaUiUtil
import de.moritzf.quota.idea.ui.indicator.QuotaIcons
import de.moritzf.quota.idea.ui.indicator.clampPercent
import de.moritzf.quota.kimi.KimiExtraUsage
import de.moritzf.quota.kimi.KimiQuota
import de.moritzf.quota.kimi.KimiUsageWindow
import kotlin.math.roundToInt

internal class KimiPopupSection :
    ProviderPopupSection<KimiQuota>(KimiQuota::class.java, "Kimi Code", QuotaIcons.KIMI) {
    private val sessionBlock = WindowBlockPanel(3)
    private val weeklyBlock = WindowBlockPanel(5)
    private val monthlyBlock = WindowBlockPanel(5)
    private val overallBlock = WindowBlockPanel(5)
    private val extraBlock = WindowBlockPanel(5)
    private val balanceLabel = createMutedLabel("").apply { border = JBUI.Borders.emptyTop(2) }

    init {
        add(sessionBlock)
        add(weeklyBlock)
        add(monthlyBlock)
        add(overallBlock)
        add(extraBlock)
        add(balanceLabel)
    }

    override fun showQuota(quota: KimiQuota) {
        if (quota.windows().any { it.reported && it.usagePercent >= 100.0 }) {
            showLimitReached("Kimi")
        }
        setTitle(quota.plan)
        quota.sessionUsage?.let { sessionBlock.updateKimi(it, "Session") } ?: sessionBlock.clear()
        quota.weeklyUsage?.let { weeklyBlock.updateKimi(it, "Weekly") } ?: weeklyBlock.clear()
        quota.monthlyUsage?.let { monthly ->
            monthlyBlock.updateKimi(
                monthly,
                "Monthly",
                quota.monthlyCodeUsage
                    ?.takeIf { it.reported }
                    ?.let {
                        message(
                            "quota.kimi.monthly.code",
                            clampPercent(it.usagePercent.roundToInt()),
                        )
                    },
            )
        } ?: monthlyBlock.clear()
        quota.totalUsage?.let { overallBlock.updateKimi(it, "Overall") } ?: overallBlock.clear()
        updateExtraUsage(quota.extraUsage)
    }

    private fun updateExtraUsage(extra: KimiExtraUsage?) {
        balanceLabel.isVisible = extra != null
        if (extra == null) {
            extraBlock.clear()
            return
        }
        val title = message("quota.extra.title")
        val used = money(extra.usedCents, extra.currency)
        val percent = extra.usagePercent
        val limit = extra.limitCents
        if (percent != null && limit != null) {
            extraBlock.update(
                title,
                message("quota.extra.used", used, money(limit, extra.currency)),
                clampPercent(percent.roundToInt()),
            )
        } else {
            extraBlock.showUnavailable(title, message("quota.extra.uncapped", used))
        }
        balanceLabel.text =
            message("quota.credit.balance", money(extra.balanceCents, extra.currency))
    }

    private fun money(cents: Long, currency: String): String =
        QuotaUiUtil.formatMoney(cents / 100.0, currency)

    private fun WindowBlockPanel.updateKimi(
        window: KimiUsageWindow,
        label: String,
        breakdown: String? = null,
    ) {
        val percent = if (window.reported) clampPercent(window.usagePercent.roundToInt()) else null
        val resetText = QuotaUiUtil.formatReset(window.resetsAt)
        var info = quotaPercentText(percent)
        if (breakdown != null) info += " ($breakdown)"
        if (resetText != null) info += " - $resetText"
        update(describeDurationLimitLabel(window.periodDuration, label), info, percent)
    }
}

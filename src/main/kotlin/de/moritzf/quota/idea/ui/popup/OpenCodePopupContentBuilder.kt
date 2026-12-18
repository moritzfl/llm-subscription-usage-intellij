package de.moritzf.quota.idea.ui.popup

import com.intellij.util.ui.JBUI
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.ui.QuotaUiUtil
import de.moritzf.quota.idea.ui.indicator.QuotaIcons
import de.moritzf.quota.idea.ui.indicator.clampPercent
import de.moritzf.quota.opencode.OpenCodeQuota
import de.moritzf.quota.opencode.OpenCodeUsageWindow
import kotlin.math.roundToInt

private const val OPENCODE_ZEN_LABEL = "OpenCode Zen"

internal class OpenCodePopupSection :
    ProviderPopupSection<OpenCodeQuota>(
        OpenCodeQuota::class.java,
        "OpenCode",
        QuotaIcons.OPENCODE,
    ) {
    private val endsLabel = createMutedLabel("").apply { border = JBUI.Borders.emptyTop(2) }
    private val balanceLabel = createMutedLabel("").apply { border = JBUI.Borders.emptyTop(2) }
    private val rollingBlock = WindowBlockPanel(3)
    private val weeklyBlock = WindowBlockPanel(5)
    private val monthlyBlock = WindowBlockPanel(5)

    init {
        add(endsLabel)
        add(rollingBlock)
        add(weeklyBlock)
        add(monthlyBlock)
        add(balanceLabel)
    }

    override fun showQuota(quota: OpenCodeQuota) {
        val limitReached = isAnyLimitReached(quota)
        val plan = quota.plan ?: "Go"
        val state =
            when {
                quota.paused && quota.renewalPending ->
                    message("quota.opencode.paused.renewing", plan)
                quota.paused -> message("quota.opencode.paused", plan)
                quota.paymentFailed -> message("quota.opencode.paymentFailed", plan)
                limitReached && quota.billsBalanceAtLimit() ->
                    message("quota.opencode.limit.balance")
                limitReached -> message("quota.popup.limitReached", "OpenCode")
                else -> null
            }
        val warnings = listOfNotNull(state) + quota.warnings
        showWarning(warnings.joinToString("; "))
        setTitle(
            base =
                if (quota.hasUsageState() || quota.paused) "OpenCode $plan" else OPENCODE_ZEN_LABEL,
        )
        val endsAt = quota.endsAt.takeIf { quota.hasUsageState() }
        endsLabel.isVisible = endsAt != null
        if (endsAt != null) {
            endsLabel.text =
                message(
                    "quota.opencode.canceled",
                    java.time.format.DateTimeFormatter.ofLocalizedDate(
                            java.time.format.FormatStyle.MEDIUM,
                        )
                        .format(
                            java.time.LocalDate.ofInstant(
                                java.time.Instant.ofEpochMilli(
                                    endsAt.toEpochMilliseconds(),
                                ),
                                java.time.ZoneId.systemDefault(),
                            ),
                        ),
                )
        }
        val balanceText = quota.availableBalance?.let(QuotaUiUtil::formatOpenCodeBalance)
        balanceLabel.isVisible = balanceText != null
        if (balanceText != null) {
            balanceLabel.text = message("quota.credit.balance", balanceText)
        }
        quota.rollingUsage?.let { rollingBlock.updateOpenCode(it, "5h rolling") }
            ?: rollingBlock.clear()
        quota.weeklyUsage?.let { weeklyBlock.updateOpenCode(it, "Weekly") } ?: weeklyBlock.clear()
        quota.monthlyUsage?.let { monthlyBlock.updateOpenCode(it, "Monthly") }
            ?: monthlyBlock.clear()
    }

    private fun WindowBlockPanel.updateOpenCode(window: OpenCodeUsageWindow, label: String) {
        val percent = clampPercent(window.usagePercent.roundToInt())
        val resetText = QuotaUiUtil.formatResetInSeconds(window.resetInSec)
        var info = quotaPercentText(percent)
        if (resetText != null) info += " - $resetText"
        update("$label limit", info, percent)
    }

    private fun isAnyLimitReached(quota: OpenCodeQuota): Boolean {
        return (quota.rollingUsage?.isExhausted() ?: false) ||
            (quota.weeklyUsage?.isExhausted() ?: false) ||
            (quota.monthlyUsage?.isExhausted() ?: false)
    }

    private fun OpenCodeUsageWindow.isExhausted(): Boolean = isRateLimited || usagePercent >= 100
}

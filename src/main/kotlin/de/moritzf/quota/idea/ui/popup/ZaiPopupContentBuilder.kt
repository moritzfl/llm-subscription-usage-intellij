package de.moritzf.quota.idea.ui.popup

import de.moritzf.quota.idea.ui.QuotaUiUtil
import de.moritzf.quota.idea.ui.indicator.QuotaIcons
import de.moritzf.quota.idea.ui.indicator.clampPercent
import de.moritzf.quota.zai.ZaiCountUsageWindow
import de.moritzf.quota.zai.ZaiQuota
import de.moritzf.quota.zai.ZaiUsageWindow
import kotlin.math.roundToInt

internal class ZaiPopupSection :
    ProviderPopupSection<ZaiQuota>(ZaiQuota::class.java, "Z.ai", QuotaIcons.ZAI) {
    private val sessionBlock = WindowBlockPanel(3)
    private val weeklyBlock = WindowBlockPanel(5)
    private val webSearchBlock = WindowBlockPanel(5)

    init {
        add(sessionBlock)
        add(weeklyBlock)
        add(webSearchBlock)
    }

    override fun showQuota(quota: ZaiQuota) {
        val limitReached =
            (quota.sessionUsage?.usagePercent ?: 0.0) >= 100.0 ||
                (quota.weeklyUsage?.usagePercent ?: 0.0) >= 100.0 ||
                (quota.webSearchUsage?.usagePercent ?: 0.0) >= 100.0
        if (limitReached) showLimitReached()
        setTitle(quota.plan)
        quota.sessionUsage?.let { sessionBlock.updateZai(it, "Session") } ?: sessionBlock.clear()
        quota.weeklyUsage?.let { weeklyBlock.updateZai(it, "Weekly") } ?: weeklyBlock.clear()
        quota.webSearchUsage?.let { webSearchBlock.updateZaiCount(it, "Web searches") }
            ?: webSearchBlock.clear()
    }

    private fun WindowBlockPanel.updateZai(window: ZaiUsageWindow, label: String) {
        val percent = if (window.reported) clampPercent(window.usagePercent.roundToInt()) else null
        val resetText = QuotaUiUtil.formatReset(window.resetsAt)
        var info = quotaPercentText(percent)
        if (resetText != null) info += " - $resetText"
        update(describeDurationLimitLabel(window.periodDuration, label), info, percent)
    }

    private fun WindowBlockPanel.updateZaiCount(window: ZaiCountUsageWindow, label: String) {
        val percent = if (window.reported) clampPercent(window.usagePercent.roundToInt()) else null
        val resetText = QuotaUiUtil.formatReset(window.resetsAt)
        var info = quotaPercentText(percent)
        if (resetText != null) info += " - $resetText"
        val details =
            listOf("${window.used} / ${window.limit} calls") +
                window.tools.map { (tool, calls) -> "$tool: $calls" }
        update(
            label,
            info,
            percent,
            details.joinToString("<br>", "<html>", "</html>", transform = QuotaUiUtil::escapeHtml),
        )
    }
}

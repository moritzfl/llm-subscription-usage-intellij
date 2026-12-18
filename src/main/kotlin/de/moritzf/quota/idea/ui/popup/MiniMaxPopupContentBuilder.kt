package de.moritzf.quota.idea.ui.popup

import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.ui.QuotaUiUtil
import de.moritzf.quota.idea.ui.indicator.QuotaIcons
import de.moritzf.quota.idea.ui.indicator.QuotaPeriodDurations
import de.moritzf.quota.idea.ui.indicator.clampPercent
import de.moritzf.quota.idea.ui.indicator.formatMiniMaxCredits
import de.moritzf.quota.minimax.MiniMaxQuota
import de.moritzf.quota.minimax.MiniMaxUsageWindow
import kotlin.math.roundToInt

internal class MiniMaxPopupSection :
    ProviderPopupSection<MiniMaxQuota>(MiniMaxQuota::class.java, "MiniMax", QuotaIcons.MINIMAX) {
    private val sessionBlock = WindowBlockPanel(3)
    private val weeklyBlock = WindowBlockPanel(5)
    private val videoBlock = WindowBlockPanel(5)
    private val videoWeeklyBlock = WindowBlockPanel(5)
    private val creditsBlock = WindowBlockPanel(5)

    init {
        add(sessionBlock)
        add(weeklyBlock)
        add(videoBlock)
        add(videoWeeklyBlock)
        add(creditsBlock)
    }

    override fun showQuota(quota: MiniMaxQuota) {
        showWarning(quota.warnings.joinToString("; "))
        if (!quota.planActive) {
            hideDetails()
            setTitle(message("quota.minimax.credits"))
            sessionBlock.showUnavailable(
                message("quota.minimax.noPlan.title"),
                message("quota.minimax.noPlan.info"),
                message("quota.minimax.noPlan.detail").takeIf { quota.credits == null },
            )
            showCredits(quota)
            return
        }
        val limitReached =
            (quota.sessionUsage?.usagePercent ?: 0.0) >= 100.0 ||
                (quota.weeklyUsage?.usagePercent ?: 0.0) >= 100.0
        if (limitReached) showLimitReached()
        setTitle(quota.plan.ifBlank { "MiniMax Token Plan (${quota.region})" })
        quota.sessionUsage?.let {
            sessionBlock.updateMiniMax(it, "Session", QuotaPeriodDurations.ROLLING_5H)
        } ?: sessionBlock.clear()
        val boost =
            quota.weeklyBoost?.let {
                message("quota.minimax.weekly.boost", (it * 100).roundToInt())
            }
        when {
            quota.weeklyUsage != null ->
                weeklyBlock.updateMiniMax(
                    quota.weeklyUsage,
                    "Weekly",
                    QuotaPeriodDurations.WEEKLY,
                    boost,
                )
            quota.weeklyUnlimited ->
                weeklyBlock.showUnavailable(
                    message("quota.minimax.weekly.title"),
                    message("quota.minimax.unlimited"),
                )
            else -> weeklyBlock.clear()
        }
        quota.videoUsage?.let {
            videoBlock.updateMiniMax(
                it,
                "Video",
                QuotaPeriodDurations.ROLLING_5H,
                prefix = message("quota.minimax.video"),
            )
        } ?: videoBlock.clear()
        quota.videoWeeklyUsage?.let {
            videoWeeklyBlock.updateMiniMax(
                it,
                "Video",
                QuotaPeriodDurations.WEEKLY,
                prefix = message("quota.minimax.video"),
            )
        } ?: videoWeeklyBlock.clear()
        showCredits(quota)
    }

    private fun showCredits(quota: MiniMaxQuota) {
        val credits = quota.credits ?: return creditsBlock.clear()
        val parts =
            listOfNotNull(
                credits.purchased?.let {
                    message("quota.minimax.credits.purchased", formatMiniMaxCredits(it))
                },
                credits.free?.let {
                    message("quota.minimax.credits.free", formatMiniMaxCredits(it))
                },
            )
        creditsBlock.showUnavailable(
            message("quota.minimax.credits"),
            message("quota.minimax.credits.left", formatMiniMaxCredits(credits.remaining)),
            parts.takeIf { it.isNotEmpty() }?.joinToString(" \u2022 "),
        )
    }

    private fun WindowBlockPanel.updateMiniMax(
        window: MiniMaxUsageWindow,
        label: String,
        period: java.time.Duration,
        note: String? = null,
        prefix: String? = null,
    ) {
        val percent = if (window.reported) clampPercent(window.usagePercent.roundToInt()) else null
        val resetText = QuotaUiUtil.formatReset(window.resetsAt)
        var info = quotaPercentText(percent)
        if (note != null) info += " ($note)"
        if (resetText != null) {
            info += " - $resetText"
        } else {
            QuotaUiUtil.formatCompactDuration(window.periodDuration ?: period)?.let {
                info += " ($it)"
            }
        }
        val title = describeDurationLimitLabel(window.periodDuration ?: period, label)
        update(listOfNotNull(prefix, title).joinToString(" "), info, percent)
    }
}

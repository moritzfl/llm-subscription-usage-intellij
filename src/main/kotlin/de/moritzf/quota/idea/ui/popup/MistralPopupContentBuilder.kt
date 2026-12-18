package de.moritzf.quota.idea.ui.popup

import com.intellij.util.ui.JBUI
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.ui.QuotaUiUtil
import de.moritzf.quota.idea.ui.indicator.QuotaIcons
import de.moritzf.quota.idea.ui.indicator.clampPercent
import de.moritzf.quota.mistral.MistralApiUsage
import de.moritzf.quota.mistral.MistralQuota
import de.moritzf.quota.mistral.MistralUsageWindow
import kotlin.math.roundToInt

internal class MistralPopupSection :
    ProviderPopupSection<MistralQuota>(MistralQuota::class.java, "Mistral", QuotaIcons.MISTRAL) {
    private val monthlyBlock = WindowBlockPanel(3)
    private val includedApiBlock = WindowBlockPanel(3)
    private val apiUsageBlock = WindowBlockPanel(3)
    private val balanceLabel = createMutedLabel("").apply { border = JBUI.Borders.emptyTop(2) }

    init {
        add(includedApiBlock)
        add(monthlyBlock)
        add(apiUsageBlock)
        add(balanceLabel)
    }

    override fun showQuota(quota: MistralQuota) {
        val credits = quota.credits
        val apiLimitReached = (quota.includedApiUsage?.usagePercent ?: 0.0) >= 100.0
        val vibeLimitReached = (quota.monthlyUsage?.usagePercent ?: 0.0) >= 100.0
        // Credits only extend the included allowance while pay-as-you-go is enabled.
        val apiCoveredByCredits =
            apiLimitReached &&
                quota.includedApiUsage?.payAsYouGoEnabled == true &&
                (credits?.availableAmount ?: 0.0) > 0.0
        showWarning(
            when {
                apiLimitReached && !apiCoveredByCredits && vibeLimitReached ->
                    "Monthly API and Vibe limits reached"
                apiLimitReached && !apiCoveredByCredits -> "Monthly API limit reached"
                vibeLimitReached -> "Monthly Vibe limit reached"
                else -> null
            },
        )
        val apiUsageTooltip = apiUsageTooltip(quota.apiUsage)
        quota.includedApiUsage?.let {
            includedApiBlock.updateMistral(
                it,
                "Monthly API limit",
                joinDetails(includedAllowance(it), apiUsageTooltip),
            )
        } ?: includedApiBlock.clear()
        quota.monthlyUsage?.let {
            monthlyBlock.updateMistral(
                it,
                "Monthly Mistral Vibe limit",
                includedAllowance(it),
            )
        } ?: monthlyBlock.clear()
        if (quota.includedApiUsage == null) {
            quota.apiUsage?.let {
                apiUsageBlock.showUnavailable(
                    "API usage (month)",
                    apiUsageSummary(it),
                    apiUsageTooltip,
                )
            } ?: apiUsageBlock.clear()
        } else {
            apiUsageBlock.clear()
        }
        balanceLabel.isVisible = credits != null
        balanceLabel.text =
            credits
                ?.let {
                    message(
                        "quota.credit.balance",
                        QuotaUiUtil.formatMoney(it.availableAmount, it.currency),
                    )
                }
                .orEmpty()
    }

    private fun WindowBlockPanel.updateMistral(
        window: MistralUsageWindow,
        label: String,
        detailTooltip: String? = null,
    ) {
        val percent = window.usagePercent.roundToInt()
        val resetText = QuotaUiUtil.formatReset(window.resetsAt)
        var info = quotaPercentText(percent)
        if (resetText != null) info += " - $resetText"
        update(label, info, clampPercent(percent), detailTooltip)
    }

    /** The euro allowance is additional information, so it belongs in the hover text. */
    private fun includedAllowance(window: MistralUsageWindow): String? {
        val used = window.usedAmount ?: return null
        val limit = window.limitAmount ?: return null
        val currency = window.currency ?: return null
        return message(
            "quota.mistral.included",
            QuotaUiUtil.formatMoney(used, currency),
            QuotaUiUtil.formatMoney(limit, currency),
        )
    }

    private fun joinDetails(vararg details: String?): String? =
        details
            .filterNotNull()
            .filter { it.isNotBlank() }
            .joinToString(" • ")
            .takeIf {
                it.isNotEmpty()
            }

    /** A single fallback figure when the allowance itself is unavailable. */
    private fun apiUsageSummary(usage: MistralApiUsage): String {
        usage.spendEur?.let {
            return QuotaUiUtil.formatMoney(it, "EUR")
        }
        if (usage.tokens > 0) return "${QuotaUiUtil.formatCompactCount(usage.tokens)} tokens"
        return if (usage.hasAnyUsage()) "Usage recorded" else "No API usage this month"
    }

    /** Activity totals complement the separate included-allowance bars, on hover only. */
    private fun apiUsageTooltip(usage: MistralApiUsage?): String? {
        if (usage == null || !usage.hasAnyUsage()) return null
        val parts = mutableListOf<String>()
        usage.spendEur?.let { parts += "Spend ${QuotaUiUtil.formatMoney(it, "EUR")}" }
        if (usage.tokens > 0) {
            parts += "${QuotaUiUtil.formatCompactCount(usage.tokens)} tokens"
        }
        if (usage.ocrPages > 0) {
            parts += "${QuotaUiUtil.formatCompactCount(usage.ocrPages)} OCR pages"
        }
        if (usage.connectorCalls > 0) {
            parts += "${QuotaUiUtil.formatCompactCount(usage.connectorCalls)} connector calls"
        }
        if (usage.audioSeconds > 0) {
            parts += "${QuotaUiUtil.formatCompactCount(usage.audioSeconds)} audio sec"
        }
        if (usage.ttsCharacters > 0) {
            parts += "${QuotaUiUtil.formatCompactCount(usage.ttsCharacters)} TTS characters"
        }
        return parts.joinToString(" • ").takeIf { it.isNotEmpty() }
    }
}

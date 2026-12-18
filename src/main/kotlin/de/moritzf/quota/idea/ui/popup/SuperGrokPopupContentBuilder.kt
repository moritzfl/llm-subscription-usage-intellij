package de.moritzf.quota.idea.ui.popup

import com.intellij.util.ui.JBUI
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.common.QuotaUsageService
import de.moritzf.quota.idea.ui.QuotaUiUtil
import de.moritzf.quota.idea.ui.indicator.QuotaIcons
import de.moritzf.quota.idea.ui.indicator.clampPercent
import de.moritzf.quota.supergrok.SuperGrokQuota
import de.moritzf.quota.supergrok.SuperGrokUsageWindow
import kotlin.math.roundToInt

internal class SuperGrokPopupSection :
    ProviderPopupSection<SuperGrokQuota>(
        SuperGrokQuota::class.java,
        "SuperGrok",
        QuotaIcons.SUPERGROK,
    ) {
    private val creditsBlock = WindowBlockPanel(3)
    private val extraBlock = WindowBlockPanel(5)
    private val balanceLabel = createMutedLabel("").apply { border = JBUI.Borders.emptyTop(2) }
    private val resetTokensPanel = ResetActionPanel(this)

    init {
        add(creditsBlock)
        add(resetTokensPanel)
        add(extraBlock)
        add(balanceLabel)
    }

    override fun showQuota(quota: SuperGrokQuota) {
        val usage = quota.creditUsage
        if (usage?.isExhausted() == true) showLimitReached()
        setTitle(quota.plan)
        creditsBlock.clear()
        extraBlock.clear()
        if (usage != null) {
            creditsBlock.updateSuperGrok(usage, productTooltip(quota))
        }
        quota.onDemandCap
            ?.takeIf { it > 0 }
            ?.let { cap ->
                val used = quota.onDemandUsed
                val percent = used?.let { clampPercent((it * 100.0 / cap).roundToInt()) }
                extraBlock.update(
                    message("quota.extra.title"),
                    if (used != null) {
                        message("quota.extra.used", usd(used), usd(cap))
                    } else {
                        message("quota.extra.limit", usd(cap))
                    },
                    percent,
                )
            }
        val balance =
            listOfNotNull(
                quota.prepaidBalance?.let { message("quota.credit.balance", usd(it)) },
                quota.autoTopUp?.let { rule ->
                    rule.thresholdCents?.let {
                        message(
                            "quota.supergrok.autoTopUp.below",
                            usd(rule.amountCents),
                            usd(it),
                        )
                    } ?: message("quota.supergrok.autoTopUp", usd(rule.amountCents))
                },
            )
        balanceLabel.isVisible = balance.isNotEmpty()
        balanceLabel.text = balance.joinToString(" • ")
        val tokenId = quota.resetTokens.firstOrNull()?.tokenId
        resetTokensPanel.showTokens(
            quota.resetTokens.size,
            message("quota.reset.supergrok"),
            quota.resetTokens.map { it.expiresAt },
        ) { id ->
            QuotaUsageService.getInstance().consumeSuperGrokReset(tokenId, id)
        }
    }

    private fun WindowBlockPanel.updateSuperGrok(window: SuperGrokUsageWindow, tooltip: String?) {
        val percent = if (window.reported) clampPercent(window.usagePercent.roundToInt()) else null
        val resetText = QuotaUiUtil.formatReset(window.resetsAt)
        var info = quotaPercentText(percent)
        if (resetText != null) info += " - $resetText"
        update(window.label.ifBlank { "Credits" }, info, percent, tooltip)
    }

    /** Product shares stay used-based in both modes; they are a breakdown, not remaining quota. */
    private fun productTooltip(quota: SuperGrokQuota): String? =
        quota.productUsage
            .takeIf { it.isNotEmpty() }
            ?.joinToString("<br>", "<html>", "</html>") { product ->
                val name = product.product.replace(Regex("(?<=[a-z])(?=[A-Z])"), " ")
                QuotaUiUtil.escapeHtml(
                    message(
                        "quota.supergrok.product.share",
                        name,
                        clampPercent(product.usagePercent.roundToInt()),
                    ),
                )
            }

    private fun usd(cents: Long): String = QuotaUiUtil.formatMoney(cents / 100.0)
}

package de.moritzf.quota.idea.ui.popup

import de.moritzf.quota.github.GitHubQuota
import de.moritzf.quota.github.GitHubSubscriptionState
import de.moritzf.quota.github.GitHubUsageWindow
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.ui.QuotaUiUtil
import de.moritzf.quota.idea.ui.indicator.QuotaIcons
import de.moritzf.quota.idea.ui.indicator.clampPercent
import kotlin.math.roundToInt

internal class GitHubPopupSection :
    ProviderPopupSection<GitHubQuota>(
        GitHubQuota::class.java,
        "GitHub Copilot",
        QuotaIcons.GITHUB,
    ) {

    // Copilot reports up to three windows: premium requests, chat, completions.
    private val premiumBlock = WindowBlockPanel(3)
    private val chatBlock = WindowBlockPanel(5)
    private val completionsBlock = WindowBlockPanel(5)
    private val budgetBlock = WindowBlockPanel(5)

    init {
        add(premiumBlock)
        add(chatBlock)
        add(completionsBlock)
        add(budgetBlock)
    }

    override fun showQuota(quota: GitHubQuota) {
        setTitle(quota.plan)
        inactiveMessage(quota.subscriptionState)?.let {
            hideDetails()
            showWarning(it)
            return
        }

        val premium = quota.premiumInteractions
        val onBudget =
            premium != null &&
                premium.usagePercent >= 100.0 &&
                premium.overageAvailable() &&
                !quota.isManagedPlan()
        val limitReached =
            quota.limitedWindows().any {
                it.usagePercent >= 100.0 && !(it === premium && onBudget)
            }
        when {
            limitReached -> showLimitReached()
            onBudget -> showWarning(message("quota.extra.inUse"))
        }

        bindWindow(premiumBlock, quota.premiumInteractions)
        bindWindow(chatBlock, quota.chat)
        bindWindow(completionsBlock, quota.completions)
        val budget = premium?.overageLimit?.takeIf { premium.overagePermitted && it > 0.0 }
        if (budget != null) {
            val used = premium.overageUsed
            val percent = used?.let { clampPercent((it / budget * 100.0).roundToInt()) }
            budgetBlock.update(
                message("quota.extra.title"),
                if (used != null) {
                    message("quota.extra.used", formatAmount(used), formatAmount(budget))
                } else {
                    message("quota.extra.limit", formatAmount(budget))
                },
                percent,
            )
        } else {
            budgetBlock.clear()
        }
    }

    private fun inactiveMessage(state: GitHubSubscriptionState): String? {
        return when (state) {
            GitHubSubscriptionState.ACTIVE -> null
            GitHubSubscriptionState.SUBSCRIPTION_ENDED -> "GitHub Copilot subscription ended"
            GitHubSubscriptionState.NO_ACTIVE_SUBSCRIPTION ->
                "No active GitHub Copilot subscription"
        }
    }

    private fun bindWindow(block: WindowBlockPanel, window: GitHubUsageWindow?) {
        if (window == null || window.unlimited) {
            block.clear()
            return
        }
        block.updateGitHub(window)
    }

    private fun formatAmount(value: Double): String =
        if (value == Math.rint(value)) value.toLong().toString()
        else String.format(java.util.Locale.ROOT, "%.1f", value)

    private fun WindowBlockPanel.updateGitHub(window: GitHubUsageWindow) {
        val percent = if (window.reported) clampPercent(window.usagePercent.roundToInt()) else null
        val resetText = QuotaUiUtil.formatReset(window.resetsAt)
        var info = quotaPercentText(percent)
        if (resetText != null) info += " - $resetText"
        update(window.label, info, percent)
    }
}

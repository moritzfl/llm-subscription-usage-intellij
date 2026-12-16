package de.moritzf.quota.idea.ui.popup

import de.moritzf.quota.idea.ui.QuotaUiUtil
import de.moritzf.quota.idea.ui.indicator.QuotaIcons
import de.moritzf.quota.litellm.LiteLlmQuota
import kotlin.math.roundToInt

internal class LiteLlmPopupSection :
    ProviderPopupSection<LiteLlmQuota>(LiteLlmQuota::class.java, "LiteLLM", QuotaIcons.LITELLM) {
    private val budget = WindowBlockPanel(3)

    init {
        add(budget)
    }

    override fun showQuota(quota: LiteLlmQuota) {
        val reset = QuotaUiUtil.formatReset(quota.resetsAt)
        val info = quota.budgetText() + (reset?.let { " · $it" } ?: "")
        val fraction = quota.usageFraction()
        if (fraction == null) budget.showUnavailable("Key budget", info)
        else
            budget.update(
                "Key budget",
                info,
                (fraction * 100).roundToInt(),
                detailTooltip = "Virtual key budget only. Team/user limits may also apply.",
            )
    }
}

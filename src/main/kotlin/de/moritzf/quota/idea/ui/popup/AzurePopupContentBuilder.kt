package de.moritzf.quota.idea.ui.popup

import de.moritzf.quota.azure.AzureQuota
import de.moritzf.quota.azure.AzureUsageWindow
import de.moritzf.quota.idea.ui.QuotaUiUtil
import de.moritzf.quota.idea.ui.indicator.QuotaIcons
import kotlin.math.roundToInt

internal class AzurePopupSection :
    ProviderPopupSection<AzureQuota>(AzureQuota::class.java, "Azure", QuotaIcons.AZURE) {
    private val blocks = mutableListOf<WindowBlockPanel>()

    override fun showQuota(quota: AzureQuota) {
        showWarning(quota.warnings.joinToString(" "))
        blocks.forEach { it.clear() }
        var index = 0
        quota.account?.let { identity ->
            val subscription =
                identity.subscriptionName ?: identity.subscriptionId ?: "Subscription unavailable"
            block(index++)
                .showUnavailable(subscription, "User: ${identity.userName ?: "unavailable"}")
        }
        val deployments = quota.currentWindows().filter { it.kind == AzureUsageWindow.DEPLOYMENT }
        for ((resource, windows) in deployments.groupBy { it.resourceName to it.location }) {
            val (name, region) = resource
            block(index++)
                .showUnavailable(
                    "Resource: ${name ?: "unavailable"}",
                    "Region: ${region ?: "unavailable"}",
                )
            for (model in
                windows.map { it.modelName?.takeIf(String::isNotBlank) ?: it.id }.distinct()) {
                block(index++).showTitleOnly(model)
            }
        }
        for (window in quota.liveWindows()) {
            block(index++)
                .update(
                    "Live rate limit: ${window.label}",
                    window.describeLive(),
                    window.usagePercent!!.roundToInt(),
                )
        }
        revalidate()
        repaint()
    }

    private fun AzureUsageWindow.describeLive(): String {
        val amount =
            "${remaining!!.toLong()} remaining of ${limit!!.toLong()} ${unit.orEmpty()}".trim()
        return listOfNotNull(amount, QuotaUiUtil.formatReset(resetsAt)).joinToString(" - ")
    }

    private fun block(index: Int): WindowBlockPanel {
        while (blocks.size <= index) {
            val block = WindowBlockPanel(if (blocks.isEmpty()) 3 else 5)
            blocks += block
            add(block)
        }
        return blocks[index]
    }
}

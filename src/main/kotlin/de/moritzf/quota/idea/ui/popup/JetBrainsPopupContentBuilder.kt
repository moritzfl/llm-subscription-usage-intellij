package de.moritzf.quota.idea.ui.popup

import com.intellij.util.ui.JBUI
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.ui.QuotaUiUtil
import de.moritzf.quota.idea.ui.indicator.QuotaIcons
import de.moritzf.quota.jetbrains.JetBrainsQuota
import java.text.NumberFormat
import kotlin.math.roundToInt

internal class JetBrainsPopupSection :
    ProviderPopupSection<JetBrainsQuota>(
        JetBrainsQuota::class.java,
        "JetBrains AI",
        QuotaIcons.JETBRAINS,
    ) {
    private val block = WindowBlockPanel(3)
    private val credits = createMutedLabel("").apply { border = JBUI.Borders.emptyTop(2) }
    private val topUp = createMutedLabel("")

    init {
        add(block)
        add(credits)
        add(topUp)
    }

    override fun showQuota(quota: JetBrainsQuota) {
        showWarning(quota.warnings.joinToString(" "))
        credits.isVisible = false
        topUp.isVisible = false
        val percent = quota.usageFraction()?.times(100)?.roundToInt()
        val info =
            listOfNotNull(
                    percent?.let { message("quota.jetbrains.used", it) },
                    QuotaUiUtil.formatReset(quota.resetsAt),
                )
                .joinToString(" - ")
        val label = quota.accessName ?: message("quota.jetbrains.period")
        if (percent == null) block.showUnavailable(label, info)
        else block.update(label, info, percent)
        val format = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2 }
        quota.period?.remaining?.let {
            credits.text = message("quota.jetbrains.remaining", format.format(it))
            credits.isVisible = true
        }
        quota.topUp?.remaining?.let {
            topUp.text = message("quota.jetbrains.topUp", format.format(it))
            topUp.isVisible = true
        }
        revalidate()
        repaint()
    }
}

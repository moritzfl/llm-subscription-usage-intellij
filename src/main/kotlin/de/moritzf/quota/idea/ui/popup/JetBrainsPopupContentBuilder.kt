package de.moritzf.quota.idea.ui.popup

import com.intellij.util.ui.JBUI
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.ui.QuotaUiUtil
import de.moritzf.quota.idea.ui.indicator.QuotaIcons
import de.moritzf.quota.jetbrains.JetBrainsQuota
import de.moritzf.quota.shared.ProviderQuota
import java.text.NumberFormat
import kotlin.math.roundToInt

internal class JetBrainsPopupSection : ProviderPopupSection() {
    private val title = createSectionTitleLabel("JetBrains AI", QuotaIcons.JETBRAINS)
    private val warning = createWarningLabel("")
    private val block = WindowBlockPanel(3)
    private val credits = createMutedLabel("").apply { border = JBUI.Borders.emptyTop(2) }
    private val topUp = createMutedLabel("")

    init {
        isOpaque = false
        add(createSeparatedBlock())
        add(title)
        add(warning)
        add(block)
        add(credits)
        add(topUp)
    }

    override fun update(quota: ProviderQuota?, error: String?, visible: Boolean) {
        isVisible = visible
        if (!visible) return
        title.text = sectionTitle("JetBrains AI")
        val reading = quota as? JetBrainsQuota
        val text = error ?: reading?.warnings?.joinToString(" ")?.takeIf { it.isNotBlank() }
        warning.text = text.orEmpty()
        warning.isVisible = text != null
        block.clear()
        credits.isVisible = false
        topUp.isVisible = false
        if (error == null && reading == null) block.showLoading(message("quota.jetbrains.period"))
        else if (error == null && reading != null) {
            val percent = reading.usageFraction()?.times(100)?.roundToInt()
            val info =
                listOfNotNull(
                        percent?.let { message("quota.jetbrains.used", it) },
                        QuotaUiUtil.formatReset(reading.resetsAt),
                    )
                    .joinToString(" - ")
            val label = reading.accessName ?: message("quota.jetbrains.period")
            if (percent == null) block.showUnavailable(label, info)
            else block.update(label, info, percent)
            val format = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2 }
            reading.period?.remaining?.let {
                credits.text = message("quota.jetbrains.remaining", format.format(it))
                credits.isVisible = true
            }
            reading.topUp?.remaining?.let {
                topUp.text = message("quota.jetbrains.topUp", format.format(it))
                topUp.isVisible = true
            }
        }
        revalidate()
        repaint()
    }
}

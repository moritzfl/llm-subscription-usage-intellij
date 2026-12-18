package de.moritzf.quota.idea.ui.popup

import com.intellij.util.ui.JBUI
import de.moritzf.quota.antigravity.AntigravityQuota
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.ui.QuotaUiUtil
import de.moritzf.quota.idea.ui.indicator.QuotaIcons
import kotlin.math.roundToInt

internal class AntigravityPopupSection :
    ProviderPopupSection<AntigravityQuota>(
        AntigravityQuota::class.java,
        "Antigravity",
        QuotaIcons.ANTIGRAVITY,
    ) {
    private val creditsLabel = createMutedLabel("").apply { border = JBUI.Borders.emptyTop(2) }
    private val blocks = mutableListOf<WindowBlockPanel>()

    init {
        add(creditsLabel)
    }

    override fun showQuota(quota: AntigravityQuota) {
        showWarning(quota.warnings.joinToString(" "))
        blocks.forEach { it.clear() }
        val credits = quota.remainingCredits
        creditsLabel.isVisible = credits != null
        if (credits != null) {
            creditsLabel.text =
                message(
                    "quota.credit.balance",
                    java.text.NumberFormat.getIntegerInstance().format(credits),
                )
        }
        for ((index, window) in quota.windows.withIndex()) {
            val label = if (window.window == "weekly") "Weekly" else window.label
            val title = "${window.group} / $label"
            val percent = window.usagePercent?.roundToInt()
            val info = buildList {
                add(
                    when {
                        window.disabled -> "Unavailable"
                        percent == null -> "Usage unavailable"
                        else -> quotaPercentText(percent)
                    },
                )
                QuotaUiUtil.formatReset(window.resetsAt)?.let(::add)
            }
                .joinToString(" - ")
            block(index).apply {
                if (percent != null) update(title, info, percent) else showUnavailable(title, info)
            }
        }
        revalidate()
        repaint()
    }

    private fun block(index: Int): WindowBlockPanel {
        while (blocks.size <= index) {
            val block = WindowBlockPanel(if (blocks.isEmpty()) 3 else 5)
            blocks += block
            // Windows stay above the credit balance, which closes the section.
            add(block, getComponentZOrder(creditsLabel))
        }
        return blocks[index]
    }
}

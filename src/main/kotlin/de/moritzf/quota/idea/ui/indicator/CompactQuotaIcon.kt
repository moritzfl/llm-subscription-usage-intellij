package de.moritzf.quota.idea.ui.indicator

import com.intellij.util.ui.JBUI
import de.moritzf.quota.idea.settings.QuotaColorMode
import java.awt.Component
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import javax.swing.Icon
import javax.swing.JComponent
import kotlin.math.roundToInt

/**
 * A provider badge and a bottom-up quota track. A broken track means no percentage is available.
 */
internal class CompactQuotaIcon(
    provider: Icon,
    component: JComponent,
    private val usedPercent: Int,
    showRemaining: Boolean = remainingQuotaEnabled(),
    private val colorMode: QuotaColorMode = indicatorColorMode(),
) : Icon {
    private val percent = displayQuotaPercent(usedPercent, showRemaining)
    private val size = JBUI.scale(14)
    private val badge = scaleIconDown(provider, component, size, size)
    private val barWidth = JBUI.scale(5)

    override fun getIconWidth() = size + JBUI.scale(3) + barWidth

    override fun getIconHeight() = JBUI.scale(16)

    override fun paintIcon(c: Component, g: Graphics, x: Int, y: Int) {
        badge.paintIcon(
            c,
            g,
            x + (size - badge.iconWidth) / 2,
            y + (iconHeight - badge.iconHeight) / 2,
        )
        val bar = g.create(x + iconWidth - barWidth, y, barWidth, iconHeight) as Graphics2D
        try {
            bar.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            val palette = QuotaPalette(c)
            bar.color = palette.track
            if (percent < 0) {
                val dash = iconHeight / 4
                repeat(3) {
                    bar.fillRoundRect(0, it * (iconHeight - dash) / 2, barWidth, dash, dash, dash)
                }
                return
            }
            bar.fillRoundRect(0, 0, barWidth, iconHeight, barWidth, barWidth)
            if (percent == 0) return
            bar.color = palette.fill(QuotaUsageColors.usageColor(usedPercent, colorMode))
            val fill =
                if (percent >= 100) iconHeight
                else (iconHeight * percent / 100.0).roundToInt().coerceIn(1, iconHeight - 1)
            if (fill < barWidth) bar.fillRect(0, iconHeight - fill, barWidth, fill)
            else bar.fillRoundRect(0, iconHeight - fill, barWidth, fill, barWidth, barWidth)
        } finally {
            bar.dispose()
        }
    }
}

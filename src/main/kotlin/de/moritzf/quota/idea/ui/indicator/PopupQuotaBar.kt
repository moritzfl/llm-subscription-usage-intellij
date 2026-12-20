package de.moritzf.quota.idea.ui.indicator

import com.intellij.util.ui.JBUI
import de.moritzf.quota.idea.settings.QuotaColorMode
import java.awt.Graphics
import javax.swing.JProgressBar
import javax.swing.UIManager

/** The popup and its settings preview use the same accessible, determinate progress bar. */
internal class PopupQuotaBar : JProgressBar(0, 100) {
    private var nativeProgress = false

    init {
        isOpaque = false
        preferredSize = JBUI.size(200, 4)
        border = JBUI.Borders.emptyTop(1)
    }

    fun updateUsage(usedPercent: Int?, showRemaining: Boolean, colorMode: QuotaColorMode) {
        val displayed = displayQuotaPercentOrNull(usedPercent, showRemaining)
        isVisible = displayed != null
        value = displayed ?: 0
        nativeProgress = colorMode == QuotaColorMode.IDE_PROGRESS
        foreground =
            when {
                nativeProgress -> UIManager.getColor("ProgressBar.foreground")
                usedPercent == null || usedPercent < 0 -> QuotaUsageColors.GRAY
                else -> QuotaUsageColors.usageColor(usedPercent, colorMode)
            }
        repaint()
    }

    override fun paintComponent(g: Graphics) {
        // Some IDE themes ignore the Swing foreground. Delegate only for the native style.
        if (nativeProgress) {
            super.paintComponent(g)
            return
        }
        val top = insets.top
        paintQuotaTrack(
            g,
            width,
            top,
            height - top,
            percentComplete,
            foreground,
            QuotaPalette(this),
        )
    }
}

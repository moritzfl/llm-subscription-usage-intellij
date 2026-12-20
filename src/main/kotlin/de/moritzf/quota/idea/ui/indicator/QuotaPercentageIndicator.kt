package de.moritzf.quota.idea.ui.indicator

import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.panels.NonOpaquePanel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.components.BorderLayoutPanel
import java.awt.Color
import java.awt.Dimension
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import javax.swing.Icon
import javax.swing.SwingConstants
import kotlin.math.roundToInt

/** The status bar and the settings preview use the same provider badge and usage tracks. */
internal class QuotaPercentageBar : BorderLayoutPanel() {
    private val source = JBLabel().apply { border = JBUI.Borders.emptyRight(3) }
    private val indicator = QuotaPercentageIndicator()

    init {
        isOpaque = false
        addToLeft(source)
        addToCenter(indicator)
    }

    fun setProviderIcon(icon: Icon) {
        val size = JBUI.scale(13)
        source.icon = scaleIconDown(icon, source, size, size)
    }

    fun updateUsage(
        text: String,
        usedPercent: Int,
        periodElapsedFraction: Double?,
        showRemaining: Boolean = remainingQuotaEnabled(),
        monochrome: Boolean = monochromeQuotaDisplayEnabled(),
    ) {
        val displayedPercent = displayQuotaPercent(usedPercent, showRemaining)
        indicator.update(
            text = text,
            fraction = displayedPercent.coerceAtLeast(0) / 100.0,
            fillColor =
                if (usedPercent < 0) QuotaUsageColors.GRAY
                else QuotaUsageColors.usageColor(usedPercent, monochrome),
            periodElapsedFraction = periodElapsedFraction,
            monochrome = monochrome,
        )
    }
}

internal class QuotaPercentageIndicator : NonOpaquePanel() {
    private val textLabel =
        object : JBLabel() {
                override fun updateUI() {
                    super.updateUI()
                    val statusFont = JBUI.CurrentTheme.StatusBar.font()
                    font =
                        statusFont.deriveFont((statusFont.size2D - JBUI.scale(2)).coerceAtLeast(1f))
                    foreground = JBUI.CurrentTheme.StatusBar.Widget.FOREGROUND
                }
            }
            .apply { horizontalAlignment = SwingConstants.CENTER }
    private var usageFraction = 0.0
    private var usageColor: Color = QuotaUsageColors.GRAY
    private var periodFraction: Double? = null
    private var periodColor: Color = QuotaUsageColors.ELAPSED

    init {
        layout = null
        add(textLabel)
    }

    fun update(
        text: String,
        fraction: Double,
        fillColor: Color,
        periodElapsedFraction: Double? = null,
        monochrome: Boolean = monochromeQuotaDisplayEnabled(),
    ) {
        textLabel.text = text
        usageFraction = fraction.coerceIn(0.0, 1.0)
        usageColor = fillColor
        periodFraction = periodElapsedFraction?.coerceIn(0.0, 1.0)
        periodColor = if (monochrome) QuotaUsageColors.MONOCHROME else QuotaUsageColors.ELAPSED
        revalidate()
        repaint()
    }

    override fun getPreferredSize(): Dimension {
        val textSize = textLabel.preferredSize
        return Dimension(
            maxOf(100, textSize.width + JBUI.scale(4)),
            textSize.height + JBUI.scale(DUAL_TRACK_HEIGHT),
        )
    }

    override fun getMinimumSize(): Dimension =
        Dimension(preferredSize.width, textLabel.preferredSize.height)

    override fun doLayout() {
        val textHeight = minOf(textLabel.preferredSize.height, height)
        val top = (height - textHeight - tracksHeight(textHeight)) / 2
        textLabel.setBounds(0, top, width, textHeight)
    }

    // Let the tracks give up height first when the status bar is shorter than preferred.
    private fun tracksHeight(textHeight: Int): Int =
        minOf(height - textHeight, JBUI.scale(if (periodFraction == null) 4 else DUAL_TRACK_HEIGHT))

    override fun paintComponent(g: Graphics) {
        super.paintComponent(g)
        val tracksHeight = tracksHeight(textLabel.height)
        if (width <= 0 || tracksHeight <= 0) return

        val top = textLabel.y + textLabel.height
        val elapsed = periodFraction
        val palette = QuotaPalette(this)
        val graphics = g.create() as Graphics2D
        try {
            graphics.setRenderingHint(
                RenderingHints.KEY_ANTIALIASING,
                RenderingHints.VALUE_ANTIALIAS_ON,
            )
            if (elapsed == null || tracksHeight == 1) {
                paintTrack(graphics, top, tracksHeight, usageFraction, usageColor, palette)
            } else {
                val gap = minOf(JBUI.scale(1), tracksHeight - 2)
                val periodHeight = (tracksHeight - gap) / 2
                val usageHeight = tracksHeight - gap - periodHeight
                paintTrack(graphics, top, usageHeight, usageFraction, usageColor, palette)
                paintTrack(
                    graphics,
                    top + usageHeight + gap,
                    periodHeight,
                    elapsed,
                    periodColor,
                    palette,
                )
            }
        } finally {
            graphics.dispose()
        }
    }

    private fun paintTrack(
        graphics: Graphics2D,
        y: Int,
        height: Int,
        fraction: Double,
        fill: Color,
        palette: QuotaPalette,
    ) {
        graphics.color = palette.track
        graphics.fillRoundRect(0, y, width, height, height, height)
        if (fraction > 0.0) {
            val fillWidth = (width * fraction).roundToInt().coerceAtLeast(1)
            graphics.color = palette.fill(fill)
            graphics.fillRoundRect(0, y, fillWidth, height, height, height)
        }
    }

    private companion object {
        private const val DUAL_TRACK_HEIGHT = 7
    }
}

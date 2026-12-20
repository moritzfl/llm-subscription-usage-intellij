package de.moritzf.quota.idea.ui.indicator

import com.intellij.ui.scale.JBUIScale
import com.intellij.util.ui.JBUI
import de.moritzf.quota.idea.settings.QuotaColorMode
import java.awt.image.BufferedImage
import javax.swing.JLabel
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class QuotaPercentageIndicatorTest {
    @Test
    fun bothTracksFitBelowTheTextInAShortStatusBar() = SwingUtilities.invokeAndWait {
        val originalScale = JBUIScale.scale(1f)
        try {
            for (scale in listOf(1f, 1.25f, 1.5f, 2f)) {
                JBUIScale.setUserScaleFactorForTest(scale)
                val text = "44% • 21d 5h"
                val indicator = QuotaPercentageIndicator()
                indicator.update(text, 0.44, QuotaUsageColors.GREEN)
                val singleTrackSize = indicator.preferredSize

                indicator.update(text, 0.44, QuotaUsageColors.GREEN, periodElapsedFraction = 0.31)

                val label = indicator.getComponent(0) as JLabel
                val size = indicator.preferredSize
                assertEquals(singleTrackSize, size, "UI scale: $scale")
                val textHeight = label.preferredSize.height
                val trackBlock = JBUI.scale(7)
                val divider = JBUI.scale(1)
                val usageHeight = (trackBlock - divider + 1) / 2
                assertEquals(textHeight + trackBlock, size.height, "UI scale: $scale")
                assertTrue(size.width <= maxOf(110, label.preferredSize.width + JBUI.scale(4)))

                indicator.setSize(size)
                indicator.doLayout()
                assertEquals(
                    (textHeight until textHeight + usageHeight).toList() +
                        (textHeight + usageHeight + divider until size.height).toList(),
                    paintedTrackRows(indicator, textHeight),
                    "UI scale: $scale",
                )

                // Give the tracks just enough room for two one-pixel lines separated by a gap.
                indicator.setSize(size.width, textHeight + 3)
                indicator.doLayout()
                assertEquals(textHeight, label.height, "UI scale: $scale")
                assertEquals(
                    listOf(textHeight, textHeight + 2),
                    paintedTrackRows(indicator, textHeight),
                    "UI scale: $scale",
                )
            }
        } finally {
            JBUIScale.setUserScaleFactorForTest(originalScale)
        }
    }

    @Test
    fun remainingBarUsesDisplayFractionButUsedSeverityColor() = SwingUtilities.invokeAndWait {
        val bar = QuotaPercentageBar()
        val indicator = bar.components.filterIsInstance<QuotaPercentageIndicator>().single()

        fun coloredX(usedPercent: Int, color: java.awt.Color): List<Int> {
            bar.updateUsage(
                formatQuotaPercent(usedPercent, showRemaining = true),
                usedPercent,
                periodElapsedFraction = null,
                showRemaining = true,
            )
            indicator.setSize(100, 20)
            indicator.doLayout()
            val image = BufferedImage(100, 20, BufferedImage.TYPE_INT_ARGB)
            val graphics = image.createGraphics()
            try {
                indicator.paint(graphics)
            } finally {
                graphics.dispose()
            }
            return (0 until image.height).flatMap { y ->
                (0 until image.width).filter { x -> image.getRGB(x, y) == color.rgb }
            }
        }

        val palette = QuotaPalette(indicator)
        val greenX = coloredX(10, palette.fill(QuotaUsageColors.GREEN))
        val maxGreen = greenX.maxOrNull()
        assertTrue(maxGreen != null && maxGreen >= 80, "green fill should cover 90%")
        val redX = coloredX(95, palette.fill(QuotaUsageColors.RED))
        val maxRed = redX.maxOrNull()
        assertTrue(maxRed != null && maxRed < 10, "red fill should cover only 5%")
        assertTrue(
            coloredX(100, palette.fill(QuotaUsageColors.RED)).isEmpty(),
            "zero remaining stays empty",
        )
    }

    @Test
    fun singleColorModesApplyToBothUsageAndElapsedTime() = SwingUtilities.invokeAndWait {
        val bar = QuotaPercentageBar()
        val indicator = bar.components.filterIsInstance<QuotaPercentageIndicator>().single()
        for ((mode, color) in
            listOf(
                QuotaColorMode.MONOCHROME to QuotaUsageColors.MONOCHROME,
                QuotaColorMode.IDE_PROGRESS to JBUI.CurrentTheme.ProgressBar.PROGRESS,
            )) {
            bar.updateUsage("95%", 95, 0.5, showRemaining = false, colorMode = mode)
            indicator.setSize(indicator.preferredSize)
            indicator.doLayout()
            val image =
                BufferedImage(indicator.width, indicator.height, BufferedImage.TYPE_INT_ARGB)
            val graphics = image.createGraphics()
            try {
                indicator.paint(graphics)
            } finally {
                graphics.dispose()
            }
            val label = indicator.getComponent(0) as JLabel
            val trackTop = label.y + label.height
            val fill = QuotaPalette(indicator).fill(color)
            assertEquals(fill.rgb, image.getRGB(2, trackTop + 1))
            assertEquals(fill.rgb, image.getRGB(2, indicator.height - 2))
        }
    }

    private fun paintedTrackRows(indicator: QuotaPercentageIndicator, textHeight: Int): List<Int> {
        val image = BufferedImage(indicator.width, indicator.height, BufferedImage.TYPE_INT_ARGB)
        val graphics = image.createGraphics()
        try {
            indicator.paint(graphics)
        } finally {
            graphics.dispose()
        }
        val x = indicator.width - JBUI.scale(6)
        return (textHeight until indicator.height).filter { image.getRGB(x, it) ushr 24 != 0 }
    }
}

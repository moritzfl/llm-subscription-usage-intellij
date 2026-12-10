package de.moritzf.quota.idea.ui.indicator

import com.intellij.ui.scale.JBUIScale
import com.intellij.util.ui.JBUI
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

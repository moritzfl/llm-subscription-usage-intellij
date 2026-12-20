package de.moritzf.quota.idea.ui.indicator

import com.intellij.ui.ColorUtil
import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import de.moritzf.quota.idea.settings.QuotaColorMode
import de.moritzf.quota.idea.ui.onFormEdt
import java.awt.Color
import java.awt.image.BufferedImage
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.UIManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class QuotaPaletteTest {
    @Test
    fun fillsContrastWithBothTheTrackAndTheSurface() = onFormEdt {
        val panel = JPanel()
        val colors =
            listOf(
                QuotaUsageColors.GREEN,
                QuotaUsageColors.ORANGE,
                QuotaUsageColors.RED,
                QuotaUsageColors.ELAPSED,
                QuotaUsageColors.MONOCHROME,
                QuotaUsageColors.IDE_PROGRESS,
                Color(128, 128, 128, 30),
            )
        val surfaces = (0..255).map { Color(it, it, it) } + listOf(Color(0x2B2D30), Color(0xDCEBFF))
        for (surface in surfaces) {
            panel.background = surface
            val palette = QuotaPalette(panel)
            assertTrue(ColorUtil.getContrast(palette.track, surface) >= 1.2)
            for (color in colors) {
                val fill = palette.fill(color)
                assertEquals(255, fill.alpha)
                assertContrast(fill, palette.track, surface)
            }
        }
    }

    @Test
    fun lightThemeUsesVividGreenAndOrangeAtTheWarningThreshold() = onFormEdt {
        val palette = QuotaPalette(JPanel().apply { background = Color(0xEDEDED) })
        val green = palette.fill(QuotaUsageColors.usageColor(69, QuotaColorMode.USAGE))
        val orange = palette.fill(QuotaUsageColors.usageColor(70, QuotaColorMode.USAGE))
        val red = palette.fill(QuotaUsageColors.usageColor(90, QuotaColorMode.USAGE))
        assertTrue(green.green >= 135 && green.green - green.red > 90, "$green")
        assertTrue(orange.red >= 195 && orange.green in 75..120 && orange.blue < 20, "$orange")
        assertTrue(red.red > red.green && red.green < orange.green, "$red")
    }

    @Test
    fun darkThemeKeepsGreenOrangeAndRedDistinct() = onFormEdt {
        val wasDark = !JBColor.isBright()
        try {
            JBColor.setDark(true)
            val surface = Color(0x2B2D30)
            val palette = QuotaPalette(JPanel().apply { background = surface })
            val green = palette.fill(QuotaUsageColors.GREEN)
            val orange = palette.fill(QuotaUsageColors.ORANGE)
            val red = palette.fill(QuotaUsageColors.RED)
            for (color in listOf(green, orange, red)) assertContrast(color, palette.track, surface)
            assertTrue(green.green - maxOf(green.red, green.blue) >= 80, "$green")
            assertTrue(orange.red > orange.green && orange.green - orange.blue >= 80, "$orange")
            assertTrue(red.red - red.green >= 100 && red.blue > orange.blue, "$red")
        } finally {
            JBColor.setDark(wasDark)
        }
    }

    @Test
    fun existingBarsFollowThemeAndOpaqueParentChangesOnRepaint() = onFormEdt {
        val host = JPanel()
        val label = JLabel()
        val bar = QuotaPercentageBar()
        host.add(
            JPanel().apply {
                isOpaque = false
                add(label)
                add(bar)
            },
        )
        val compact =
            CompactQuotaIcon(
                QuotaIcons.OPENAI,
                label,
                50,
                showRemaining = false,
                colorMode = QuotaColorMode.USAGE,
            )
        bar.updateUsage("50%", 50, 0.5, showRemaining = false, colorMode = QuotaColorMode.USAGE)
        val indicator = bar.components.filterIsInstance<QuotaPercentageIndicator>().single()
        indicator.size = indicator.preferredSize
        indicator.doLayout()
        val image =
            BufferedImage(
                indicator.width + compact.iconWidth,
                maxOf(indicator.height, compact.iconHeight),
                BufferedImage.TYPE_INT_ARGB,
            )
        val filledX = indicator.width / 4
        val emptyX = 3 * indicator.width / 4
        val key = "ProgressBar.passedColor"
        val original = UIManager.put(key, null)
        try {
            for ((surface, accent) in
                listOf(
                    Color.WHITE to Color(0x00512A),
                    Color.WHITE to Color(0x003633),
                    Color.BLACK to Color(0x003633),
                    Color(0x36384A) to Color(0xB8FFD8),
                )) {
                host.background = surface
                UIManager.put(key, accent)
                val g = image.createGraphics()
                try {
                    g.color = surface
                    g.fillRect(0, 0, image.width, image.height)
                    indicator.paint(g)
                    compact.paintIcon(label, g, indicator.width, 0)
                } finally {
                    g.dispose()
                }
                val usageY = indicator.getComponent(0).height + 1
                val fill = Color(image.getRGB(filledX, usageY))
                val track = Color(image.getRGB(emptyX, usageY))
                assertContrast(fill, track, surface)
                if (
                    ColorUtil.getContrast(accent, track) >= 3 &&
                        ColorUtil.getContrast(accent, surface) >= 3
                ) {
                    assertEquals(accent, fill)
                }
                val x = image.width - JBUI.scale(3)
                assertEquals(fill.rgb, image.getRGB(x, 3 * compact.iconHeight / 4))
                assertEquals(track.rgb, image.getRGB(x, compact.iconHeight / 4))
                val elapsedY = indicator.height - 2
                assertContrast(
                    Color(image.getRGB(filledX, elapsedY)),
                    Color(image.getRGB(emptyX, elapsedY)),
                    surface,
                )
            }
        } finally {
            UIManager.put(key, original)
        }
    }

    private fun assertContrast(fill: Color, track: Color, surface: Color) {
        assertTrue(ColorUtil.getContrast(fill, track) >= 3.0, "$fill on $track")
        assertTrue(ColorUtil.getContrast(fill, surface) >= 3.0, "$fill on $surface")
    }
}

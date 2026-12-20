package de.moritzf.quota.idea.ui.indicator

import com.intellij.ui.ColorUtil
import com.intellij.ui.Gray
import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import de.moritzf.quota.idea.settings.QuotaColorMode
import java.awt.Color
import java.awt.Component

internal object QuotaUsageColors {
    val GREEN: Color = JBUI.CurrentTheme.ProgressBar.PASSED
    // Darkening the standard yellow warning color for a light surface turns it brown.
    val ORANGE: Color = JBColor(0xC95800, 0xFF9130)
    val RED: Color = JBUI.CurrentTheme.ProgressBar.FAILED
    val GRAY: Color = JBColor(Gray._208, Gray._85)
    val MONOCHROME: Color = JBColor(Gray._110, Gray._190)
    val IDE_PROGRESS: Color = JBUI.CurrentTheme.ProgressBar.PROGRESS
    val ELAPSED: Color = JBUI.CurrentTheme.Link.Foreground.ENABLED

    fun usageColor(percent: Int, mode: QuotaColorMode): Color =
        when (mode) {
            QuotaColorMode.MONOCHROME -> MONOCHROME
            QuotaColorMode.IDE_PROGRESS -> IDE_PROGRESS
            QuotaColorMode.USAGE ->
                when {
                    percent >= 90 -> RED
                    percent >= 70 -> ORANGE
                    else -> GREEN
                }
        }
}

/** Resolve on paint: the toolbar, status bar and settings can have different backgrounds. */
internal class QuotaPalette(component: Component) {
    private val surface =
        UIUtil.findNearestOpaque(component)?.background ?: UIUtil.getPanelBackground()
    private val useLightFill =
        ColorUtil.getContrast(surface, Color.WHITE) > ColorUtil.getContrast(surface, Color.BLACK)
    private val ink = if (useLightFill) Color.WHITE else Color.BLACK

    // Keep the unfilled portion visible but quieter than the fill, including on mid-tone themes.
    val track: Color =
        (if (useLightFill) DARK_TRACKS else LIGHT_TRACKS).first {
            ColorUtil.getContrast(it, surface) >= 1.2
        }

    fun fill(themeColor: Color): Color {
        // Snapshot dynamic theme colors and paint opaque pixels so the measured contrast holds.
        val source = Color(themeColor.rgb)
        if (legible(source)) return source
        // Boost saturation first so the small fills stay distinct when adjusted for contrast.
        val vivid =
            if (useLightFill) ColorUtil.brighter(ColorUtil.saturate(source, 3), 5)
            else ColorUtil.saturate(source, 8)
        for (step in 0 until 20) {
            val adjusted = ColorUtil.mix(vivid, ink, step / 20.0)
            if (legible(adjusted)) return adjusted
        }
        return ink
    }

    private fun legible(color: Color) =
        ColorUtil.getContrast(color, track) >= 3.0 && ColorUtil.getContrast(color, surface) >= 3.0

    private companion object {
        val DARK_TRACKS = listOf(Gray._78, Gray._100, Gray._50)
        val LIGHT_TRACKS = listOf(Gray._216, Gray._185, Gray._240)
    }
}

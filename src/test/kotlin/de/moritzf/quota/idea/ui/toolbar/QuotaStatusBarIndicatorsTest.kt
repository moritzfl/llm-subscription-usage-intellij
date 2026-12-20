package de.moritzf.quota.idea.ui.toolbar

import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.util.IconLoader
import com.intellij.util.ui.JBUI
import de.moritzf.quota.idea.common.QuotaProvider
import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.common.QuotaUsageService
import de.moritzf.quota.idea.settings.QuotaColorMode
import de.moritzf.quota.idea.settings.QuotaDisplayMode
import de.moritzf.quota.idea.settings.QuotaSettingsState
import de.moritzf.quota.idea.settings.descendants
import de.moritzf.quota.idea.settings.layoutHeadless
import de.moritzf.quota.idea.ui.indicator.CompactQuotaIcon
import de.moritzf.quota.idea.ui.indicator.QuotaIcons
import de.moritzf.quota.idea.ui.indicator.QuotaIndicatorComponent
import de.moritzf.quota.idea.ui.indicator.QuotaIndicatorData
import de.moritzf.quota.idea.ui.indicator.QuotaIndicatorLocation
import de.moritzf.quota.idea.ui.indicator.QuotaIndicatorSource
import de.moritzf.quota.idea.ui.indicator.QuotaPalette
import de.moritzf.quota.idea.ui.indicator.QuotaPercentageBar
import de.moritzf.quota.idea.ui.indicator.QuotaUsageColors
import de.moritzf.quota.idea.ui.indicator.scaledCakeIcon
import de.moritzf.quota.idea.ui.onFormEdt
import de.moritzf.quota.litellm.LiteLlmQuota
import java.awt.Color
import java.awt.GraphicsEnvironment
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

class QuotaStatusBarIndicatorsTest {
    @Test
    fun toolbarIconAndPaddingBothActivateTheButtonAcrossUpdates() = onFormEdt {
        val settings = QuotaSettingsState()
        settings.setLocation(QuotaIndicatorLocation.MAIN_TOOLBAR)
        settings.addAccount(QuotaProviderType.LITELLM)
        registerService(QuotaSettingsState::class.java, settings)
        registerService(
            QuotaUsageService::class.java,
            QuotaUsageService(emptyList(), { settings }, scheduleOnInit = false),
        )
        val action = QuotaMainToolbarAction()
        val presentation = Presentation()
        val button =
            assertIs<QuotaIndicatorComponent>(
                action.createCustomComponent(presentation, "MainToolbar"),
            )
        var clicks = 0
        button.addActionListener { clicks++ }
        for (mode in QuotaDisplayMode.supportedFor(QuotaIndicatorLocation.MAIN_TOOLBAR)) {
            settings.setDisplayMode(mode)
            action.updateCustomComponent(button, presentation)
            button.size = button.preferredSize
            layoutHeadless(button)
            assertTrue(button.width > 0 && button.height > 0)
            val before = clicks
            for (x in listOf(1, button.width / 2)) {
                val y = button.height / 2
                val target = SwingUtilities.getDeepestComponentAt(button, x, y)
                assertSame(button, target)
                for (id in listOf(MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED)) {
                    target.dispatchEvent(
                        MouseEvent(target, id, 0, 0, x, y, 1, false, MouseEvent.BUTTON1),
                    )
                    action.updateCustomComponent(button, presentation)
                }
            }
            assertEquals(before + 2, clicks)
        }
    }

    @Test
    fun compactButtonsFollowProviderOrderAndDefaultLoginsIndependentlyOfLastUsed() = onFormEdt {
        val settings = QuotaSettingsState()
        val first = settings.addAccount(QuotaProviderType.LITELLM)
        settings.addAccount(QuotaProviderType.OPENAI_COMPATIBLE)
        settings.addAccount(QuotaProviderType.CLAUDE)
        val jetBrains = settings.addAccount(QuotaProviderType.JETBRAINS)
        val work = settings.addAccount(QuotaProviderType.LITELLM)
        settings.setDefaultAccount(work.id)
        settings.setSource(QuotaIndicatorSource.LAST_USED)
        settings.setLastActiveAccount(first.id)
        settings.compactIndicatorProviders.remove(QuotaProviderType.CLAUDE.id)
        val provider =
            object : QuotaProvider {
                override val type = QuotaProviderType.LITELLM
                override val accountId = work.id

                override fun getLastQuota() = LiteLlmQuota(25.0, 100.0)

                override fun refresh() = error("Rendering must not fetch quotas")

                override fun clearData(error: String?) = Unit
            }
        val service = QuotaUsageService(listOf(provider), { settings }, scheduleOnInit = false)
        registerService(QuotaSettingsState::class.java, settings)
        registerService(QuotaUsageService::class.java, service)
        val clicks = mutableListOf<String>()
        val row = QuotaStatusBarIndicators { _, data -> clicks.add(data.accountId) }
        fun buttons() = row.components.filterIsInstance<QuotaIndicatorComponent>()
        row.updateUsage(service, QuotaDisplayMode.COMPACT_BARS)
        row.size = row.preferredSize
        layoutHeadless(row)
        val initial = buttons()
        assertEquals(2, initial.size)
        assertTrue(row.width < JBUI.scale(70))
        assertTrue("25.00" in initial.first().toolTipText)
        assertTrue("JetBrains AI" in initial.last().toolTipText)
        initial.forEach { button ->
            val label = assertIs<JLabel>(button.components.single())
            assertTrue(label.text.isNullOrEmpty())
            assertIs<CompactQuotaIcon>(label.icon)
            button.doClick(0)
        }
        assertEquals(listOf(work.id, jetBrains.id), clicks)
        settings.setDefaultAccount(first.id)
        row.updateUsage(service, QuotaDisplayMode.COMPACT_BARS)
        assertEquals(initial, buttons())
        buttons().first().doClick(0)
        assertEquals(first.id, clicks.last())
        settings.compactIndicatorProviders.clear()
        row.updateUsage(service, QuotaDisplayMode.COMPACT_BARS)
        assertSame(QuotaIcons.STATUS, (buttons().single().components.single() as JLabel).icon)
        row.updateUsage(service, QuotaDisplayMode.PERCENTAGE_BAR)
        buttons().single().doClick(0)
        assertEquals(first.id, clicks.last())
    }

    @Test
    fun remainingAndMonochromeSettingsUpdateIndicators() = onFormEdt {
        val settings = QuotaSettingsState().apply { showRemainingQuota = true }
        registerService(QuotaSettingsState::class.java, settings)
        val indicator = QuotaIndicatorComponent(4) { _, _ -> }
        val data = QuotaIndicatorData(QuotaProviderType.LITELLM, LiteLlmQuota(25.0, 100.0), null)

        indicator.updateUsage(data, QuotaDisplayMode.CAKE_DIAGRAM)
        var label = assertIs<JLabel>(indicator.components.single())
        fun pixels(icon: javax.swing.Icon): List<Int> {
            val image = BufferedImage(icon.iconWidth, icon.iconHeight, BufferedImage.TYPE_INT_ARGB)
            val graphics = image.createGraphics()
            try {
                icon.paintIcon(label, graphics, 0, 0)
            } finally {
                graphics.dispose()
            }
            return (0 until image.height).flatMap { y ->
                (0 until image.width).map { x -> image.getRGB(x, y) }
            }
        }
        assertEquals(pixels(scaledCakeIcon(75, label, usedPercent = 25)), pixels(label.icon))

        settings.indicatorColorMode = QuotaColorMode.MONOCHROME
        indicator.updateUsage(data, QuotaDisplayMode.CAKE_DIAGRAM)
        label = assertIs<JLabel>(indicator.components.single())
        assertEquals(pixels(scaledCakeIcon(75, label)), pixels(label.icon))

        indicator.updateUsage(data, QuotaDisplayMode.COMPACT_BARS)
        label = assertIs<JLabel>(indicator.components.single())
        val actual = assertIs<CompactQuotaIcon>(label.icon)
        val expected =
            CompactQuotaIcon(
                QuotaIcons.LITELLM,
                label,
                25,
                showRemaining = true,
                colorMode = QuotaColorMode.MONOCHROME,
            )
        assertEquals(pixels(expected), pixels(actual))

        settings.popupColorMode = QuotaColorMode.MONOCHROME
        settings.indicatorColorMode = QuotaColorMode.IDE_PROGRESS
        indicator.updateUsage(data, QuotaDisplayMode.COMPACT_BARS)
        val progress = assertIs<CompactQuotaIcon>(label.icon)
        val fill = QuotaPalette(label).fill(JBUI.CurrentTheme.ProgressBar.PROGRESS)
        assertTrue(fill.rgb in pixels(progress))

        indicator.updateUsage(data, QuotaDisplayMode.PERCENTAGE_BAR)
        val bar = assertIs<QuotaPercentageBar>(indicator.components.single())
        val text = bar.descendants().filterIsInstance<JLabel>().single { it.icon == null }
        assertEquals("75%", text.text)
    }

    @Test
    fun errorsHideRetainedQuotaInCakeAndPercentageBar() = onFormEdt {
        val settings = QuotaSettingsState().apply { showRemainingQuota = true }
        registerService(QuotaSettingsState::class.java, settings)
        val indicator = QuotaIndicatorComponent(4) { _, _ -> }
        val data =
            QuotaIndicatorData(
                QuotaProviderType.LITELLM,
                LiteLlmQuota(0.0, 100.0),
                "refresh failed",
            )

        indicator.updateUsage(data, QuotaDisplayMode.CAKE_DIAGRAM)
        val label = assertIs<JLabel>(indicator.components.single())
        assertEquals(scaledCakeIcon(-1, label), label.icon)

        indicator.updateUsage(data, QuotaDisplayMode.PERCENTAGE_BAR)
        val bar = assertIs<QuotaPercentageBar>(indicator.components.single())
        val text = bar.descendants().filterIsInstance<JLabel>().single { it.icon == null }
        assertEquals("error", text.text)
    }

    @Test
    fun remainingCakeUsesConsumptionSeverityColors() = onFormEdt {
        val label = JLabel()
        fun hasColor(icon: javax.swing.Icon, color: Color): Boolean {
            val image = BufferedImage(icon.iconWidth, icon.iconHeight, BufferedImage.TYPE_INT_ARGB)
            val graphics = image.createGraphics()
            try {
                icon.paintIcon(label, graphics, 0, 0)
            } finally {
                graphics.dispose()
            }
            return (0 until image.height).any { y ->
                (0 until image.width).any { x ->
                    val pixel = Color(image.getRGB(x, y), true)
                    pixel.alpha > 0 &&
                        pixel.red == color.red &&
                        pixel.green == color.green &&
                        pixel.blue == color.blue
                }
            }
        }

        IconLoader.activate()
        try {
            val host = JPanel().apply { add(label) }
            val cake = scaledCakeIcon(75, label, usedPercent = 25)
            for (background in listOf(Color.WHITE, Color.BLACK)) {
                host.background = background
                val palette = QuotaPalette(host)
                val green = palette.fill(QuotaUsageColors.GREEN)
                val red = palette.fill(QuotaUsageColors.RED)
                assertTrue(hasColor(cake, green), "$green on $background")
                assertTrue(
                    hasColor(scaledCakeIcon(5, label, usedPercent = 95), red),
                    "$red on $background",
                )
                assertTrue(
                    hasColor(scaledCakeIcon(0, label, usedPercent = 100), red),
                    "$red on $background",
                )
                assertFalse(hasColor(scaledCakeIcon(75, label), green))
                assertFalse(hasColor(scaledCakeIcon(-1, label, usedPercent = -1), red))
            }
        } finally {
            if (GraphicsEnvironment.isHeadless()) IconLoader.deactivate()
        }
    }

    @Test
    fun trackFillsUpwardAndDistinguishesUnavailableFromZero() = onFormEdt {
        val label = JLabel()
        fun track(
            usedPercent: Int,
            showRemaining: Boolean = false,
            colorMode: QuotaColorMode = QuotaColorMode.USAGE,
        ): List<Int> {
            val icon =
                CompactQuotaIcon(QuotaIcons.OPENAI, label, usedPercent, showRemaining, colorMode)
            val image = BufferedImage(icon.iconWidth, icon.iconHeight, BufferedImage.TYPE_INT_ARGB)
            val graphics = image.createGraphics()
            try {
                icon.paintIcon(label, graphics, 0, 0)
            } finally {
                graphics.dispose()
            }
            return (0 until image.height).map { image.getRGB(image.width - JBUI.scale(3), it) }
        }
        val palette = QuotaPalette(label)
        val green = palette.fill(QuotaUsageColors.GREEN).rgb
        val red = palette.fill(QuotaUsageColors.RED).rgb
        val half = track(50)
        assertEquals(palette.track.rgb, half[half.size / 4])
        assertEquals(green, half[3 * half.size / 4])
        assertEquals(red, track(100)[half.size / 4])
        assertTrue(track(0).none { it ushr 24 == 0 })
        assertTrue(track(-1).any { it ushr 24 == 0 })

        assertEquals(green, track(0, showRemaining = true)[half.size / 4])
        assertEquals(green, track(10, showRemaining = true)[half.size / 2])
        val monochrome = track(50, colorMode = QuotaColorMode.MONOCHROME)
        assertEquals(palette.track.rgb, monochrome[monochrome.size / 4])
        assertEquals(
            palette.fill(QuotaUsageColors.MONOCHROME).rgb,
            monochrome[3 * monochrome.size / 4],
        )
        val low = track(95, showRemaining = true)
        assertEquals(palette.track.rgb, low[low.size / 2])
        assertEquals(red, low.last())
        val empty = track(100, showRemaining = true)
        assertTrue(empty.any { it ushr 24 != 0 })
        assertEquals(palette.track.rgb, empty[empty.size / 2])
        assertTrue(empty.none { it == red })
    }
}

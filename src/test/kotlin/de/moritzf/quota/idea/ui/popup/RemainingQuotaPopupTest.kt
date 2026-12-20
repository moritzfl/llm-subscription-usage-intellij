package de.moritzf.quota.idea.ui.popup

import com.intellij.ui.ColorUtil
import de.moritzf.quota.github.GitHubQuota
import de.moritzf.quota.github.GitHubUsageWindow
import de.moritzf.quota.idea.settings.QuotaColorMode
import de.moritzf.quota.idea.settings.QuotaSettingsState
import de.moritzf.quota.idea.ui.indicator.QuotaPalette
import de.moritzf.quota.idea.ui.indicator.QuotaUsageColors
import de.moritzf.quota.idea.ui.onFormEdt
import de.moritzf.quota.kimi.KimiQuota
import de.moritzf.quota.kimi.KimiUsageWindow
import de.moritzf.quota.minimax.MiniMaxQuota
import de.moritzf.quota.minimax.MiniMaxUsageWindow
import de.moritzf.quota.openai.OpenAiCodexQuota
import de.moritzf.quota.openai.OpenAiCredits
import de.moritzf.quota.openai.UsageWindow
import de.moritzf.quota.supergrok.SuperGrokProductUsage
import de.moritzf.quota.supergrok.SuperGrokQuota
import de.moritzf.quota.supergrok.SuperGrokUsageWindow
import de.moritzf.quota.zai.ZaiQuota
import de.moritzf.quota.zai.ZaiUsageWindow
import java.awt.Color
import java.awt.image.BufferedImage
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JProgressBar
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

class RemainingQuotaPopupTest {
    @Test
    fun popupPaintsTheSelectedColorsOnEachBackground() = onFormEdt {
        val settings = QuotaSettingsState()
        registerService(QuotaSettingsState::class.java, settings)
        val block = WindowBlockPanel()
        val host = JPanel().apply { add(block) }
        val bar = block.components.filterIsInstance<JProgressBar>().single()
        bar.size = bar.preferredSize
        val image = BufferedImage(bar.width, bar.height, BufferedImage.TYPE_INT_RGB)
        fun pixel(x: Int) = Color(image.getRGB(x, bar.height - 2))
        fun paint() {
            val g = image.createGraphics()
            try {
                g.color = host.background
                g.fillRect(0, 0, bar.width, bar.height)
                bar.paint(g)
            } finally {
                g.dispose()
            }
        }

        for ((used, color) in
            listOf(
                50 to QuotaUsageColors.GREEN,
                75 to QuotaUsageColors.ORANGE,
                95 to QuotaUsageColors.RED,
                100 to QuotaUsageColors.MONOCHROME,
            )) {
            settings.indicatorColorMode = QuotaColorMode.MONOCHROME
            settings.popupColorMode =
                if (used == 100) QuotaColorMode.MONOCHROME else QuotaColorMode.USAGE
            block.update("Quota", quotaPercentText(used), used)
            for (background in listOf(Color(0xEEEEEE), Color(0x2B2D30))) {
                host.background = background
                paint()
                val palette = QuotaPalette(host)
                val fill = pixel(bar.width / 4)
                assertEquals(palette.fill(color), fill)
                assertTrue(ColorUtil.getContrast(fill, background) >= 3)
                val end = pixel(bar.width - 4)
                if (used == 100) {
                    assertEquals(fill, end)
                } else {
                    assertEquals(palette.track, end)
                    assertTrue(ColorUtil.getContrast(fill, end) >= 3)
                }
            }
        }
    }

    @Test
    fun ideProgressModeMatchesSwingAndCanSwitchBackAtTheSamePercentage() = onFormEdt {
        val settings = QuotaSettingsState().apply { showRemainingQuota = true }
        registerService(QuotaSettingsState::class.java, settings)
        val block = WindowBlockPanel()
        val bar = block.components.filterIsInstance<JProgressBar>().single()
        val native =
            JProgressBar(0, 100).apply {
                isOpaque = false
                border = bar.border
                value = 25
            }
        fun pixels(component: JProgressBar): List<Int> {
            component.size = bar.preferredSize
            val image =
                BufferedImage(component.width, component.height, BufferedImage.TYPE_INT_ARGB)
            val graphics = image.createGraphics()
            try {
                component.paint(graphics)
            } finally {
                graphics.dispose()
            }
            return image.getRGB(0, 0, image.width, image.height, null, 0, image.width).toList()
        }
        fun update(mode: QuotaColorMode): List<Int> {
            settings.popupColorMode = mode
            block.update("Quota", quotaPercentText(75), 75)
            assertEquals(25, bar.accessibleContext.accessibleValue.currentAccessibleValue)
            return pixels(bar)
        }
        val colors = update(QuotaColorMode.USAGE)
        assertTrue(QuotaPalette(bar).fill(QuotaUsageColors.ORANGE).rgb in colors)
        assertEquals(pixels(native), update(QuotaColorMode.IDE_PROGRESS))
        assertEquals(colors, update(QuotaColorMode.USAGE))
    }

    @Test
    fun popupBarsCountDownWithRemainingSeverityAndPreserveUnknown() = onFormEdt {
        val settings = QuotaSettingsState().apply { showRemainingQuota = true }
        registerService(QuotaSettingsState::class.java, settings)
        val block = WindowBlockPanel()
        val progress = block.components.filterIsInstance<JProgressBar>().single()
        val labels = block.components.filterIsInstance<JLabel>()

        fun update(usedPercent: Int?) {
            block.update("Quota", quotaPercentText(usedPercent), usedPercent)
        }

        update(0)
        assertEquals(100, progress.value)
        assertEquals(QuotaUsageColors.GREEN.rgb, progress.foreground.rgb)
        assertEquals("100% remaining", labels[1].text)

        update(25)
        assertEquals(75, progress.value)
        assertEquals(QuotaUsageColors.GREEN.rgb, progress.foreground.rgb)
        assertEquals("75% remaining", labels[1].text)

        update(95)
        assertEquals(5, progress.value)
        assertEquals(QuotaUsageColors.RED.rgb, progress.foreground.rgb)
        assertEquals("5% remaining", labels[1].text)

        update(100)
        assertEquals(0, progress.value)
        assertEquals(QuotaUsageColors.RED.rgb, progress.foreground.rgb)
        progress.setSize(200, 7)
        val image = BufferedImage(200, 7, BufferedImage.TYPE_INT_ARGB)
        val graphics = image.createGraphics()
        try {
            progress.paint(graphics)
        } finally {
            graphics.dispose()
        }
        val pixels =
            (0 until image.height).flatMap { y ->
                (0 until image.width).map { x -> image.getRGB(x, y) }
            }
        assertTrue(pixels.any { it ushr 24 != 0 }, "empty quota keeps its track visible")
        val palette = QuotaPalette(progress)
        assertEquals(palette.track.rgb, image.getRGB(100, 4))
        val red = palette.fill(QuotaUsageColors.RED).rgb
        assertTrue(red !in pixels, "empty quota has no red bar")

        settings.popupColorMode = QuotaColorMode.MONOCHROME
        update(95)
        assertEquals(QuotaUsageColors.MONOCHROME.rgb, progress.foreground.rgb)
        update(25)
        assertEquals(QuotaUsageColors.MONOCHROME.rgb, progress.foreground.rgb)

        update(null)
        assertFalse(progress.isVisible)
        assertEquals("Usage unavailable", labels[1].text)
    }

    @Test
    fun breakdownSharesStayUsedBasedInRemainingMode() = onFormEdt {
        val settings = QuotaSettingsState().apply { showRemainingQuota = true }
        registerService(QuotaSettingsState::class.java, settings)
        val kimi = KimiPopupSection()
        kimi.update(
            KimiQuota(
                monthlyUsage = KimiUsageWindow(usagePercent = 40.0),
                monthlyCodeUsage = KimiUsageWindow(usagePercent = 25.0),
            ),
            null,
            true,
        )
        assertTrue(
            kimi.components
                .filterIsInstance<WindowBlockPanel>()
                .flatMap { it.components.filterIsInstance<JLabel>() }
                .any { it.text == "60% remaining (code 25% of used quota)" },
        )

        val superGrok = SuperGrokPopupSection()
        superGrok.update(
            SuperGrokQuota(
                creditUsage = SuperGrokUsageWindow(usagePercent = 100.0),
                productUsage =
                    listOf(
                        SuperGrokProductUsage("GrokChat", 60.0),
                        SuperGrokProductUsage("GrokBuild", 40.0),
                    ),
            ),
            null,
            true,
        )
        val tooltip =
            superGrok.components
                .filterIsInstance<WindowBlockPanel>()
                .first()
                .components
                .filterIsInstance<TruncatingPopupLabel>()
                .last()
                .detailTooltip
        assertTrue(tooltip!!.contains("Grok Chat: 60% of used credits"))
        assertTrue(tooltip.contains("Grok Build: 40% of used credits"))
    }

    @Test
    fun missingExtraBudgetUsageIsUnknownButExplicitZeroIsFullRemaining() = onFormEdt {
        val settings = QuotaSettingsState().apply { showRemainingQuota = true }
        registerService(QuotaSettingsState::class.java, settings)
        val gitHub = GitHubPopupSection()
        fun updateGitHub(used: Double?) {
            gitHub.update(
                GitHubQuota(
                    premiumInteractions =
                        GitHubUsageWindow(
                            usagePercent = 100.0,
                            overagePermitted = true,
                            overageUsed = used,
                            overageLimit = 100.0,
                        ),
                ),
                null,
                true,
            )
        }

        updateGitHub(null)
        val gitHubBudget = gitHub.components.filterIsInstance<WindowBlockPanel>().last()
        val gitHubProgress = gitHubBudget.components.filterIsInstance<JProgressBar>().single()
        assertFalse(gitHubProgress.isVisible)
        assertTrue(
            gitHubBudget.components.filterIsInstance<JLabel>().any { it.text == "100 total" },
        )

        updateGitHub(0.0)
        assertTrue(gitHubProgress.isVisible)
        assertEquals(100, gitHubProgress.value)
        assertEquals(QuotaUsageColors.GREEN.rgb, gitHubProgress.foreground.rgb)
        assertTrue(
            gitHubBudget.components.filterIsInstance<JLabel>().any { it.text == "0 of 100 used" },
        )

        val superGrok = SuperGrokPopupSection()
        fun updateSuperGrok(used: Long?) {
            superGrok.update(SuperGrokQuota(onDemandCap = 5000, onDemandUsed = used), null, true)
        }

        updateSuperGrok(null)
        val superGrokExtra = superGrok.components.filterIsInstance<WindowBlockPanel>().last()
        val superGrokProgress = superGrokExtra.components.filterIsInstance<JProgressBar>().single()
        assertFalse(superGrokProgress.isVisible)
        assertTrue(
            superGrokExtra.components.filterIsInstance<JLabel>().any { it.text == "\$50.00 total" },
        )

        updateSuperGrok(0)
        assertTrue(superGrokProgress.isVisible)
        assertEquals(100, superGrokProgress.value)
        assertEquals(QuotaUsageColors.GREEN.rgb, superGrokProgress.foreground.rgb)
        assertTrue(
            superGrokExtra.components.filterIsInstance<JLabel>().any {
                it.text == "\$0.00 of \$50.00 used"
            },
        )
    }

    @Test
    fun unreportedProviderWindowsKeepDetailsButHideRemainingBars() = onFormEdt {
        val settings = QuotaSettingsState().apply { showRemainingQuota = true }
        registerService(QuotaSettingsState::class.java, settings)
        val sections: List<ProviderPopupSection<*>> =
            listOf(
                KimiPopupSection().apply {
                    update(KimiQuota(totalUsage = KimiUsageWindow(reported = false)), null, true)
                },
                MiniMaxPopupSection().apply {
                    update(
                        MiniMaxQuota(sessionUsage = MiniMaxUsageWindow(reported = false)),
                        null,
                        true,
                    )
                },
                ZaiPopupSection().apply {
                    update(ZaiQuota(sessionUsage = ZaiUsageWindow(reported = false)), null, true)
                },
                GitHubPopupSection().apply {
                    update(GitHubQuota(chat = GitHubUsageWindow(reported = false)), null, true)
                },
                SuperGrokPopupSection().apply {
                    update(
                        SuperGrokQuota(
                            creditUsage =
                                SuperGrokUsageWindow(
                                    reported = false,
                                    resetsAt = Clock.System.now() + 2.days,
                                ),
                        ),
                        null,
                        true,
                    )
                },
            )

        sections.forEach { section ->
            val blocks =
                section.components.filterIsInstance<WindowBlockPanel>().filter { it.isVisible }
            assertTrue(blocks.isNotEmpty(), "No visible block for ${section::class.simpleName}")
            blocks.forEach { block ->
                assertFalse(block.components.filterIsInstance<JProgressBar>().single().isVisible)
                assertTrue(
                    block.components.filterIsInstance<JLabel>().any {
                        it.text?.startsWith("Usage unavailable") == true
                    },
                )
            }
        }
        val superGrokLabels =
            sections
                .last()
                .components
                .filterIsInstance<WindowBlockPanel>()
                .flatMap { it.components.filterIsInstance<JLabel>() }
                .map { it.text }
        assertTrue(superGrokLabels.any { it.contains("Usage unavailable - Resets in ") })
    }

    @Test
    fun unlimitedCreditsDoNotBecomeFullRemainingQuota() = onFormEdt {
        val settings = QuotaSettingsState().apply { showRemainingQuota = true }
        registerService(QuotaSettingsState::class.java, settings)
        val section = OpenAiPopupSection()

        section.update(OpenAiCodexQuota(credits = OpenAiCredits(unlimited = true)), null, true)

        val block = section.components.filterIsInstance<WindowBlockPanel>().single { it.isVisible }
        assertTrue(block.components.filterIsInstance<JLabel>().any { it.text == "Unlimited" })
        assertFalse(block.components.filterIsInstance<JProgressBar>().single().isVisible)
    }

    @Test
    fun providerPopupUsesRemainingTextAndBarValue() = onFormEdt {
        val settings = QuotaSettingsState().apply { showRemainingQuota = true }
        registerService(QuotaSettingsState::class.java, settings)
        val section = OpenAiPopupSection()

        section.update(OpenAiCodexQuota(primary = UsageWindow(usedPercent = 25.0)), null, true)

        val block = section.components.filterIsInstance<WindowBlockPanel>().single { it.isVisible }
        assertTrue(
            block.components.filterIsInstance<JLabel>().any { it.text == "75% remaining" },
        )
        assertEquals(75, block.components.filterIsInstance<JProgressBar>().single().value)
    }
}

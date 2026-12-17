package de.moritzf.quota.idea.ui.toolbar

import com.intellij.openapi.actionSystem.Presentation
import com.intellij.util.ui.JBUI
import de.moritzf.quota.idea.common.QuotaProvider
import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.common.QuotaUsageService
import de.moritzf.quota.idea.settings.QuotaDisplayMode
import de.moritzf.quota.idea.settings.QuotaSettingsState
import de.moritzf.quota.idea.settings.layoutHeadless
import de.moritzf.quota.idea.ui.indicator.CompactQuotaIcon
import de.moritzf.quota.idea.ui.indicator.QuotaIcons
import de.moritzf.quota.idea.ui.indicator.QuotaIndicatorComponent
import de.moritzf.quota.idea.ui.indicator.QuotaIndicatorLocation
import de.moritzf.quota.idea.ui.indicator.QuotaIndicatorSource
import de.moritzf.quota.idea.ui.indicator.QuotaUsageColors
import de.moritzf.quota.idea.ui.onFormEdt
import de.moritzf.quota.litellm.LiteLlmQuota
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import javax.swing.JLabel
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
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
            assertTrue(button.height >= JBUI.scale(28))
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
    fun trackFillsUpwardAndDistinguishesUnavailableFromZero() = onFormEdt {
        val label = JLabel()
        fun track(percent: Int): List<Int> {
            val icon = CompactQuotaIcon(QuotaIcons.OPENAI, label, percent)
            val image = BufferedImage(icon.iconWidth, icon.iconHeight, BufferedImage.TYPE_INT_ARGB)
            val graphics = image.createGraphics()
            try {
                icon.paintIcon(label, graphics, 0, 0)
            } finally {
                graphics.dispose()
            }
            return (0 until image.height).map { image.getRGB(image.width - JBUI.scale(3), it) }
        }
        val half = track(50)
        assertEquals(QuotaUsageColors.GRAY.rgb, half[half.size / 4])
        assertEquals(QuotaUsageColors.GREEN.rgb, half[3 * half.size / 4])
        assertEquals(QuotaUsageColors.RED.rgb, track(100)[half.size / 4])
        assertTrue(track(0).none { it ushr 24 == 0 })
        assertTrue(track(-1).any { it ushr 24 == 0 })
    }
}

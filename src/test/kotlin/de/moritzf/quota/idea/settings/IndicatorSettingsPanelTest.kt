package de.moritzf.quota.idea.settings

import com.intellij.openapi.util.IconLoader
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBCheckBox
import com.intellij.util.ui.JBUI
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.common.QuotaProviderRegistry
import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.ui.indicator.ProviderUiRegistry
import de.moritzf.quota.idea.ui.indicator.QuotaIndicatorLocation
import de.moritzf.quota.idea.ui.indicator.QuotaIndicatorSource
import de.moritzf.quota.idea.ui.indicator.QuotaPercentageBar
import de.moritzf.quota.idea.ui.indicator.scaleIconDown
import de.moritzf.quota.idea.ui.indicator.scaledCakeIcon
import de.moritzf.quota.idea.ui.onFormEdt
import de.moritzf.quota.idea.ui.writeUiSnapshot
import java.awt.Component
import java.awt.Container
import java.awt.GraphicsEnvironment
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import javax.swing.JComboBox
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JRadioButton
import javax.swing.JTabbedPane
import javax.swing.SwingUtilities
import javax.swing.Timer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class IndicatorSettingsPanelTest {
    @Test
    fun toolbarExplainsTheDisabledBarAndRestoresItWhenSwitchingBack() = onFormEdt {
        val state = QuotaSettingsState()
        state.addAccount(QuotaProviderType.GITHUB)
        state.setSource(QuotaIndicatorSource.OPEN_AI)
        state.setDisplayMode(QuotaDisplayMode.PERCENTAGE_BAR)
        val panel = IndicatorSettingsPanel {}
        panel.reset(state)
        val source = panel.source()
        assertEquals(QuotaIndicatorSource.OPEN_AI, source.selectedItem)
        assertEquals(
            listOf(QuotaIndicatorSource.LAST_USED, QuotaIndicatorSource.GITHUB),
            (0 until source.itemCount).map(source::getItemAt),
        )
        assertTrue(panel.shows(message("settings.indicator.fallback", "OpenAI", "GitHub Copilot")))

        panel.option(QuotaIndicatorLocation.MAIN_TOOLBAR).doClick(0)
        val bar = panel.option(QuotaDisplayMode.PERCENTAGE_BAR)
        assertFalse(bar.isEnabled)
        assertTrue(panel.shows(message("settings.indicator.bar.statusOnly")))
        assertTrue(panel.option(QuotaDisplayMode.ICON_ONLY).isSelected)
        val draft = state.state
        panel.applyTo(draft)
        assertEquals(QuotaIndicatorLocation.MAIN_TOOLBAR, draft.location())
        assertEquals(QuotaDisplayMode.ICON_ONLY, draft.displayMode())
        assertEquals(QuotaIndicatorSource.OPEN_AI, draft.source())
        panel.option(QuotaIndicatorLocation.STATUS_BAR).doClick(0)
        assertTrue(bar.isEnabled && bar.isSelected)
        assertFalse(panel.isModified(state))
    }

    @Test
    fun accountEditsUpdateTheChoicesAndKeepTheSelectedProviderAndStyleUntilApply() = onFormEdt {
        val state = QuotaSettingsState()
        state.setSource(QuotaIndicatorSource.LAST_USED)
        var openingAccounts = false
        val panel = IndicatorSettingsPanel { openingAccounts = true }
        panel.reset(state)
        val source = panel.source()
        assertFalse(source.isEnabled)
        assertTrue(panel.shows(message("settings.indicator.empty")))
        panel.component.descendants().filterIsInstance<ActionLink>().single().doClick(0)
        assertTrue(openingAccounts)

        val draft = state.state
        val api = draft.addAccount(QuotaProviderType.OPENAI_COMPATIBLE)
        draft.addAccount(QuotaProviderType.OPEN_AI)
        val work = draft.addAccount(QuotaProviderType.OPEN_AI).apply { name = "Work" }
        draft.setDefaultAccount(work.id)
        panel.updateAccounts(draft.accounts)
        assertTrue(source.isEnabled)
        assertEquals(
            listOf(QuotaIndicatorSource.LAST_USED, QuotaIndicatorSource.OPEN_AI),
            (0 until source.itemCount).map(source::getItemAt),
        )
        val lastUsed = message("settings.indicator.lastUsed.help", 0.5)
        assertTrue(panel.shows(lastUsed))
        assertEquals(lastUsed, source.accessibleContext.accessibleDescription)
        source.selectedItem = QuotaIndicatorSource.OPEN_AI
        assertTrue(panel.shows(message("settings.indicator.named", "OpenAI", "Work")))
        panel.option(QuotaDisplayMode.CAKE_DIAGRAM).doClick(0)
        assertTrue(panel.isModified(state))
        panel.updateAccounts(listOf(api))
        assertTrue(panel.shows(message("settings.indicator.apiOnly")))
        assertTrue(panel.option(QuotaDisplayMode.ICON_ONLY).isSelected)
        assertTrue(QuotaDisplayMode.entries.none { panel.option(it).isEnabled })
        assertFalse(source.isEnabled)
        panel.applyTo(draft)
        assertEquals(QuotaIndicatorSource.OPEN_AI, draft.source())
        assertEquals(QuotaDisplayMode.CAKE_DIAGRAM, draft.displayMode())
        assertEquals(QuotaIndicatorSource.LAST_USED, state.source())
        panel.updateAccounts(draft.accounts)
        assertEquals(QuotaIndicatorSource.OPEN_AI, source.selectedItem)
        assertTrue(panel.option(QuotaDisplayMode.CAKE_DIAGRAM).isSelected)
        panel.reset(state)
        assertFalse(panel.isModified(state))
    }

    @Test
    fun compactBarsKeepProviderChoicesAcrossAccountEditsAndApply() = onFormEdt {
        val state = QuotaSettingsState().apply { noStateLoaded() }
        state.addAccount(QuotaProviderType.GITHUB)
        state.addAccount(QuotaProviderType.OPENAI_COMPATIBLE)
        state.addAccount(QuotaProviderType.OPEN_AI)
        state.addAccount(QuotaProviderType.GITHUB)
        state.setSource(QuotaIndicatorSource.LAST_USED)
        val panel = IndicatorSettingsPanel {}
        panel.reset(state)
        val compact = panel.option(QuotaDisplayMode.COMPACT_BARS)
        compact.doClick(0)
        fun checks() =
            panel.component.descendants().filterIsInstance<JBCheckBox>().filter {
                it.text != message("settings.indicator.remaining") &&
                    it.text != message("settings.indicator.monochrome")
            }
        assertEquals(listOf("GitHub Copilot", "OpenAI"), checks().map { it.text })
        assertTrue(checks().all { it.isSelected })
        assertTrue(panel.component.descendants().none { it is JComboBox<*> })
        checks().first().doClick(0)
        panel.option(QuotaIndicatorLocation.MAIN_TOOLBAR).doClick(0)
        assertTrue(compact.isEnabled && compact.isSelected)
        assertTrue(checks().isEmpty())
        assertEquals(QuotaIndicatorSource.LAST_USED, panel.source().selectedItem)
        assertTrue(panel.shows(message("settings.indicator.lastUsed.help", 0.5)))
        panel.source().selectedItem = QuotaIndicatorSource.GITHUB
        val toolbar = state.state
        panel.applyTo(toolbar)
        assertEquals(QuotaDisplayMode.COMPACT_BARS, toolbar.displayMode())
        assertEquals(QuotaIndicatorSource.GITHUB, toolbar.source())
        panel.option(QuotaIndicatorLocation.STATUS_BAR).doClick(0)
        assertTrue(compact.isSelected)
        panel.updateAccounts(state.accounts.reversed())
        assertEquals(listOf("OpenAI"), checks().filter { it.isSelected }.map { it.text })
        val draft = state.state
        panel.applyTo(draft)
        assertTrue(QuotaProviderType.GITHUB.id in state.compactIndicatorProviders)
        assertTrue(panel.isModified(state))
        QuotaSettingsDraft.from(draft).applyTo(state)
        val reloaded = QuotaSettingsState().apply { loadState(state.state) }
        panel.reset(reloaded)
        assertTrue(compact.isSelected)
        assertEquals(listOf(false, true), checks().map { it.isSelected })
        assertFalse(panel.isModified(state))
        checks().last().doClick(0)
        assertTrue(panel.isModified(state))
        assertTrue(panel.shows(message("settings.indicator.compact.empty")))
    }

    @Test
    fun remainingAndMonochromeTogglesUpdatePreviewAndSurviveApplyAndReset() = onFormEdt {
        val state = QuotaSettingsState()
        val panel = IndicatorSettingsPanel {}
        panel.reset(state)
        val toggle =
            panel.component.descendants().filterIsInstance<JBCheckBox>().single {
                it.text == message("settings.indicator.remaining")
            }
        val monochromeToggle =
            panel.component.descendants().filterIsInstance<JBCheckBox>().single {
                it.text == message("settings.indicator.monochrome")
            }
        val styles =
            panel.component.descendants().filterIsInstance<IndicatorStyleChoices>().single()
        val bar = styles.descendants().filterIsInstance<QuotaPercentageBar>().single()
        val text = bar.descendants().filterIsInstance<JLabel>().single { it.icon == null }
        val cakeCard = styles.getComponent(QuotaDisplayMode.CAKE_DIAGRAM.ordinal) as Container
        val cake = cakeCard.descendants().filterIsInstance<JLabel>().single { it.icon != null }
        fun pixels(icon: javax.swing.Icon): List<Int> {
            val image = BufferedImage(icon.iconWidth, icon.iconHeight, BufferedImage.TYPE_INT_ARGB)
            val graphics = image.createGraphics()
            try {
                icon.paintIcon(cake, graphics, 0, 0)
            } finally {
                graphics.dispose()
            }
            return (0 until image.height).flatMap { y ->
                (0 until image.width).map { x -> image.getRGB(x, y) }
            }
        }

        assertFalse(toggle.isSelected)
        assertFalse(monochromeToggle.isSelected)
        assertEquals(message("settings.indicator.bar.sample", 40), text.text)
        assertEquals(pixels(scaledCakeIcon(40, cake, usedPercent = 40)), pixels(cake.icon))

        toggle.doClick(0)
        assertTrue(panel.isModified(state))
        assertEquals(message("settings.indicator.bar.sample", 60), text.text)
        assertEquals(pixels(scaledCakeIcon(60, cake, usedPercent = 40)), pixels(cake.icon))

        monochromeToggle.doClick(0)
        assertEquals(pixels(scaledCakeIcon(60, cake)), pixels(cake.icon))
        val draft = state.state
        panel.applyTo(draft)
        assertTrue(draft.showRemainingQuota)
        assertTrue(draft.monochromeQuotaDisplay)
        assertFalse(state.showRemainingQuota)
        assertFalse(state.monochromeQuotaDisplay)
        QuotaSettingsDraft.from(draft).applyTo(state)
        val reloaded = QuotaSettingsState().apply { loadState(state.state) }
        assertTrue(reloaded.showRemainingQuota)
        assertTrue(reloaded.monochromeQuotaDisplay)

        panel.reset(reloaded)
        assertTrue(toggle.isSelected)
        assertTrue(monochromeToggle.isSelected)
        assertFalse(panel.isModified(reloaded))
        monochromeToggle.doClick(0)
        assertTrue(panel.isModified(reloaded))
        assertEquals(pixels(scaledCakeIcon(60, cake, usedPercent = 40)), pixels(cake.icon))
        panel.reset(reloaded)
        assertTrue(monochromeToggle.isSelected)
        toggle.doClick(0)
        assertTrue(panel.isModified(reloaded))
        panel.reset(reloaded)
        assertTrue(toggle.isSelected)
        panel.dispose()
    }

    @Test
    fun animationCyclesOnlyWhileTheQuotaPreviewsAreShowing() = onFormEdt {
        val timer = Timer(150, null)
        val styles = IndicatorStyleChoices(timer) { error("Animation changed the selected style") }
        fun configure(apiOnly: Boolean) =
            styles.showSelection(
                QuotaIndicatorLocation.STATUS_BAR,
                QuotaDisplayMode.ICON_ONLY,
                apiOnly,
            )
        configure(false)
        styles.showSource(null)
        styles.showMonochromeQuota(true)
        val bar = styles.descendants().filterIsInstance<QuotaPercentageBar>().single()
        val badge = bar.descendants().filterIsInstance<JLabel>().single { it.icon != null }
        val initial = badge.icon
        val cakeCard = styles.getComponent(QuotaDisplayMode.CAKE_DIAGRAM.ordinal) as Container
        val cake = cakeCard.descendants().filterIsInstance<JLabel>().single { it.icon != null }
        val tabs =
            JTabbedPane().apply {
                addTab("Accounts", JPanel())
                addTab("Indicator", styles)
            }
        tabs.addNotify()
        try {
            assertFalse(timer.isRunning)
            tabs.selectedComponent = styles
            assertTrue(timer.isRunning)
            // Drive the Swing timer on the EDT without waiting for an entire animation cycle.
            val tick = timer.actionListeners.single()
            val label = bar.descendants().filterIsInstance<JLabel>().single { it.icon == null }
            val frames =
                (0..100).associate {
                    tick.actionPerformed(null)
                    label.text to cake.icon
                }
            assertEquals(101, frames.size)
            for (percent in listOf(0, 50, 100)) {
                assertEquals(
                    scaledCakeIcon(percent, cake),
                    frames[message("settings.indicator.bar.sample", percent)],
                )
            }
            assertSame(initial, badge.icon)
            tabs.selectedIndex = 0
            assertFalse(timer.isRunning)
            tabs.selectedComponent = styles
            assertTrue(timer.isRunning)
            configure(true)
            assertFalse(timer.isRunning)
            configure(false)
            assertTrue(timer.isRunning)
            tabs.removeNotify()
            assertFalse(timer.isRunning)
            tabs.addNotify()
            assertTrue(timer.isRunning)
            styles.dispose()
            assertFalse(timer.isRunning)
        } finally {
            tabs.removeNotify()
        }
    }

    @Test
    fun previewsAreClickableAndStayVisibleAsThePaneNarrows() = onFormEdt {
        IconLoader.activate()
        try {
            val state = QuotaSettingsState()
            state.addAccount(QuotaProviderType.OPEN_AI)
            state.addAccount(QuotaProviderType.GITHUB)
            state.addAccount(QuotaProviderType.CLAUDE)
            state.addAccount(QuotaProviderType.JETBRAINS)
            state.setSource(QuotaIndicatorSource.LAST_USED)
            val panel = IndicatorSettingsPanel {}
            panel.reset(state)
            val tab = verticalScrollPane(panel.component)
            val cards =
                panel.component
                    .descendants()
                    .filterIsInstance<IndicatorStyleChoices>()
                    .single()
                    .components
                    .filterIsInstance<Container>()
            val bar = panel.component.descendants().filterIsInstance<QuotaPercentageBar>().single()
            val badge = bar.descendants().filterIsInstance<JLabel>().single { it.icon != null }
            val size = JBUI.scale(13)
            fun icon(type: QuotaProviderType) =
                scaleIconDown(ProviderUiRegistry.forType(type).icon, badge, size, size)
            val sample = badge.icon
            assertTrue(QuotaProviderRegistry.defaultProviderOrder().any { icon(it) == sample })
            val source = panel.source()
            source.selectedItem = QuotaIndicatorSource.GITHUB
            assertEquals(icon(QuotaProviderType.GITHUB), badge.icon)
            source.selectedItem = QuotaIndicatorSource.CLAUDE
            assertEquals(icon(QuotaProviderType.CLAUDE), badge.icon)
            source.selectedItem = QuotaIndicatorSource.LAST_USED
            panel.updateAccounts(state.accounts)
            assertEquals(sample, badge.icon)
            assertFalse(panel.isModified(state))
            tab.setSize(846, 570)
            layoutHeadless(tab)
            val target =
                generateSequence<Component>(bar) { it.parent }
                    .first { it.mouseListeners.isNotEmpty() }
            val point = SwingUtilities.convertPoint(bar, bar.width / 2, bar.height / 2, target)
            target.dispatchEvent(
                MouseEvent(
                    target,
                    MouseEvent.MOUSE_CLICKED,
                    0,
                    0,
                    point.x,
                    point.y,
                    1,
                    false,
                    MouseEvent.BUTTON1,
                ),
            )
            assertTrue(panel.option(QuotaDisplayMode.PERCENTAGE_BAR).isSelected)

            val manage = panel.component.descendants().filterIsInstance<ActionLink>().single()
            for ((width, name) in
                listOf(
                    846 to "indicator-settings",
                    430 to "indicator-settings-narrow",
                    280 to "indicator-settings-small",
                )) {
                tab.setSize(width, 570)
                layoutHeadless(tab)
                tab.writeUiSnapshot(name)
                assertFalse(tab.horizontalScrollBar.isVisible)
                assertTrue(source.width >= source.preferredSize.width)
                assertTrue(manage.x + manage.width <= manage.parent.width)
                assertTrue(manage.y + manage.height <= manage.parent.height)
                val rows =
                    when (width) {
                        846 -> 1
                        430 -> 2
                        else -> 4
                    }
                assertEquals(rows, cards.map { it.y }.distinct().size)
                for (card in cards) {
                    assertTrue(card.isVisible && card.height >= card.preferredSize.height)
                    assertTrue(card.width >= card.preferredSize.width)
                    val samples =
                        card.descendants().filterIsInstance<JLabel>().filter { it.icon != null }
                    assertTrue(samples.isNotEmpty())
                    assertTrue(samples.all { it.isVisible && it.width > 1 && it.height > 1 })
                }
                assertTrue(bar.width >= bar.preferredSize.width)
                assertTrue(bar.height >= bar.preferredSize.height)
            }
            panel.option(QuotaDisplayMode.COMPACT_BARS).doClick(0)
            tab.setSize(760, 450)
            layoutHeadless(tab)
            tab.writeUiSnapshot("indicator-settings-compact")
            assertFalse(tab.horizontalScrollBar.isVisible)
            panel.option(QuotaIndicatorLocation.MAIN_TOOLBAR).doClick(0)
            source.selectedItem = QuotaIndicatorSource.GITHUB
            tab.setSize(584, 465)
            layoutHeadless(tab)
            tab.writeUiSnapshot("indicator-settings-toolbar")
            assertTrue(bar.isVisible && bar.width >= bar.preferredSize.width)
        } finally {
            if (GraphicsEnvironment.isHeadless()) IconLoader.deactivate()
        }
    }

    private fun IndicatorSettingsPanel.source() =
        component.descendants().filterIsInstance<JComboBox<*>>().single()

    private fun IndicatorSettingsPanel.option(value: Any) =
        component.descendants().filterIsInstance<JRadioButton>().single {
            it.text == value.toString()
        }

    private fun IndicatorSettingsPanel.shows(text: String) =
        component.descendants().filterIsInstance<JLabel>().any {
            it.isVisible && it.text.orEmpty().contains(text)
        }
}

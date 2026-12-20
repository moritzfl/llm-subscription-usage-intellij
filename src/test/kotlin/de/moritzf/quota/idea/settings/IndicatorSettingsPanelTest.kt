package de.moritzf.quota.idea.settings

import com.intellij.openapi.util.IconLoader
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBCheckBox
import com.intellij.util.ui.JBUI
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.common.QuotaProviderRegistry
import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.ui.indicator.PopupQuotaBar
import de.moritzf.quota.idea.ui.indicator.ProviderUiRegistry
import de.moritzf.quota.idea.ui.indicator.QuotaIndicatorLocation
import de.moritzf.quota.idea.ui.indicator.QuotaIndicatorSource
import de.moritzf.quota.idea.ui.indicator.QuotaPercentageBar
import de.moritzf.quota.idea.ui.indicator.QuotaUsageColors
import de.moritzf.quota.idea.ui.indicator.scaleIconDown
import de.moritzf.quota.idea.ui.indicator.scaledCakeIcon
import de.moritzf.quota.idea.ui.onFormEdt
import de.moritzf.quota.idea.ui.popup.POPUP_WIDTH
import de.moritzf.quota.idea.ui.popup.QuotaPopupPreview
import de.moritzf.quota.idea.ui.writeUiSnapshot
import java.awt.Component
import java.awt.Container
import java.awt.GraphicsEnvironment
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import javax.swing.JComboBox
import javax.swing.JEditorPane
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
        fun checks() = panel.component.descendants().filterIsInstance<JBCheckBox>()
        assertEquals(listOf("GitHub Copilot", "OpenAI"), checks().map { it.text })
        assertTrue(checks().all { it.isSelected })
        assertTrue(
            panel.component.descendants().filterIsInstance<JComboBox<*>>().none {
                it.selectedItem is QuotaIndicatorSource
            },
        )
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
    fun quotaAndColorChoicesPreviewIndependentlyAndSurviveApplyAndReset() = onFormEdt {
        val state = QuotaSettingsState()
        val panel = IndicatorSettingsPanel {}
        panel.reset(state)
        fun selector(label: String) =
            panel.component
                .descendants()
                .filterIsInstance<JLabel>()
                .single { it.text == label }
                .labelFor as JComboBox<*>
        val quota = selector(message("settings.indicator.show"))
        val indicatorColor = selector(message("settings.indicator.color"))
        val popupColor = selector(message("settings.indicator.popupColor"))
        val preview = panel.component.descendants().filterIsInstance<QuotaPopupPreview>().single()
        assertTrue(preview.border != null && preview.insets.left > 0)
        val (popup, weekly) = preview.descendants().filterIsInstance<PopupQuotaBar>()
        val provider = preview.descendants().filterIsInstance<JLabel>().single { it.icon != null }
        assertEquals(message("settings.indicator.sampleProvider"), provider.text)
        assertTrue(panel.shows("5h limit"))
        assertTrue(panel.shows("Weekly limit"))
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

        assertEquals(message("settings.indicator.used"), quota.selectedItem)
        assertEquals(QuotaColorMode.USAGE, indicatorColor.selectedItem)
        assertEquals(QuotaColorMode.USAGE, popupColor.selectedItem)
        assertEquals(75, popup.value)
        assertEquals(32, weekly.value)
        assertTrue(panel.shows("75% used - Resets in 2h 9m"))
        assertTrue(panel.shows("32% used - Resets in 4d 2h"))
        assertEquals(QuotaUsageColors.ORANGE.rgb, popup.foreground.rgb)
        assertEquals(QuotaUsageColors.GREEN.rgb, weekly.foreground.rgb)
        assertEquals(message("settings.indicator.bar.sample", 40), text.text)
        assertEquals(pixels(scaledCakeIcon(40, cake, usedPercent = 40)), pixels(cake.icon))

        popupColor.selectedItem = QuotaColorMode.MONOCHROME
        assertTrue(panel.isModified(state))
        assertEquals(QuotaUsageColors.MONOCHROME.rgb, popup.foreground.rgb)
        assertEquals(QuotaUsageColors.MONOCHROME.rgb, weekly.foreground.rgb)
        assertEquals(pixels(scaledCakeIcon(40, cake, usedPercent = 40)), pixels(cake.icon))
        panel.reset(state)
        assertFalse(panel.isModified(state))
        quota.selectedItem = message("settings.indicator.remaining")
        assertEquals(25, popup.value)
        assertEquals(68, weekly.value)
        assertTrue(panel.shows("25% remaining - Resets in 2h 9m"))
        assertTrue(panel.shows("68% remaining - Resets in 4d 2h"))
        assertEquals(QuotaUsageColors.ORANGE.rgb, popup.foreground.rgb)
        assertTrue(panel.isModified(state))
        assertEquals(message("settings.indicator.bar.sample", 60), text.text)
        assertEquals(pixels(scaledCakeIcon(60, cake, usedPercent = 40)), pixels(cake.icon))

        indicatorColor.selectedItem = QuotaColorMode.MONOCHROME
        assertEquals(pixels(scaledCakeIcon(60, cake)), pixels(cake.icon))
        assertEquals(QuotaUsageColors.ORANGE.rgb, popup.foreground.rgb)
        popupColor.selectedItem = QuotaColorMode.IDE_PROGRESS
        val draft = state.state
        panel.applyTo(draft)
        assertTrue(draft.showRemainingQuota)
        assertEquals(QuotaColorMode.MONOCHROME, draft.indicatorColorMode)
        assertEquals(QuotaColorMode.IDE_PROGRESS, draft.popupColorMode)
        assertFalse(state.showRemainingQuota)
        assertEquals(QuotaColorMode.USAGE, state.indicatorColorMode)
        assertEquals(QuotaColorMode.USAGE, state.popupColorMode)
        QuotaSettingsDraft.from(draft).applyTo(state)
        val reloaded = QuotaSettingsState().apply { loadState(state.state) }
        assertTrue(reloaded.showRemainingQuota)
        assertEquals(QuotaColorMode.MONOCHROME, reloaded.indicatorColorMode)
        assertEquals(QuotaColorMode.IDE_PROGRESS, reloaded.popupColorMode)

        panel.reset(reloaded)
        assertEquals(message("settings.indicator.remaining"), quota.selectedItem)
        assertEquals(QuotaColorMode.MONOCHROME, indicatorColor.selectedItem)
        assertEquals(QuotaColorMode.IDE_PROGRESS, popupColor.selectedItem)
        assertFalse(panel.isModified(reloaded))
        indicatorColor.selectedItem = QuotaColorMode.USAGE
        assertTrue(panel.isModified(reloaded))
        assertEquals(pixels(scaledCakeIcon(60, cake, usedPercent = 40)), pixels(cake.icon))
        panel.reset(reloaded)
        assertEquals(QuotaColorMode.MONOCHROME, indicatorColor.selectedItem)
        quota.selectedIndex = 0
        assertTrue(panel.isModified(reloaded))
        panel.reset(reloaded)
        assertEquals(message("settings.indicator.remaining"), quota.selectedItem)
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
        styles.showQuota(remaining = false, colors = QuotaColorMode.MONOCHROME)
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
            val preview =
                panel.component.descendants().filterIsInstance<QuotaPopupPreview>().single()
            val displayControls =
                panel.component.descendants().filter {
                    it is JEditorPane || (it is JComboBox<*> && it !== source)
                }
            fun Component.formBounds() =
                SwingUtilities.convertRectangle(parent, bounds, panel.component)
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
                val bounds = preview.formBounds()
                assertEquals(cards.first().parent.formBounds().x, bounds.x)
                assertTrue(bounds.width in 1..JBUI.scale(POPUP_WIDTH))
                assertTrue(
                    bounds.x >= 0 && bounds.maxX <= panel.component.width,
                    "Popup $bounds must fit the ${panel.component.width} px form at $width px",
                )
                assertTrue(bounds.height >= preview.preferredSize.height)
                val gap = JBUI.scale(6)
                assertTrue(
                    bounds.y >= displayControls.maxOf { it.formBounds().maxY } + gap,
                    "Popup must leave space below the selectors and wrapped help at $width px",
                )
                assertTrue(bounds.maxY + gap <= source.formBounds().y)
                for (track in preview.descendants().filterIsInstance<PopupQuotaBar>()) {
                    val area = SwingUtilities.convertRectangle(track.parent, track.bounds, preview)
                    assertTrue(area.width > 0 && area.height > 0)
                    assertTrue(
                        area.x >= preview.insets.left &&
                            area.maxX <= preview.width - preview.insets.right,
                    )
                    assertTrue(area.maxY <= preview.height - preview.insets.bottom)
                }
                assertTrue(source.width >= source.preferredSize.width)
                assertTrue(manage.x + manage.width <= manage.parent.width)
                assertTrue(manage.y + manage.height <= manage.parent.height)
                for (field in panel.component.descendants().filterIsInstance<JComboBox<*>>()) {
                    assertTrue(field.width >= field.preferredSize.width)
                    assertTrue(field.x + field.width <= field.parent.width)
                    assertTrue(field.y + field.height <= field.parent.height)
                }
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
        component.descendants().filterIsInstance<JComboBox<*>>().single {
            it.selectedItem is QuotaIndicatorSource
        }

    private fun IndicatorSettingsPanel.option(value: Any) =
        component.descendants().filterIsInstance<JRadioButton>().single {
            it.text == value.toString()
        }

    private fun IndicatorSettingsPanel.shows(text: String) =
        component.descendants().filterIsInstance<JLabel>().any {
            it.isVisible && it.text.orEmpty().contains(text)
        }
}

package de.moritzf.quota.idea.settings

import com.intellij.openapi.util.IconLoader
import com.intellij.ui.components.ActionLink
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.ui.indicator.QuotaIndicatorLocation
import de.moritzf.quota.idea.ui.indicator.QuotaIndicatorSource
import de.moritzf.quota.idea.ui.indicator.QuotaPercentageBar
import de.moritzf.quota.idea.ui.onFormEdt
import de.moritzf.quota.idea.ui.writeUiSnapshot
import java.awt.Component
import java.awt.Container
import java.awt.GraphicsEnvironment
import java.awt.event.ComponentEvent
import java.awt.event.MouseEvent
import javax.swing.JLabel
import javax.swing.JRadioButton
import javax.swing.JSlider
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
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
        val missing =
            panel.option(message("settings.indicator.unavailable", QuotaIndicatorSource.OPEN_AI))
        assertTrue(missing.isSelected)
        assertFalse(missing.isEnabled)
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
        assertFalse(panel.option(QuotaIndicatorSource.LAST_USED).isEnabled)
        assertTrue(panel.shows(message("settings.indicator.empty")))
        panel.component.descendants().filterIsInstance<ActionLink>().single().doClick(0)
        assertTrue(openingAccounts)

        val draft = state.state
        val api = draft.addAccount(QuotaProviderType.OPENAI_COMPATIBLE)
        draft.addAccount(QuotaProviderType.OPEN_AI)
        val work = draft.addAccount(QuotaProviderType.OPEN_AI).apply { name = "Work" }
        draft.setDefaultAccount(work.id)
        panel.updateAccounts(draft.accounts)
        panel.option(QuotaIndicatorSource.OPEN_AI).doClick(0)
        assertTrue(panel.shows(message("settings.indicator.named", "OpenAI", "Work")))
        panel.option(QuotaDisplayMode.CAKE_DIAGRAM).doClick(0)
        assertTrue(panel.isModified(state))
        panel.updateAccounts(listOf(api))
        assertTrue(panel.shows(message("settings.indicator.apiOnly")))
        assertTrue(panel.option(QuotaDisplayMode.ICON_ONLY).isSelected)
        assertTrue(QuotaDisplayMode.entries.none { panel.option(it).isEnabled })
        assertFalse(panel.component.descendants().filterIsInstance<JSlider>().single().isEnabled)
        assertFalse(panel.option(QuotaIndicatorSource.LAST_USED).isEnabled)
        panel.applyTo(draft)
        assertEquals(QuotaIndicatorSource.OPEN_AI, draft.source())
        assertEquals(QuotaDisplayMode.CAKE_DIAGRAM, draft.displayMode())
        assertEquals(QuotaIndicatorSource.LAST_USED, state.source())
        panel.updateAccounts(draft.accounts)
        assertTrue(panel.option(QuotaIndicatorSource.OPEN_AI).isSelected)
        assertTrue(panel.option(QuotaDisplayMode.CAKE_DIAGRAM).isSelected)
        panel.reset(state)
        assertFalse(panel.isModified(state))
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
            val slider = panel.component.descendants().filterIsInstance<JSlider>().single()
            val cake =
                cards
                    .single { panel.option(QuotaDisplayMode.CAKE_DIAGRAM) in it.descendants() }
                    .descendants()
                    .filterIsInstance<JLabel>()
                    .single { it.icon != null }
            val initialCake = cake.icon
            slider.value = 92
            assertNotSame(initialCake, cake.icon)
            assertTrue(panel.shows(message("settings.indicator.bar.sample", 92)))
            assertFalse(panel.isModified(state), "Sample usage is a preview, not a setting")
            slider.value = 40
            fun badge() =
                bar.descendants().filterIsInstance<JLabel>().single { it.icon != null }.icon
            val initial = badge()
            panel.option(QuotaIndicatorSource.GITHUB).doClick(0)
            assertNotSame(initial, badge())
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

            for ((width, name) in
                listOf(846 to "indicator-settings", 430 to "indicator-settings-narrow")) {
                tab.setSize(width, 570)
                layoutHeadless(tab)
                // The native slider positions its thumb on resize, normally on the next EDT turn.
                slider.dispatchEvent(ComponentEvent(slider, ComponentEvent.COMPONENT_RESIZED))
                tab.writeUiSnapshot(name)
                assertFalse(tab.horizontalScrollBar.isVisible)
                assertEquals(if (width == 846) 1 else 3, cards.map { it.y }.distinct().size)
                for (card in cards) {
                    assertTrue(card.isVisible && card.height >= card.preferredSize.height)
                    assertTrue(card.width >= card.preferredSize.width)
                    val sample =
                        card.descendants().filterIsInstance<JLabel>().single { it.icon != null }
                    assertTrue(sample.isVisible && sample.width > 1 && sample.height > 1)
                }
                assertTrue(bar.width >= bar.preferredSize.width)
                assertTrue(bar.height >= bar.preferredSize.height)
            }
            panel.option(QuotaIndicatorLocation.MAIN_TOOLBAR).doClick(0)
            slider.value = 92
            tab.setSize(584, 465)
            layoutHeadless(tab)
            slider.dispatchEvent(ComponentEvent(slider, ComponentEvent.COMPONENT_RESIZED))
            tab.writeUiSnapshot("indicator-settings-toolbar")
            assertTrue(bar.isVisible && bar.width >= bar.preferredSize.width)
        } finally {
            if (GraphicsEnvironment.isHeadless()) IconLoader.deactivate()
        }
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

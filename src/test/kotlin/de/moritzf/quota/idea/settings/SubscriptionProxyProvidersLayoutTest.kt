package de.moritzf.quota.idea.settings

import com.intellij.ui.components.JBCheckBox
import de.moritzf.quota.idea.ui.onFormEdt
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SubscriptionProxyProvidersLayoutTest {
    @Test
    fun providerCheckboxesUseAvailableWidthAndWrapWhenNeeded() = onFormEdt {
        val panel = SubscriptionProxySettingsPanel()
        val names =
            QuotaSettingsState.SUBSCRIPTION_PROXY_SUPPORTED_PROVIDERS.map { it.displayName }.toSet()
        val boxes = panel.descendants().filterIsInstance<JBCheckBox>().filter { it.text in names }
        assertEquals(names.size, boxes.size)

        fun rowCount(width: Int): Int {
            panel.setSize(width, 2_000)
            layoutHeadless(panel)
            return boxes.map { SwingUtilities.convertPoint(it, 0, 0, panel).y }.distinct().size
        }

        val narrowRows = rowCount(320)
        val wideRows = rowCount(2_000)
        assertTrue(narrowRows > 1, "Narrow provider list must wrap")
        assertTrue(wideRows < narrowRows, "Wider pane must fit provider checkboxes in fewer rows")
    }

    @Test
    fun narrowProxyTabWrapsInsteadOfScrollingSideways() = onFormEdt {
        val panel = SubscriptionProxySettingsPanel()
        val tab = verticalScrollPane(panel)
        tab.setSize(520, 3_000)
        layoutHeadless(tab)

        assertFalse(tab.horizontalScrollBar.isVisible, "Proxy tab must not scroll sideways")
        val viewport = tab.viewport
        val clipped =
            panel
                .descendants()
                .filter { it.width > 0 && (it as java.awt.Container).componentCount == 0 }
                .filter {
                    generateSequence(it) { c -> c.parent }
                        .takeWhile { c -> c !== panel }
                        .all { c -> c.isVisible }
                }
                .filter {
                    SwingUtilities.convertPoint(it, it.width, 0, viewport).x > viewport.width
                }
                .map { "${it.javaClass.simpleName}(${(it as? javax.swing.JLabel)?.text})" }
                .toList()
        assertTrue(clipped.isEmpty(), "Clipped at the right edge: $clipped")
    }
}

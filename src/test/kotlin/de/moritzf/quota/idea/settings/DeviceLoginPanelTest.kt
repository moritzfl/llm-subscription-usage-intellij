package de.moritzf.quota.idea.settings

import de.moritzf.quota.idea.auth.DeviceLoginPrompt
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.ui.writeUiSnapshot
import javax.swing.JTextField
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DeviceLoginPanelTest {
    @Test
    fun longUrlFitsAndChangingThePromptClearsTheOldCode() = SwingUtilities.invokeAndWait {
        val panel = DeviceLoginPanel()
        val ui = panel.component
        val fields = ui.descendants().filterIsInstance<JTextField>()
        val buttons = ui.descendants().filterIsInstance<CopyButton>()
        val copyCode = buttons.single { it.text == message("settings.login.copyCode") }
        val url = "https://example.test/authorize?session=" + "a".repeat(300)
        assertFalse(ui.isVisible)
        panel.show(DeviceLoginPrompt(url, "ABCD-EFGH", Long.MAX_VALUE))
        ui.setSize(340, 300)
        layoutHeadless(ui)
        ui.writeUiSnapshot("device-login")
        assertTrue(ui.isVisible)
        assertEquals(listOf(url, "ABCD-EFGH"), fields.map { it.text })
        assertTrue(fields.all { !it.isEditable && it.caretPosition == 0 })
        assertTrue(buttons.all { it.isVisible && it.x + it.width <= ui.width })
        fields.first().selectAll()
        panel.show(url, "ABCD-EFGH")
        assertEquals(url, fields.first().selectedText, "Status refresh must preserve selection")
        panel.show("https://example.test/new", "")
        assertFalse(copyCode.isVisible)
        assertEquals("", fields.last().text)
        panel.show(null)
        assertFalse(ui.isVisible)
        assertTrue(fields.all { it.text.isEmpty() })
    }
}

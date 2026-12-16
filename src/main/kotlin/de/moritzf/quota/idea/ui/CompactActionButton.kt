package de.moritzf.quota.idea.ui

import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import java.awt.Cursor
import java.awt.Graphics
import java.awt.event.KeyEvent
import javax.swing.JButton
import javax.swing.KeyStroke

/** Button semantics for compact controls, without the padding of a dialog button. */
internal abstract class CompactActionButton(horizontalPadding: Int, verticalPadding: Int = 0) :
    JButton() {
    init {
        isOpaque = false
        isContentAreaFilled = false
        isDefaultCapable = false
        isFocusable = true
        isFocusPainted = false
        border = JBUI.Borders.empty(verticalPadding, horizontalPadding)
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        // Enter activates the focused control instead of the surrounding dialog's default button.
        registerKeyboardAction(
            { doClick(0) },
            KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0),
            WHEN_FOCUSED,
        )
    }

    override fun paintBorder(g: Graphics) {
        if (!isFocusOwner) return
        g.color = JBColor.namedColor("Component.focusColor", JBColor.BLUE)
        val arc = JBUI.scale(6)
        g.drawRoundRect(0, 0, width - 1, height - 1, arc, arc)
    }
}

package de.moritzf.quota.idea.settings

import com.intellij.icons.AllIcons
import com.intellij.openapi.ide.CopyPasteManager
import de.moritzf.quota.idea.common.QuotaBundle.message
import java.awt.Cursor
import javax.swing.JButton
import javax.swing.Timer

/** Read the current value only on click; feedback never resizes the surrounding row. */
internal class CopyButton(
    private val description: String,
    label: String? = description,
    private val value: () -> String?,
) : JButton(label, AllIcons.Actions.Copy) {
    private val reset = Timer(1_500) { resetFeedback() }.apply { isRepeats = false }

    init {
        if (label == null) {
            isOpaque = false
            isBorderPainted = false
            isContentAreaFilled = false
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        }
        resetFeedback()
        addActionListener {
            val text = value()?.takeIf(String::isNotBlank) ?: return@addActionListener
            CopyPasteManager.copyTextToClipboard(text)
            icon = AllIcons.Actions.Checked
            toolTipText = message("settings.copy.done")
            getAccessibleContext().accessibleName = toolTipText
            reset.restart()
        }
    }

    fun resetFeedback() {
        reset.stop()
        icon = AllIcons.Actions.Copy
        toolTipText = description
        getAccessibleContext().accessibleName = description
    }

    override fun removeNotify() {
        resetFeedback()
        super.removeNotify()
    }
}

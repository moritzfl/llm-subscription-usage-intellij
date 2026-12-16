package de.moritzf.quota.idea.settings

import com.intellij.icons.AllIcons
import com.intellij.ide.HelpTooltip
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.util.text.HtmlChunk
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import de.moritzf.quota.idea.ui.CompactActionButton
import de.moritzf.quota.idea.ui.QuotaUiUtil
import java.awt.BorderLayout
import javax.swing.JComponent
import javax.swing.JPanel

/** Hover for a hint or activate the button for a persistent explanation. */
internal class ExplainerWarningIcon : CompactActionButton(3, 3) {
    private val tooltip =
        HelpTooltip().setNeverHideOnTimeout(true).setLocation(HelpTooltip.Alignment.HELP_BUTTON)
    private var clickPopup: JBPopup? = null
    private var title = ""
    private var body = ""

    init {
        icon = AllIcons.General.Warning
        isVisible = false
        addActionListener { showNow() }
    }

    fun setExplainer(title: String, text: String?) {
        val nextBody = text?.trim().orEmpty()
        if (this.title == title && body == nextBody) return
        clickPopup?.cancel()
        this.title = title
        body = nextBody
        isVisible = body.isNotEmpty()
        parent?.revalidate()
        parent?.repaint()
        // The protected field is still null until the getter creates the context.
        getAccessibleContext().accessibleName = title
        getAccessibleContext().accessibleDescription = body
        if (body.isEmpty()) {
            HelpTooltip.dispose(this)
            return
        }
        tooltip.setPlainTextTitle(title)
        tooltip.setDescription(description(body))
        if (isDisplayable) installTooltip()
    }

    override fun addNotify() {
        super.addNotify()
        if (isVisible) installTooltip()
    }

    override fun removeNotify() {
        clickPopup?.cancel()
        HelpTooltip.dispose(this)
        super.removeNotify()
    }

    private fun installTooltip() {
        HelpTooltip.dispose(this)
        tooltip.installOn(this)
    }

    private fun showNow() {
        if (body.isEmpty() || !isShowing) return
        HelpTooltip.hide(this)
        clickPopup?.cancel()
        val panel = explainerPanel(title, body)
        clickPopup =
            JBPopupFactory.getInstance()
                .createComponentPopupBuilder(panel, panel)
                .setRequestFocus(false)
                .setCancelOnClickOutside(true)
                .createPopup()
                .also { it.showUnderneathOf(this) }
    }

    private fun description(text: String): HtmlChunk {
        val paragraphs =
            text
                .split("\n\n")
                .filter { it.isNotBlank() }
                .map { HtmlChunk.text(it).wrapWith(HtmlChunk.p()) }
        return HtmlChunk.fragment(*paragraphs.toTypedArray())
    }

    private fun explainerPanel(title: String, body: String): JComponent {
        val paragraphs =
            body
                .split("\n\n")
                .filter { it.isNotBlank() }
                .joinToString("") { "<p>${QuotaUiUtil.escapeHtml(it)}</p>" }
        return JPanel(BorderLayout()).apply {
            border = JBUI.Borders.empty(8, 10)
            add(
                JBLabel(
                    "<html><body style='width: 420px'><b>${QuotaUiUtil.escapeHtml(title)}</b>$paragraphs</body></html>",
                ),
            )
        }
    }
}

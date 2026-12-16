package de.moritzf.quota.idea.settings

import com.intellij.ui.DocumentAdapter
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.Panel
import com.intellij.util.ui.UIUtil
import de.moritzf.quota.idea.common.QuotaBundle.message
import javax.swing.event.DocumentEvent

/** Leave partial input intact while typing. The hint and Apply use the same bounds. */
internal class ProxyNumberField(
    val label: String,
    private val range: IntRange,
    initial: Int,
) : JBTextField(initial.toString(), 6) {
    val number: Int?
        get() = text.trim().toIntOrNull()?.takeIf { it in range }

    val hint = JBLabel()
    private val boundsText = "${range.first}–${range.last}"
    private val errorText = message("settings.proxy.number.error", label, boundsText)

    init {
        getAccessibleContext().accessibleName = label
        toolTipText = errorText
        document.addDocumentListener(
            object : DocumentAdapter() {
                override fun textChanged(e: DocumentEvent) = updateHint()
            },
        )
        updateHint()
    }

    private fun updateHint() {
        val valid = number != null
        hint.text = if (valid) boundsText else message("settings.proxy.number.hint", boundsText)
        hint.foreground =
            if (valid) UIUtil.getContextHelpForeground() else UIUtil.getErrorForeground()
        getAccessibleContext().accessibleDescription = hint.text
        putClientProperty("JComponent.outline", if (valid) null else "error")
    }

    fun requireNumber(): Int = number ?: settingsError(errorText, this)
}

internal fun Panel.numberRow(field: ProxyNumberField) {
    row(field.label) {
        cell(field)
        cell(field.hint)
    }
}

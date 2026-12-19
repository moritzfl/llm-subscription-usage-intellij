package de.moritzf.quota.idea.ui.settings

import com.intellij.icons.AllIcons
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import de.moritzf.quota.idea.common.ProviderCatalog
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.settings.ProviderAccount
import de.moritzf.quota.idea.settings.hasOnlyApiConnections
import de.moritzf.quota.idea.settings.nameError
import de.moritzf.quota.idea.settings.statusCell
import de.moritzf.quota.idea.settings.wrappingHtml
import java.awt.Dimension
import javax.swing.event.DocumentEvent

/** Edits the selected draft directly. Switching accounts never writes through to the next draft. */
internal class AccountHeader(
    private val accounts: () -> List<ProviderAccount>,
    private val onNameChanged: () -> Unit,
) {
    private var account: ProviderAccount? = null
    private val title = JBLabel().apply { font = JBFont.h3().asBold() }
    private val reason =
        JBLabel().apply {
            font = JBFont.small()
            minimumSize = Dimension(0, 0)
            putClientProperty("html.disable", true)
        }
    val nameField = JBTextField()
    private val nameProblem =
        JBLabel().apply {
            foreground = UIUtil.getErrorForeground()
            minimumSize = Dimension(0, 0)
        }
    private val showInPopup = JBCheckBox()

    val component = panel {
        row { cell(title) }
        row { cell(reason).align(AlignX.FILL).resizableColumn() }
        row(message("settings.account.name")) {
            cell(nameField).align(AlignX.FILL).resizableColumn()
        }
        row { statusCell(nameProblem) }
        row { cell(showInPopup) }
    }
        .apply {
            isVisible = false
            border = JBUI.Borders.emptyBottom(8)
        }

    init {
        nameField.document.addDocumentListener(
            object : DocumentAdapter() {
                override fun textChanged(e: DocumentEvent) {
                    val current = account ?: return
                    current.name = nameField.text
                    updateNameProblem(current)
                    onNameChanged()
                }
            },
        )
        showInPopup.addActionListener { account?.hiddenFromPopup = !showInPopup.isSelected }
    }

    fun bind(selected: ProviderAccount?) {
        val type = selected?.providerType()
        account = null
        component.isVisible = type != null
        if (type == null) return
        title.text = type.displayName
        title.icon = providerIcon(type, JBUI.scale(20), title)
        nameField.text = selected.name
        val quota = ProviderCatalog.get(type).capabilities.quota
        showInPopup.isVisible = quota || accounts().hasOnlyApiConnections()
        showInPopup.text =
            if (quota) message("settings.account.showInPopup")
            else message("settings.account.showConnection")
        showInPopup.isSelected = !selected.hiddenFromPopup
        account = selected
        updateNameProblem(selected)
    }

    private fun updateNameProblem(current: ProviderAccount) {
        val error = current.nameError(accounts())
        nameProblem.text = error?.let(::wrappingHtml)
        nameProblem.isVisible = error != null
        nameField.accessibleContext.accessibleDescription = error
    }

    fun updateStatus(status: ProviderListStatusSnapshot) {
        // A long upstream error must not push the scrollable connection form out of view.
        reason.icon =
            when (status.status) {
                ProviderListStatus.ERROR -> AllIcons.General.Error
                ProviderListStatus.WARNING -> AllIcons.General.Warning
                else -> null
            }
        reason.text = status.explanation
        reason.toolTipText = status.explanation
        reason.isVisible = reason.icon != null
    }
}

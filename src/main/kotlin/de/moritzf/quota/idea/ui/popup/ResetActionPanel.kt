package de.moritzf.quota.idea.ui.popup

import com.intellij.CommonBundle
import com.intellij.icons.AllIcons
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.ui.MessageDialogBuilder
import com.intellij.openapi.ui.Messages
import com.intellij.ui.components.ActionLink
import com.intellij.util.ui.JBUI
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.common.rethrowIfCancellation
import de.moritzf.quota.idea.ui.QuotaUiUtil
import java.awt.Component
import javax.swing.JComponent
import javax.swing.JLabel
import kotlin.time.Instant

/** Reuse the link across refreshes so keyboard focus stays on the same account. */
internal class ResetActionPanel(private val section: ProviderPopupSection<*>) : PopupFlowPanel(3) {
    private val summary = JLabel()
    private val restricted = createMutedLabel(message("quota.claude.reset.atLimitOnly"))
    private var activate: ((Component) -> Unit)? = null
    private val link =
        ActionLink(message("quota.reset.use")) { event ->
                val action = activate ?: return@ActionLink
                runOutsidePopup(event.source as JComponent, action)
            }
            .apply { icon = AllIcons.Actions.Restart }

    init {
        border = JBUI.Borders.emptyTop(5)
        add(summary)
        add(restricted)
    }

    fun clear() {
        isVisible = false
        activate = null
        remove(link)
    }

    fun showTokens(
        count: Int,
        action: String,
        expirations: List<Instant?>,
        consume: (accountId: String) -> Unit,
    ) {
        if (count <= 0) return clear()
        showResets(count, count, resetTokenTooltip(action, expirations, count)) { parent, title, id
            ->
            val confirmed =
                MessageDialogBuilder.yesNo(title, message("quota.reset.confirm", action))
                    .yesText(message("quota.reset.title"))
                    .noText(CommonBundle.getCancelButtonText())
                    .icon(AllIcons.Actions.Restart)
                    .ask(parent)
            if (confirmed)
                requestReset(parent, title) {
                    consume(id)
                    null
                }
        }
    }

    fun showResets(
        count: Int,
        ready: Int,
        tooltip: String,
        onUse: (parent: Component, title: String, accountId: String) -> Unit,
    ) {
        val account = section.accountLabel
        val id = section.accountId
        val title = message("quota.reset.dialog.title", account)
        summary.text =
            if (ready in 1 until count) message("quota.reset.availablePartial", count, ready)
            else message("quota.reset.available", count)
        summary.toolTipText = tooltip
        restricted.isVisible = ready == 0
        if (ready == 0) {
            restricted.detailTooltip = tooltip
            activate = null
            remove(link)
        } else {
            link.toolTipText = tooltip
            link.accessibleContext.accessibleName = message("quota.reset.action", account)
            activate = { parent ->
                if (id == null)
                    Messages.showErrorDialog(parent, message("quota.reset.unavailable"), title)
                else onUse(parent, title, id)
            }
            if (link.parent == null) add(link)
        }
        isVisible = true
    }
}

/** A provider can refuse a reset without throwing. Show that result after the popup has closed. */
internal fun requestReset(parent: Component, title: String, request: () -> String?) {
    val app = ApplicationManager.getApplication()
    app.executeOnPooledThread {
        try {
            val refusal = request()
            if (refusal != null)
                app.invokeLater { Messages.showInfoMessage(parent, refusal, title) }
        } catch (failure: Exception) {
            failure.rethrowIfCancellation()
            app.invokeLater {
                Messages.showErrorDialog(
                    parent,
                    failure.message ?: message("quota.reset.failed"),
                    title,
                )
            }
        }
    }
}

internal fun resetTokenTooltip(
    action: String,
    expirations: List<Instant?>,
    availableCount: Int = expirations.size,
): String = buildString {
    append("<html>")
    append(QuotaUiUtil.escapeHtml(action))
    repeat(maxOf(availableCount, expirations.size)) { index ->
        val expiry =
            QuotaUiUtil.formatExpiry(expirations.getOrNull(index))
                ?: message("quota.reset.expiryUnknown")
        append("<br>")
        append(QuotaUiUtil.escapeHtml(message("quota.reset.expiry", index + 1, expiry)))
    }
    append("</html>")
}

package de.moritzf.quota.idea.settings

import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import com.intellij.util.ui.components.BorderLayoutPanel
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.common.QuotaProvider
import de.moritzf.quota.idea.common.QuotaUsageService
import de.moritzf.quota.idea.ui.QuotaUiUtil
import de.moritzf.quota.shared.JsonSupport
import java.awt.Dimension
import java.awt.Font
import javax.swing.ScrollPaneConstants

/** One account's diagnostics, independent of whether the quota parser understood the response. */
internal class QuotaResponsePanel(title: String, onRefresh: () -> Unit) : BorderLayoutPanel() {
    private val viewer =
        object : JBTextArea() {
                // A compact JSON line must not set the form's minimum width.
                override fun getMinimumSize() = Dimension(0, super.getMinimumSize().height)

                override fun getPreferredSize() = Dimension(0, super.getPreferredSize().height)

                override fun getScrollableTracksViewportWidth() = true
            }
            .apply {
                isEditable = false
                lineWrap = true
                columns = 1
                font = Font(Font.MONOSPACED, Font.PLAIN, font.size)
                margin = JBUI.insets(6)
                accessibleContext.accessibleName = title
                text = message("settings.response.empty")
                caretPosition = 0
            }
    private val copy =
        CopyButton(message("settings.response.copy"), label = null) { viewer.text }
            .apply { isEnabled = false }
    private val refresh =
        QuotaRefreshButton(
            refresh = { QuotaUsageService.getInstance().refreshAsync(it, forceUpdate = true) },
            onCompleted = onRefresh,
        )
    private val applyNote =
        JBLabel().apply {
            font = JBFont.small()
            foreground = UIUtil.getContextHelpForeground()
            isVisible = false
        }
    private var displayed: String? = null

    init {
        isOpaque = false
        val actions =
            BorderLayoutPanel().apply {
                isOpaque = false
                addToLeft(refresh)
                addToRight(copy)
            }
        addToTop(
            BorderLayoutPanel().apply {
                isOpaque = false
                addToCenter(JBLabel(title).apply { labelFor = viewer })
                addToRight(actions)
                addToBottom(applyNote)
            },
        )
        // Grow with the dialog without making every tab as tall as the response.
        addToCenter(
            JBScrollPane(viewer).apply {
                preferredSize = JBUI.size(1, 140)
                minimumSize = JBUI.size(1, 80)
                border = JBUI.Borders.emptyTop(4)
                horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
            },
        )
    }

    fun reset() {
        updateRefreshTarget("", null)
        display(null)
    }

    fun updateRefreshTarget(savedId: String, note: String?) {
        refresh.accountId = savedId
        applyNote.text = note?.let(::wrappingHtml).orEmpty()
        applyNote.isVisible = note != null
    }

    fun showProvider(provider: QuotaProvider?) {
        val error = provider?.getLastError()?.takeIf(String::isNotBlank)
        val raw = provider?.getLastRawJson()
        if (error != null) {
            val before = provider.getRawJsonBeforeRateLimit()
            if (before != null) {
                val lastSuccess =
                    QuotaUiUtil.formatInstant(provider.getLastQuota()?.fetchedAt)?.let {
                        message("settings.quota.response.lastSuccess", it)
                    }
                display(rateLimitedResponseText(error, lastSuccess, raw, before))
                return
            }
            if (!raw.isNullOrBlank() && !provider.hasResponseForLastRefresh()) {
                display(
                    message("settings.quota.response.error", error) +
                        "\n\n" +
                        message("settings.quota.response.previous") +
                        "\n" +
                        JsonSupport.prettyResponse(raw),
                )
                return
            }
        }
        showResponse(raw, error)
    }

    /** Also used by an explicit LiteLLM budget check against unsaved connection details. */
    fun showResponse(raw: String?, error: String?) {
        display(
            listOfNotNull(
                    error?.takeIf(String::isNotBlank)?.let {
                        message("settings.quota.response.error", it)
                    },
                    raw?.takeIf(String::isNotBlank),
                )
                .joinToString("\n\n")
                .ifEmpty { null },
        )
    }

    private fun display(text: String?) {
        // Refresh broadcasts include unchanged accounts. Keep their selection and scroll position.
        if (text == displayed) return
        displayed = text
        copy.resetFeedback()
        copy.isEnabled = text != null
        viewer.text =
            if (text == null) message("settings.response.empty")
            else JsonSupport.prettyResponse(text)
        viewer.caretPosition = 0
    }
}

/** A rate limit with no response body leaves the preceding response in the provider cache. */
internal fun rateLimitedResponseText(
    error: String,
    lastSuccess: String?,
    rawJson: String?,
    beforeRateLimit: String,
): String =
    listOfNotNull(
            listOfNotNull(message("settings.quota.response.error", error), lastSuccess)
                .joinToString("\n"),
            rawJson
                ?.takeIf { it.isNotBlank() && it != beforeRateLimit }
                ?.let {
                    message("settings.quota.response.rateLimited") +
                        "\n" +
                        JsonSupport.prettyResponse(it)
                },
            message("settings.quota.response.beforeRateLimit") +
                "\n" +
                JsonSupport.prettyResponse(beforeRateLimit),
        )
        .joinToString("\n\n")

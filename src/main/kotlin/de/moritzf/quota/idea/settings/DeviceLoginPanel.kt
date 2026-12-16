package de.moritzf.quota.idea.settings

import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.Row
import com.intellij.ui.dsl.builder.panel
import de.moritzf.quota.idea.auth.DeviceLoginPrompt
import de.moritzf.quota.idea.common.QuotaBundle.message

/** Copyable instructions also work when the IDE cannot launch a browser. */
internal class DeviceLoginPanel {
    private val url = JBTextField(1).apply { isEditable = false }
    private val code = JBTextField(1).apply { isEditable = false }
    private val copyUrl = CopyButton(message("settings.login.copyUrl")) { url.text }
    private val copyCode = CopyButton(message("settings.login.copyCode")) { code.text }
    private lateinit var codeRow: Row

    val component = panel {
        row { text(message("settings.login.deviceInstructions")) }
        row(message("settings.login.url")) {
            cell(url).align(AlignX.FILL).resizableColumn()
            cell(copyUrl)
        }
        codeRow =
            row(message("settings.login.code")) {
                cell(code).align(AlignX.FILL).resizableColumn()
                cell(copyCode)
            }
    }
        .apply { isVisible = false }

    fun show(prompt: DeviceLoginPrompt?) = show(prompt?.verificationUrl, prompt?.userCode)

    fun show(verificationUrl: String?, userCode: String?) {
        val nextUrl = verificationUrl.orEmpty()
        val nextCode = userCode.orEmpty()
        if (url.text == nextUrl && code.text == nextCode) return
        copyUrl.resetFeedback()
        copyCode.resetFeedback()
        url.text = nextUrl
        url.caretPosition = 0
        code.text = nextCode
        code.caretPosition = 0
        codeRow.visible(nextCode.isNotBlank())
        component.isVisible = nextUrl.isNotBlank()
    }
}

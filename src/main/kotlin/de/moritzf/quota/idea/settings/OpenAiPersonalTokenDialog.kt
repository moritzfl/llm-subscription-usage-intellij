package de.moritzf.quota.idea.settings

import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.components.JBPasswordField
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import de.moritzf.quota.idea.auth.isCodexPersonalToken
import de.moritzf.quota.idea.common.QuotaBundle.message
import java.nio.CharBuffer
import javax.swing.JComponent

internal class OpenAiPersonalTokenDialog(parent: JComponent) : DialogWrapper(parent, true) {
    private val tokenField = JBPasswordField().apply { columns = 40 }

    init {
        title = message("settings.codex.token.title")
        setOKButtonText(message("settings.codex.token.connect"))
        init()
    }

    override fun createCenterPanel(): JComponent = panel {
        row { text(message("settings.codex.token.workspace")) }
        row {
            text(
                message("settings.codex.token.create", "https://chatgpt.com/admin/access-tokens"),
            )
        }
        row(message("settings.codex.token.label")) {
            cell(tokenField)
                .align(AlignX.FILL)
                .resizableColumn()
                .comment(message("settings.codex.token.help"))
        }
    }

    override fun getPreferredFocusedComponent(): JComponent = tokenField

    override fun doValidate(): ValidationInfo? = validateCodexToken(tokenField)

    fun takeToken(): String {
        val password = tokenField.password
        return try {
            String(password)
        } finally {
            password.fill('\u0000')
            tokenField.text = ""
        }
    }

    override fun doCancelAction() {
        tokenField.text = ""
        super.doCancelAction()
    }
}

internal fun validateCodexToken(field: JBPasswordField): ValidationInfo? {
    val password = field.password
    return try {
        val token = CharBuffer.wrap(password).trim()
        when {
            token.isEmpty() -> ValidationInfo(message("settings.codex.token.required"), field)
            !isCodexPersonalToken(token) ->
                ValidationInfo(message("settings.codex.token.invalid"), field)
            else -> null
        }
    } finally {
        password.fill('\u0000')
    }
}

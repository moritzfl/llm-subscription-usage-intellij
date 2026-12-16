package de.moritzf.quota.idea.settings

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPasswordField
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.RightGap
import com.intellij.ui.dsl.builder.panel
import de.moritzf.quota.claude.ClaudeQuota
import de.moritzf.quota.idea.auth.OAuthConnectionState
import de.moritzf.quota.idea.auth.QuotaAuthService
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.common.QuotaUsageService
import de.moritzf.quota.idea.ui.QuotaUiUtil
import de.moritzf.quota.shared.JsonSupport
import java.awt.Color
import javax.swing.JButton
import javax.swing.JComponent

/**
 * Claude settings tab.
 *
 * Anthropic has no device-code flow. Login is browser OAuth + paste of the authorization code shown
 * on the Claude callback page (same pattern as the Claude Code / OpenCode Anthropic auth plugins).
 */
internal class ClaudeSettingsPanel(
    private val modalityComponentProvider: () -> JComponent?,
    private val statusLabelDefaultForeground: Color? = null,
) : ProviderSettingsPanel() {
    private val statusLabel = JBLabel().apply { isVisible = false }
    private val loginButton = createActionLink(message("settings.login.logInWith", "Claude"))
    private val cancelLoginButton = createActionLink(message("settings.login.cancel"))
    private val logoutButton = createActionLink(message("settings.login.logOut"))
    private val copyUrlButton =
        CopyButton(message("settings.login.copyUrl")) { authUrl }.apply { isVisible = false }
    private val authCodeField =
        JBPasswordField().apply {
            columns = 40
            toolTipText = message("settings.claude.code.help")
        }
    private val submitCodeButton = JButton(message("settings.login.submitCode"))
    private val jsonViewer = createResponseViewer()
    private var authUrl: String? = null
    private var authStatusMessage: AuthStatusMessage? = null

    init {
        submitCodeButton.addActionListener { submitAuthCode() }
        authCodeField.addActionListener { if (submitCodeButton.isEnabled) submitAuthCode() }

        loginButton.addActionListener {
            val authService = QuotaAuthService.getInstance()
            val id = accountId()
            loginButton.isEnabled = false
            authCodeField.text = ""
            authStatusMessage =
                AuthStatusMessage(
                    message("settings.status.pasteCode"),
                    false,
                    AuthStatusKind.PENDING,
                )
            updateAuthUi()
            authService.startLoginFlow(
                accountId = id,
                type = QuotaProviderType.CLAUDE,
                callback = { result ->
                    ApplicationManager.getApplication()
                        .invokeLater(
                            {
                                if (result.success) QuotaUsageService.getInstance().refreshAsync(id)
                                if (boundAccountId != id) return@invokeLater
                                authStatusMessage =
                                    if (result.success) {
                                        authCodeField.text = ""
                                        AuthStatusMessage(
                                            message("settings.status.connected"),
                                            false,
                                            AuthStatusKind.CONNECTED,
                                        )
                                    } else {
                                        AuthStatusMessage(
                                            result.message
                                                ?: message("settings.status.loginFailed"),
                                            true,
                                            AuthStatusKind.DISCONNECTED,
                                        )
                                    }
                                loginButton.isEnabled = true
                                updateAuthUi()
                            },
                            ModalityState.stateForComponent(
                                modalityComponentProvider() ?: this@ClaudeSettingsPanel,
                            ),
                        )
                },
                onAuthUrl = { url ->
                    ApplicationManager.getApplication()
                        .invokeLater(
                            {
                                if (
                                    boundAccountId != id ||
                                        !authService.isLoginInProgress(id, QuotaProviderType.CLAUDE)
                                )
                                    return@invokeLater
                                authUrl = url
                                updateAuthUi()
                                authCodeField.requestFocusInWindow()
                            },
                            ModalityState.stateForComponent(
                                modalityComponentProvider() ?: this@ClaudeSettingsPanel,
                            ),
                        )
                },
            )
            updateAuthUi()
        }

        cancelLoginButton.addActionListener {
            val aborted =
                QuotaAuthService.getInstance()
                    .abortLogin(
                        accountId(),
                        QuotaProviderType.CLAUDE,
                        message("settings.status.loginCanceled"),
                    )
            authCodeField.text = ""
            authStatusMessage =
                AuthStatusMessage(
                    if (aborted) message("settings.status.loginCanceled")
                    else message("settings.status.noLoginInProgress"),
                    false,
                    if (aborted) AuthStatusKind.PENDING else AuthStatusKind.DISCONNECTED,
                )
            updateAuthUi()
        }

        logoutButton.addActionListener {
            val accountId = accountKey(QuotaProviderType.CLAUDE)
            val isCurrent = accountUiGuard()
            val modality = ModalityState.stateForComponent(modalityComponentProvider() ?: this)
            logoutButton.isEnabled = false
            ApplicationManager.getApplication().executeOnPooledThread {
                val cleared = clearOAuthLogin(accountId, QuotaProviderType.CLAUDE, null)
                ApplicationManager.getApplication()
                    .invokeLater(
                        {
                            if (!isCurrent()) return@invokeLater
                            if (cleared) authCodeField.text = ""
                            authStatusMessage =
                                if (cleared) {
                                    AuthStatusMessage(
                                        message("settings.status.loggedOut"),
                                        false,
                                        AuthStatusKind.DISCONNECTED,
                                    )
                                } else {
                                    AuthStatusMessage(
                                        message("settings.status.logoutFailed"),
                                        true,
                                        AuthStatusKind.CONNECTED,
                                    )
                                }
                            updateAuthUi()
                        },
                        modality,
                    )
            }
        }

        val configPanel = panel {
            row {
                statusCell(statusLabel).gap(RightGap.SMALL)
                cell(copyUrlButton)
            }
            loginActions(loginButton, cancelLoginButton, logoutButton)
            row { comment(message("settings.claude.code.help")) }
            row(message("settings.claude.code")) {
                cell(authCodeField).resizableColumn().align(AlignX.FILL).gap(RightGap.SMALL)
                cell(submitCodeButton)
            }
        }

        install(configPanel, createResponseSection(jsonViewer))
    }

    private fun submitAuthCode() {
        val input = String(authCodeField.password).trim()
        if (input.isEmpty()) {
            authStatusMessage =
                AuthStatusMessage(
                    message("settings.status.codeEmpty"),
                    true,
                    AuthStatusKind.PENDING,
                )
            updateAuthUi()
            return
        }
        if (
            !QuotaAuthService.getInstance().isLoginInProgress(accountId(), QuotaProviderType.CLAUDE)
        ) {
            authStatusMessage =
                AuthStatusMessage(
                    message("settings.status.codeWithoutLogin"),
                    true,
                    AuthStatusKind.DISCONNECTED,
                )
            updateAuthUi()
            return
        }
        val error =
            QuotaAuthService.getInstance()
                .completePastedCallback(accountId(), QuotaProviderType.CLAUDE, input)
        authStatusMessage =
            if (error == null) {
                AuthStatusMessage(
                    message("settings.status.exchangingCode"),
                    false,
                    AuthStatusKind.PENDING,
                )
            } else {
                AuthStatusMessage(error, true, AuthStatusKind.PENDING)
            }
        updateAuthUi()
    }

    override fun updateFields() {
        rememberAccount()
        updateAuthUi()
        updateResponseArea()
    }

    override fun updateStatus() {
        updateAuthUi()
    }

    private fun updateAuthUi() {
        val authService = QuotaAuthService.getInstance()
        val loggedIn = authService.isLoggedIn(accountId(), QuotaProviderType.CLAUDE)
        val inProgress = authService.isLoginInProgress(accountId(), QuotaProviderType.CLAUDE)
        val error =
            QuotaUsageService.getInstance().getLastError(accountId())?.let { error ->
                listOfNotNull(error, lastSuccessWhileRateLimited()?.let { "$it." })
                    .joinToString(" ")
            }
        val connection = authService.connectionState(accountId(), QuotaProviderType.CLAUDE)
        val uiState =
            QuotaSettingsAuthUiState.create(
                loggedIn,
                inProgress,
                authStatusMessage,
                connection,
                error,
            )
        loginButton.isEnabled = uiState.loginEnabled
        loginButton.text =
            if (connection == OAuthConnectionState.RECONNECT_REQUIRED)
                message("settings.login.reconnectWith", "Claude")
            else message("settings.login.logInWith", "Claude")
        cancelLoginButton.isEnabled = uiState.cancelEnabled
        logoutButton.isEnabled = uiState.logoutEnabled
        authCodeField.isEnabled = inProgress
        submitCodeButton.isEnabled = inProgress
        val status = requireNotNull(uiState.visibleStatusMessage)
        statusLabel.text = statusDotHtml(status.text, status.kind)
        statusLabel.foreground = statusLabelDefaultForeground ?: statusLabel.foreground
        statusLabel.isVisible = true
        if (!inProgress) {
            copyUrlButton.isVisible = false
            authUrl = null
        } else {
            copyUrlButton.isVisible = !authUrl.isNullOrBlank()
        }
    }

    /** "Last successful update: 5 minutes ago" while Claude rate limits the quota refresh. */
    private fun lastSuccessWhileRateLimited(): String? {
        val service = QuotaUsageService.getInstance()
        if (service.getResponseJsonBeforeRateLimit(accountId()) == null) return null
        val fetchedAt = (service.getLastQuota(accountId()) as? ClaudeQuota)?.fetchedAt
        return QuotaUiUtil.formatInstant(fetchedAt)?.let {
            message("settings.quota.response.lastSuccess", it)
        }
    }

    override fun updateResponseArea() {
        val service = QuotaUsageService.getInstance()
        val quota = service.getLastQuota(accountId()) as? ClaudeQuota
        val error = service.getLastError(accountId())
        val rawJson = service.getLastResponseJson(accountId())
        val beforeRateLimit = service.getResponseJsonBeforeRateLimit(accountId())
        jsonViewer.text =
            when {
                error != null && beforeRateLimit != null ->
                    rateLimitedResponseText(
                        error,
                        lastSuccessWhileRateLimited(),
                        rawJson,
                        beforeRateLimit,
                    )
                error != null && !rawJson.isNullOrBlank() -> "Error: $error\n\n$rawJson"
                error != null -> "Error: $error"
                quota == null -> "No Claude response yet."
                !rawJson.isNullOrBlank() -> rawJson
                else ->
                    runCatching { JsonSupport.json.encodeToString(ClaudeQuota.serializer(), quota) }
                        .getOrElse { "Could not serialize response: ${it.message}" }
            }
        jsonViewer.setCaretPosition(0)
    }

    private var shownAccountId: String? = null

    private fun accountId(): String = accountKey(QuotaProviderType.CLAUDE)

    private fun rememberAccount() {
        val id = accountId()
        if (shownAccountId != id) {
            shownAccountId = id
            authCodeField.text = ""
            authStatusMessage = null
            authUrl = null
        }
    }
}

/**
 * Both responses while rate limited: the rate-limit response, unless the provider sent no body, and
 * the latest response before it.
 */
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

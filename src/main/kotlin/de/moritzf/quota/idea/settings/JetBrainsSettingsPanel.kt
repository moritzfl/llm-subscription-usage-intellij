package de.moritzf.quota.idea.settings

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.ui.components.JBLabel
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.Row
import com.intellij.ui.dsl.builder.panel
import de.moritzf.quota.idea.auth.OAuthConnectionState
import de.moritzf.quota.idea.auth.QuotaAuthService
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.common.QuotaUsageService
import de.moritzf.quota.idea.common.rethrowIfCancellation
import de.moritzf.quota.idea.common.withJetBrainsLogin
import de.moritzf.quota.jetbrains.JetBrainsNativeQuotaClient
import javax.swing.JButton
import javax.swing.JComponent

internal class JetBrainsSettingsPanel(
    private val modalityComponentProvider: () -> JComponent?,
) : ProviderSettingsPanel() {
    private data class Choice(val key: String?, val label: String) {
        override fun toString() = label
    }

    override val validationTarget
        get() = method

    private val method =
        ComboBox(arrayOf(message("settings.jetbrains.cli"), message("settings.jetbrains.login")))
            .shrinkable()
    private val executable =
        TextFieldWithBrowseButton().apply {
            addBrowseFolderListener(
                null,
                FileChooserDescriptorFactory.singleFile()
                    .withTitle(message("settings.jetbrains.executable")),
            )
            textField.columns = 30
        }
    private val sources = ComboBox<Choice>().shrinkable()
    private val loadSources = JButton(message("settings.jetbrains.loadSources"))
    private val login = createActionLink(message("settings.login.logIn"))
    private val cancel = createActionLink(message("settings.login.cancel"))
    private val logout = createActionLink(message("settings.login.logOut"))
    private val status = JBLabel()
    private val cliRows = mutableListOf<Row>()
    private val loginRows = mutableListOf<Row>()
    private var feedback: AuthStatusMessage? = null
    private var sourceGeneration = 0L

    init {
        method.addActionListener {
            sourceGeneration++
            feedback = null
            updateMethodVisibility()
            updateStatus()
        }
        login.addActionListener {
            val generation = ++sourceGeneration
            val id = accountKey(QuotaProviderType.JETBRAINS)
            val guard = accountUiGuard()
            feedback =
                AuthStatusMessage(
                    message("settings.status.openingBrowser"),
                    kind = AuthStatusKind.PENDING,
                )
            QuotaAuthService.getInstance()
                .startLoginFlow(
                    id,
                    QuotaProviderType.JETBRAINS,
                    { result ->
                        if (result.success) QuotaUsageService.getInstance().refreshAsync(id)
                        ApplicationManager.getApplication()
                            .invokeLater(
                                {
                                    if (!guard() || generation != sourceGeneration)
                                        return@invokeLater
                                    feedback =
                                        if (result.success)
                                            AuthStatusMessage(message("settings.status.connected"))
                                        else
                                            AuthStatusMessage(
                                                result.message
                                                    ?: message("settings.status.loginFailed"),
                                                true,
                                            )
                                    updateStatus()
                                    if (result.success) {
                                        loadAccessSources()
                                    }
                                },
                                modality(),
                            )
                    },
                )
            updateStatus()
        }
        cancel.addActionListener {
            QuotaAuthService.getInstance()
                .abortLogin(
                    accountKey(QuotaProviderType.JETBRAINS),
                    QuotaProviderType.JETBRAINS,
                    null,
                )
            feedback = null
            updateStatus()
        }
        logout.addActionListener {
            val generation = ++sourceGeneration
            val id = accountKey(QuotaProviderType.JETBRAINS)
            val guard = accountUiGuard()
            logout.isEnabled = false
            ApplicationManager.getApplication().executeOnPooledThread {
                val cleared = clearOAuthLogin(id, QuotaProviderType.JETBRAINS)
                ApplicationManager.getApplication()
                    .invokeLater(
                        {
                            if (!guard() || generation != sourceGeneration) return@invokeLater
                            feedback =
                                if (cleared)
                                    AuthStatusMessage(
                                        message("settings.status.loggedOut"),
                                        kind = AuthStatusKind.DISCONNECTED,
                                    )
                                else
                                    AuthStatusMessage(message("settings.status.logoutFailed"), true)
                            updateStatus()
                        },
                        modality(),
                    )
            }
        }
        loadSources.addActionListener { loadAccessSources() }
        install(
            panel {
                row { statusCell(status) }
                row(message("settings.jetbrains.method")) {
                    cell(method).align(AlignX.FILL).resizableColumn()
                }
                cliRows += row { comment(message("settings.jetbrains.cliHelp")) }
                cliRows +=
                    row(message("settings.jetbrains.executable")) {
                        cell(executable).align(AlignX.FILL).resizableColumn()
                    }
                cliRows += row {
                    browserLink(
                        message("settings.jetbrains.docs"),
                        "https://www.jetbrains.com/help/air/cli-setup.html",
                    )
                }
                loginRows += row { comment(message("settings.jetbrains.loginHelp")) }
                loginRows += loginActions(login, cancel, logout)
                loginRows +=
                    row(message("settings.jetbrains.source")) {
                        cell(sources).align(AlignX.FILL).resizableColumn()
                        cell(loadSources)
                    }
                loginRows += row { comment(message("settings.jetbrains.sourceHelp")) }
            },
        )
        updateMethodVisibility()
    }

    private fun updateMethodVisibility() {
        val cli = method.selectedIndex == 0
        cliRows.forEach { it.visible(cli) }
        loginRows.forEach { it.visible(!cli) }
    }

    private fun modality() = ModalityState.stateForComponent(modalityComponentProvider() ?: this)

    private fun loadAccessSources() {
        val id = accountKey(QuotaProviderType.JETBRAINS)
        val guard = accountUiGuard()
        val selected = (sources.selectedItem as? Choice)?.key
        val generation = ++sourceGeneration
        loadSources.isEnabled = false
        ApplicationManager.getApplication().executeOnPooledThread {
            val result = runCatching {
                QuotaAuthService.getInstance().withJetBrainsLogin(id) { credentials ->
                    JetBrainsNativeQuotaClient().listSources(credentials).sources
                }
            }
                .onFailure { it.rethrowIfCancellation() }
            ApplicationManager.getApplication()
                .invokeLater(
                    {
                        if (!guard() || generation != sourceGeneration) return@invokeLater
                        if ((sources.selectedItem as? Choice)?.key != selected) {
                            updateStatus()
                            return@invokeLater
                        }
                        result
                            .onSuccess { items ->
                                if (items == null) {
                                    // Let updateStatus distinguish a temporary failure from logout.
                                    feedback = null
                                    return@onSuccess
                                }
                                sources.removeAllItems()
                                sources.addItem(
                                    Choice(null, message("settings.jetbrains.autoSource")),
                                )
                                items.forEach { sources.addItem(Choice(it.key, it.name)) }
                                val matching =
                                    (0 until sources.itemCount)
                                        .map { sources.getItemAt(it) }
                                        .firstOrNull { it.key == selected }
                                if (selected != null && matching == null)
                                    sources.addItem(
                                        Choice(selected, message("settings.jetbrains.savedSource")),
                                    )
                                sources.selectedItem =
                                    matching
                                        ?: if (selected != null)
                                            sources.getItemAt(sources.itemCount - 1)
                                        else sources.getItemAt(0)
                                feedback =
                                    if (items.isEmpty())
                                        AuthStatusMessage(
                                            message("settings.jetbrains.noSources"),
                                            true,
                                        )
                                    else null
                            }
                            .onFailure {
                                feedback =
                                    AuthStatusMessage(
                                        it.message ?: message("settings.status.loginFailed"),
                                        true,
                                    )
                            }
                        updateStatus()
                    },
                    modality(),
                )
        }
    }

    override fun writeAccountFields(account: ProviderAccount) {
        account.setExtra(
            ProviderAccount.EXTRA_JETBRAINS_METHOD,
            if (method.selectedIndex == 1) "login" else null,
        )
        account.setExtra(ProviderAccount.EXTRA_JETBRAINS_EXECUTABLE, executable.text)
        account.setExtra(
            ProviderAccount.EXTRA_JETBRAINS_SOURCE,
            (sources.selectedItem as? Choice)?.key,
        )
    }

    override fun accountFieldsModified(
        account: ProviderAccount,
        saved: ProviderAccount?,
        state: QuotaSettingsState,
    ): Boolean {
        val copy = account.snapshot()
        writeAccountFields(copy)
        return copy.extras != saved?.extras.orEmpty()
    }

    override fun updateFields() {
        sourceGeneration++
        if (boundAccount?.providerType() != QuotaProviderType.JETBRAINS) return
        feedback = null
        method.selectedIndex = if (boundAccount?.jetBrainsUsesCli() != false) 0 else 1
        executable.text = boundAccount?.extra(ProviderAccount.EXTRA_JETBRAINS_EXECUTABLE).orEmpty()
        sources.removeAllItems()
        sources.addItem(Choice(null, message("settings.jetbrains.autoSource")))
        boundAccount?.extra(ProviderAccount.EXTRA_JETBRAINS_SOURCE)?.let {
            sources.addItem(Choice(it, message("settings.jetbrains.savedSource")))
            sources.selectedIndex = 1
        }
        updateStatus()
        updateResponseArea()
    }

    override fun updateStatus() {
        if (boundAccount?.providerType() != QuotaProviderType.JETBRAINS) return
        val id = accountKey(QuotaProviderType.JETBRAINS)
        val cli = method.selectedIndex == 0
        executable.isEnabled = cli
        sources.isEnabled = !cli
        val error =
            QuotaUsageService.getInstance().getLastError(id)?.takeIf {
                cli == boundAccount?.jetBrainsUsesCli()
            }
        if (cli) {
            status.text =
                if (error != null) statusDotHtml(error, AuthStatusKind.DISCONNECTED)
                else statusDotHtml(message("settings.jetbrains.cliStatus"), AuthStatusKind.PENDING)
            return
        }

        val auth = QuotaAuthService.getInstance()
        val type = QuotaProviderType.JETBRAINS
        val guard = accountUiGuard()
        val modality = modality()
        val connection =
            auth.connectionStateWhenLoaded(id, type) {
                ApplicationManager.getApplication()
                    .invokeLater({ if (guard()) updateStatus() }, modality)
            }
        if (connection == null) {
            login.isEnabled = false
            cancel.isEnabled = false
            logout.isEnabled = false
            loadSources.isEnabled = false
            status.text = statusDotHtml(message("settings.status.loading"), AuthStatusKind.PENDING)
            return
        }
        val loggedIn = connection != OAuthConnectionState.LOGGED_OUT
        val progress = auth.isLoginInProgress(id, type)
        val ui =
            QuotaSettingsAuthUiState.create(
                loggedIn,
                progress,
                feedback,
                connection,
                quotaError = error?.takeIf { feedback == null },
            )
        login.isEnabled =
            ui.loginEnabled ||
                (connection == OAuthConnectionState.CONNECTED &&
                    !progress &&
                    (error != null || feedback?.isError == true))
        login.text =
            if (loggedIn) message("settings.login.reconnectWith", type.displayName)
            else message("settings.login.logIn")
        cancel.isEnabled = ui.cancelEnabled
        logout.isEnabled = ui.logoutEnabled
        loadSources.isEnabled =
            ui.logoutEnabled && connection != OAuthConnectionState.RECONNECT_REQUIRED
        val state = requireNotNull(ui.visibleStatusMessage)
        status.text = statusDotHtml(state.text, state.kind)
    }

    override fun updateResponseArea() {
        if (boundAccount?.providerType() != QuotaProviderType.JETBRAINS) return
        super.updateResponseArea()
    }
}

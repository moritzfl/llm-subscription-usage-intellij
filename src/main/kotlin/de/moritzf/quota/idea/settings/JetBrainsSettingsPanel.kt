package de.moritzf.quota.idea.settings

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.Row
import com.intellij.ui.dsl.builder.panel
import de.moritzf.quota.idea.auth.QuotaAuthService
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.common.QuotaUsageService
import de.moritzf.quota.jetbrains.JetBrainsNativeQuotaClient
import javax.swing.JButton
import javax.swing.JComponent

internal class JetBrainsSettingsPanel(
    private val modalityComponentProvider: () -> JComponent?,
) : ProviderSettingsPanel() {
    private fun createActionLink(text: String) =
        ActionLink(text).apply { autoHideOnDisable = false }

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
    private val viewer = createResponseViewer()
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
                loginRows += row {
                    cell(login)
                    cell(cancel)
                    cell(logout)
                }
                loginRows +=
                    row(message("settings.jetbrains.source")) {
                        cell(sources).align(AlignX.FILL).resizableColumn()
                        cell(loadSources)
                    }
                loginRows += row { comment(message("settings.jetbrains.sourceHelp")) }
            },
            createResponseSection(viewer),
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
                val credentials =
                    QuotaAuthService.getInstance()
                        .getCredentialsForRequestBlocking(id, QuotaProviderType.JETBRAINS)
                        ?: error(message("settings.status.notLoggedIn"))
                JetBrainsNativeQuotaClient().listSources(credentials).sources
            }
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
        val auth = QuotaAuthService.getInstance()
        val loggedIn = !cli && auth.isLoggedIn(id, QuotaProviderType.JETBRAINS)
        val progress = !cli && auth.isLoginInProgress(id, QuotaProviderType.JETBRAINS)
        executable.isEnabled = cli
        login.isEnabled = !cli && !progress
        cancel.isEnabled = !cli && progress
        logout.isEnabled = !cli && loggedIn && !progress
        sources.isEnabled = !cli
        loadSources.isEnabled = !cli && loggedIn && !progress
        val error = QuotaUsageService.getInstance().getLastError(id)
        val state =
            feedback
                ?: if (error != null) AuthStatusMessage(error, true)
                else
                    AuthStatusMessage(
                        if (cli) message("settings.jetbrains.cliStatus")
                        else if (loggedIn) message("settings.status.connected")
                        else message("settings.status.notLoggedIn"),
                        kind =
                            if (cli || !loggedIn) AuthStatusKind.PENDING
                            else AuthStatusKind.CONNECTED,
                    )
        status.text = statusDotHtml(state.text, state.kind)
    }

    override fun updateResponseArea() {
        if (boundAccount?.providerType() != QuotaProviderType.JETBRAINS) return
        val service = QuotaUsageService.getInstance()
        val id = accountKey(QuotaProviderType.JETBRAINS)
        viewer.text =
            service.getLastResponseJson(id)
                ?: service.getLastError(id)
                ?: message("settings.jetbrains.noResponse")
        viewer.caretPosition = 0
    }
}

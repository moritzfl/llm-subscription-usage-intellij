package de.moritzf.quota.idea.settings

import com.intellij.icons.AllIcons
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.options.SearchableConfigurable
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogPanel
import com.intellij.ui.awt.RelativePoint
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.dsl.builder.Align
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.AlignY
import com.intellij.ui.dsl.builder.MAX_LINE_LENGTH_WORD_WRAP
import com.intellij.ui.dsl.builder.RightGap
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.messages.MessageBusConnection
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import com.intellij.util.ui.components.BorderLayoutPanel
import de.moritzf.quota.idea.common.CredentialStorage
import de.moritzf.quota.idea.common.ProviderCatalog
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.common.QuotaUsageListener
import de.moritzf.quota.idea.common.rethrowIfCancellation
import de.moritzf.quota.idea.mcp.McpServerStatusState
import de.moritzf.quota.idea.mcp.McpServerSyncTarget
import de.moritzf.quota.idea.mcp.McpServerUrlResolver
import de.moritzf.quota.idea.ui.settings.AccountDetailsSplitter
import de.moritzf.quota.idea.ui.settings.AccountHeader
import de.moritzf.quota.idea.ui.settings.AccountListPanel
import de.moritzf.quota.idea.ui.settings.ProviderListStatus
import de.moritzf.quota.shared.ProviderQuota
import java.awt.CardLayout
import java.awt.Component
import java.awt.Dimension
import javax.swing.DefaultListCellRenderer
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.JTabbedPane
import javax.swing.Timer
import javax.swing.UIManager

/**
 * Settings UI that manages authentication actions and shows latest quota payload data.
 *
 * [Configurable.NoScroll]: the tabs scroll individually. A dialog-wide scroll pane sizes every tab
 * to the tallest and widest one.
 */
class QuotaSettingsConfigurable : SearchableConfigurable, Configurable.NoScroll {
    private var rootComponent: JComponent? = null
    private var panel: DialogPanel? = null
    private var connection: MessageBusConnection? = null

    private val providerPanelsByType = linkedMapOf<QuotaProviderType, ProviderSettingsPanel>()
    private val testApiKeyDrafts = mutableMapOf<String, String>()

    private var indicator: IndicatorSettingsPanel? = null
    private var accountListPanel: AccountListPanel? = null
    private var accountHeader: AccountHeader? = null
    private var addAccountButton: JButton? = null
    private var routingPanel: JComponent? = null
    private var primaryAccountCombo: ComboBox<ProviderAccount>? = null
    private var standbyCheckBox: JBCheckBox? = null
    private var updatingRouting: Boolean = false
    private var serviceCards: JPanel? = null
    private var serviceCardLayout: CardLayout? = null
    private var mcpSyncCheckBox: JBCheckBox? = null
    private var mcpServerStatusLabel: JBLabel? = null
    private var copyMcpUrl: CopyButton? = null
    private var mcpServerStatusTimer: Timer? = null
    private var mcpSyncTargetsPanel: McpServerSyncTargetsPanel? = null
    private var proxySettingsPanel: SubscriptionProxySettingsPanel? = null
    private var completionSettingsPanel: CompletionSettingsPanel? = null
    private var selectCompletion: (() -> Unit)? = null

    override fun getId() = "openai.usage.quota.settings"

    override fun enableSearch(option: String?): Runnable? =
        if (option == message("settings.completion.tab")) Runnable { selectCompletion?.invoke() }
        else null

    private var boundDetailAccountId: String? = null

    override fun getDisplayName(): String = message("settings.displayName")

    override fun createComponent(): JComponent? {
        val statusLabelDefaultForeground = UIManager.getColor("Label.foreground")

        providerPanelsByType.clear()
        val providerPanelContext =
            ProviderSettingsPanelContext(
                modalityComponentProvider = { panel ?: rootComponent },
                statusLabelDefaultForeground = statusLabelDefaultForeground,
            )
        providerPanelsByType.putAll(ProviderSettingsRegistry.createPanels(providerPanelContext))

        mcpSyncCheckBox = JBCheckBox(message("settings.mcp.sync.enable"))
        mcpSyncTargetsPanel = McpServerSyncTargetsPanel(emptyList())
        mcpServerStatusLabel = JBLabel()
        copyMcpUrl =
            CopyButton(message("settings.mcp.copy"), message("settings.login.copyUrl")) {
                updateMcpServerStatus()
            }

        serviceCardLayout = CardLayout()
        serviceCards =
            object : JPanel(serviceCardLayout) {
                    override fun getPreferredSize(): Dimension {
                        val size = super.getPreferredSize()
                        return Dimension(JBUI.scale(DETAIL_PREF_WIDTH), size.height)
                    }

                    override fun getMinimumSize(): Dimension {
                        return Dimension(JBUI.scale(200), JBUI.scale(80))
                    }
                }
                .apply { isOpaque = false }

        primaryAccountCombo =
            ComboBox<ProviderAccount>()
                .apply {
                    renderer = AccountNameRenderer()
                    prototypeDisplayValue = ProviderAccount(name = "firstname.lastname@example.com")
                    toolTipText = message("settings.account.default.help")
                }
                .shrinkable()
        standbyCheckBox =
            JBCheckBox(message("settings.account.failover")).apply {
                toolTipText = message("settings.account.failover.help")
            }
        accountListPanel =
            AccountListPanel(
                onAccountSelected = ::showAccountDetail,
                onBeforeChange = ::flushVisibleAccountFields,
            )
        accountHeader =
            AccountHeader({ accountListPanel!!.accounts() }, ::refreshAccountNameDisplays)
        createRoutingPanel()

        rebuildServiceCards()

        panel = buildSettingsPanel()
        rootComponent = panel

        connection = ApplicationManager.getApplication().messageBus.connect()
        connection!!.subscribe(
            QuotaUsageListener.TOPIC,
            object : QuotaUsageListener {
                override fun onQuotaUpdated(
                    type: QuotaProviderType,
                    quota: ProviderQuota?,
                    error: String?,
                    accountId: String,
                ) {
                    val providerPanel = providerPanelsByType[type] ?: return
                    val currentPanel = rootComponent ?: panel ?: return
                    ApplicationManager.getApplication()
                        .invokeLater(
                            {
                                val selected = accountListPanel?.selectedAccount()
                                if (selected?.id == accountId && selected.providerType() == type) {
                                    providerPanel.updateResponseArea()
                                    providerPanel.updateStatus()
                                    accountHeader?.updateStatus(
                                        ProviderListStatus.snapshot(selected),
                                    )
                                }
                                accountListPanel?.refreshStatuses()
                            },
                            ModalityState.stateForComponent(currentPanel),
                        )
                }
            },
        )

        reset()
        startMcpServerStatusRefresh()
        return rootComponent
    }

    override fun isModified(): Boolean {
        return panel?.isModified() == true
    }

    override fun apply() {
        val accounts = accountListPanel ?: return
        accounts.selectedAccount()?.nameError(accounts.accounts())?.let {
            settingsError(it, accountHeader!!.nameField)
        }
        mcpSyncTargetsPanel?.validateForApply(mcpSyncCheckBox?.isSelected == true)
        panel?.apply()
    }

    override fun reset() {
        testApiKeyDrafts.clear()
        providerPanelsByType.values.forEach { it.discardSecretDrafts() }
        panel?.reset()
    }

    override fun cancel() {
        testApiKeyDrafts.clear()
        providerPanelsByType.values.forEach { it.discardSecretDrafts() }
        accountListPanel?.discardPending()
        super.cancel()
    }

    override fun disposeUIResources() {
        testApiKeyDrafts.clear()
        providerPanelsByType.values.forEach { it.discardSecretDrafts() }
        compatiblePanels().forEach { it.dispose() }
        accountListPanel?.discardPending()
        connection?.disconnect()
        connection = null
        rootComponent = null
        panel = null
        indicator?.dispose()
        indicator = null
        accountListPanel = null
        accountHeader = null
        addAccountButton = null
        routingPanel = null
        primaryAccountCombo = null
        standbyCheckBox = null
        updatingRouting = false
        serviceCards = null
        serviceCardLayout = null
        providerPanelsByType.clear()
        mcpSyncCheckBox = null
        mcpServerStatusTimer?.stop()
        mcpServerStatusTimer = null
        mcpServerStatusLabel = null
        copyMcpUrl = null
        mcpSyncTargetsPanel = null
        proxySettingsPanel = null
        completionSettingsPanel?.dispose()
        completionSettingsPanel = null
        selectCompletion = null
        boundDetailAccountId = null
    }

    private fun startMcpServerStatusRefresh() {
        mcpServerStatusTimer?.stop()
        updateMcpServerStatus()
        mcpServerStatusTimer =
            Timer(MCP_SERVER_STATUS_REFRESH_MILLIS) {
                    if (mcpServerStatusLabel?.isShowing == true) updateMcpServerStatus()
                }
                .apply {
                    isRepeats = true
                    start()
                }
    }

    private fun updateMcpServerStatus(): String? {
        val label = mcpServerStatusLabel ?: return null
        val status = McpServerUrlResolver.currentStatus()
        if (label.toolTipText == status.message) return status.url
        copyMcpUrl?.resetFeedback()
        copyMcpUrl?.isEnabled = status.url != null
        label.text =
            statusDotHtml(
                status.message,
                if (status.state == McpServerStatusState.RUNNING) AuthStatusKind.CONNECTED
                else AuthStatusKind.PENDING,
            )
        label.foreground = UIManager.getColor("Label.foreground") ?: label.foreground
        label.toolTipText = status.message
        return status.url
    }

    private fun rebuildServiceCards() {
        val cards = serviceCards ?: return
        cards.removeAll()
        providerPanelsByType.forEach { (type, panel) -> cards.add(panel, type.id) }
        cards.add(createEmptyDetail(), EMPTY_CARD_ID)
        val selected = accountListPanel?.selectedAccount()
        if (selected == null) {
            serviceCardLayout?.show(cards, EMPTY_CARD_ID)
        } else {
            serviceCardLayout?.show(cards, selected.typeId)
        }
    }

    private fun showAccountDetail(account: ProviderAccount?) {
        if (account != null && account.id == boundDetailAccountId) return
        flushVisibleAccountFields()
        compatiblePanels().forEach { it.cancelRequests() }
        boundDetailAccountId = account?.id
        val type = account?.providerType()
        accountHeader?.bind(account)
        providerPanelsByType.forEach { (key, panel) ->
            val selected = account?.takeIf { key == type }
            panel.boundAccountId = selected?.id.orEmpty()
            panel.boundAccount = selected
        }
        if (account == null || type == null) {
            setRoutingVisible(false)
            serviceCardLayout?.show(serviceCards, EMPTY_CARD_ID)
        } else {
            updateRoutingControls(account)
            accountHeader?.updateStatus(ProviderListStatus.snapshot(account))
            providerPanelsByType[type]?.apply {
                updateFields()
                updateStatus()
                updateResponseArea()
                refreshApplyNote()
            }
            serviceCardLayout?.show(serviceCards, type.id)
        }
        serviceCards?.revalidate()
        serviceCards?.repaint()
    }

    private fun createRoutingPanel() {
        val combo = primaryAccountCombo!!
        combo.addActionListener {
            if (updatingRouting) return@addActionListener
            val selected = combo.selectedItem as? ProviderAccount ?: return@addActionListener
            val typeId = selected.typeId
            val wasStandby = selected.allowFailover
            accountListPanel
                ?.accounts()
                ?.filter { it.typeId == typeId }
                ?.forEach { sibling ->
                    if (sibling.isDefault) sibling.allowFailover = wasStandby
                    sibling.isDefault = sibling.id == selected.id
                    if (sibling.isDefault) sibling.allowFailover = false
                }
            accountListPanel?.selectedAccount()?.let(::updateRoutingControls)
        }
        standbyCheckBox?.addActionListener {
            if (updatingRouting) return@addActionListener
            val account = accountListPanel?.selectedAccount() ?: return@addActionListener
            val enabled = standbyCheckBox?.isSelected == true
            accountListPanel
                ?.accounts()
                ?.filter { it.typeId == account.typeId }
                ?.forEach { sibling -> sibling.allowFailover = enabled && !sibling.isDefault }
        }
        routingPanel = panel {
            group(message("settings.integrations.group")) {
                row(message("settings.account.default")) {
                    cell(combo).align(AlignX.FILL).resizableColumn()
                }
                row { cell(standbyCheckBox!!) }
            }
        }
        setRoutingVisible(false)
    }

    private fun createEmptyDetail(): JComponent {
        val add =
            JButton(message("settings.account.add"), AllIcons.General.Add).apply {
                addActionListener {
                    accountListPanel?.showTypeChooser(RelativePoint.getSouthWestOf(this))
                }
            }
        addAccountButton = add
        return panel {
            row { cell(add) }
            row { comment(message("settings.account.add.help"), MAX_LINE_LENGTH_WORD_WRAP) }
        }
    }

    private fun buildSettingsPanel(): DialogPanel {
        val tabs = JTabbedPane().apply { isOpaque = false }
        val accountsTab = buildAccountsTab()
        val openAccounts = { tabs.selectedComponent = accountsTab }
        indicator = IndicatorSettingsPanel(openAccounts)
        proxySettingsPanel =
            SubscriptionProxySettingsPanel(
                testSettingsProvider = ::captureProxyTestSettings,
                openAccounts = openAccounts,
                modalityComponentProvider = { panel ?: rootComponent },
            )
        val proxyTab = verticalScrollPane(proxySettingsPanel!!)
        val completion =
            CompletionSettingsPanel(
                ::captureProxyTestSettings,
                { id ->
                    openAccounts()
                    if (id.isNotBlank()) accountListPanel?.selectAccount(id)
                },
            )
        completionSettingsPanel = completion
        val completionTab = verticalScrollPane(completion.component)
        selectCompletion = { tabs.selectedComponent = completionTab }
        val indicatorTab = verticalScrollPane(indicator!!.component)
        val mcpTab = verticalScrollPane(buildMcpSyncTab())
        tabs.apply {
            addTab(message("settings.accounts"), accountsTab)
            addTab(message("settings.indicator"), indicatorTab)
            addTab(message("settings.completion.tab"), completionTab)
            addTab(message("settings.mcp.tab"), mcpTab)
            addTab(message("settings.proxy.tab"), proxyTab)
            addChangeListener {
                if (selectedComponent === completionTab) completion.refreshAccounts()
                if (selectedComponent === proxyTab) proxySettingsPanel?.refreshDraftConnections()
                if (selectedComponent === indicatorTab)
                    indicator?.updateAccounts(accountListPanel?.accounts().orEmpty())
                if (selectedComponent === mcpTab) updateMcpServerStatus()
            }
        }
        providerPanelsByType.forEach { (type, panel) ->
            if (ProviderCatalog.get(type).capabilities.subscriptionProxy) {
                panel.showProxySettingsLink { tabs.selectedComponent = proxyTab }
            }
        }
        return panel {
            // Shown once for the whole dialog: the setting is an IDE-wide one, and it drops the
            // logins, session cookies, and API keys of every provider alike. `text` wraps to the
            // width the dialog already has, so the warning never widens the settings window.
            row {
                    icon(AllIcons.General.Warning).align(AlignY.TOP).gap(RightGap.SMALL)
                    text(CredentialStorage.MEMORY_ONLY_WARNING).resizableColumn().align(AlignX.FILL)
                }
                .visible(CredentialStorage.isMemoryOnly())

            // resizableRow is what lets the tabs use the dialog height; without it every tab stays
            // at the preferred height of the largest one and the rest of the dialog stays empty.
            row {
                cell(tabs).resizableColumn().align(Align.FILL)
            }
                .resizableRow()

            onApply {
                val state = QuotaSettingsState.getInstance()
                val draft = state.getState()
                val normalizedMcpTargets = mcpSyncTargetsPanel?.currentTargets().orEmpty()
                val proxyPanel = proxySettingsPanel ?: return@onApply
                val proxyApiKeyChanged = proxyPanel.isProxyApiKeyModified()
                indicator?.applyTo(draft)
                persistAccountRouting()
                draft.accounts =
                    accountListPanel?.accounts().orEmpty().map { it.snapshot() }.toMutableList()
                val keptIds = draft.accounts.map { it.id }.toSet()
                draft.syncIntellijMcpServerUrl = mcpSyncCheckBox?.isSelected == true
                draft.mcpServerSyncTargets = normalizedMcpTargets.toMutableList()
                proxyPanel.applyTo(draft)
                draft.completionProfile = completion.validated()
                val settingsDraft = QuotaSettingsDraft.from(draft)
                try {
                    // Check everything before the first Password Safe write.
                    settingsDraft.validate()
                    val writes =
                        listOfNotNull(
                            proxyPanel.pendingApiKeyWrite().takeIf { proxyApiKeyChanged },
                        ) + providerPanelsByType.values.flatMap { it.pendingSecretWrites(keptIds) }
                    val applied =
                        SettingsApplyCoordinator(state, runSecrets = ::runPasswordSafeWork)
                            .apply(
                                settingsDraft,
                                removed = accountListPanel?.removedAccounts().orEmpty(),
                                credentialsChanged = writes.isNotEmpty(),
                                saveCredentials = { writes.forEach { it.write() } },
                            )
                    if (applied) writes.forEach { it.onSaved() }
                } catch (failure: InvalidAccountSettings) {
                    accountListPanel?.selectAccount(failure.accountId)
                    val account = accountListPanel?.selectedAccount()
                    val target =
                        if (account?.nameError(draft.accounts) != null) accountHeader!!.nameField
                        else
                            providerPanelsByType[account?.providerType()]?.validationTarget
                                ?: accountHeader!!.nameField
                    settingsError(failure.message ?: message("settings.invalid"), target)
                } catch (failure: IllegalArgumentException) {
                    throw ConfigurationException(failure.message ?: message("settings.invalid"))
                }
                accountListPanel?.acceptPendingChanges()
                val type = accountListPanel?.selectedAccount()?.providerType()
                providerPanelsByType[type]?.refreshApplyNote()
                proxyPanel.refreshAfterApply()
                completion.reset(state.completionProfile)
                if (type == QuotaProviderType.GITHUB || type == QuotaProviderType.OLLAMA) {
                    providerPanelsByType[type]?.updateFields()
                }
            }

            onReset {
                boundDetailAccountId = null
                indicator?.reset(QuotaSettingsState.getInstance())
                accountListPanel?.discardPending()
                accountListPanel?.reloadFromSettings()
                showAccountDetail(accountListPanel?.selectedAccount())
                mcpSyncCheckBox?.isSelected =
                    QuotaSettingsState.getInstance().syncIntellijMcpServerUrl
                mcpSyncTargetsPanel?.setTargets(
                    normalizeTargets(QuotaSettingsState.getInstance().mcpServerSyncTargets),
                )
                accountListPanel?.refreshStatuses()
                proxySettingsPanel?.updateFields()
                completion.reset(QuotaSettingsState.getInstance().completionProfile)
            }

            onIsModified {
                val state = QuotaSettingsState.getInstance()
                val keptIds = accountListPanel?.accounts().orEmpty().map { it.id }.toSet()
                indicator?.isModified(state) == true ||
                    completion.isModified(state) ||
                    providerPanelsByType.values.any { it.secretsModified(keptIds) } ||
                    selectedAccountExtrasModified(state) ||
                    accountListPanel?.isModifiedVs(state) == true ||
                    mcpSyncCheckBox?.isSelected != state.syncIntellijMcpServerUrl ||
                    mcpSyncTargetsPanel?.currentTargets() !=
                        normalizeTargets(state.mcpServerSyncTargets) ||
                    proxySettingsPanel?.isModified(state) == true
            }
        }
            .apply {
                preferredFocusedComponent =
                    if (QuotaSettingsState.getInstance().accounts.isEmpty()) addAccountButton
                    else accountListPanel?.focusTarget
            }
    }

    private fun buildAccountsTab(): JComponent {
        val detail =
            BorderLayoutPanel().apply {
                background = UIUtil.getPanelBackground()
                isOpaque = true
                border = JBUI.Borders.empty(4, 12, 0, 0)
                addToTop(accountHeader!!.component)
                addToCenter(serviceCards!!)
            }
        return BorderLayoutPanel().apply {
            background = UIUtil.getPanelBackground()
            isOpaque = true
            border = JBUI.Borders.emptyTop(8)
            addToCenter(AccountDetailsSplitter(accountListPanel!!, detail))
        }
    }

    private fun buildMcpSyncTab(): JComponent {
        return panel {
            row {
                statusCell(mcpServerStatusLabel!!).gap(RightGap.SMALL)
                cell(copyMcpUrl!!)
            }
            separator()
            row { cell(mcpSyncCheckBox!!) }
            row { comment(message("settings.mcp.sync.intro"), MAX_LINE_LENGTH_WORD_WRAP) }
            row { comment(message("settings.mcp.sync.paths"), MAX_LINE_LENGTH_WORD_WRAP) }

            row {
                cell(mcpSyncTargetsPanel!!).resizableColumn().align(Align.FILL)
            }
                .resizableRow()
        }
    }

    private fun flushVisibleAccountFields() {
        val id = boundDetailAccountId ?: return
        val account = accountListPanel?.accounts()?.firstOrNull { it.id == id } ?: return
        persistAccountFields(account)
    }

    private fun refreshAccountNameDisplays() {
        accountListPanel?.refreshStatuses()
        val combo = primaryAccountCombo ?: return
        combo.revalidate()
        combo.repaint()
        combo.popup?.list?.repaint()
    }

    private fun updateRoutingControls(account: ProviderAccount) {
        val type = account.providerType()
        val siblings = accountListPanel?.accounts()?.filter { it.typeId == type?.id }.orEmpty()
        if (
            type == null ||
                siblings.size <= 1 ||
                de.moritzf.quota.idea.common.ProviderCatalog.get(type)
                    .capabilities
                    .independentProxyAccounts
        ) {
            setRoutingVisible(false)
            return
        }
        setRoutingVisible(true)
        updatingRouting = true
        try {
            val combo = primaryAccountCombo ?: return
            combo.removeAllItems()
            siblings.forEach(combo::addItem)
            combo.selectedItem = siblings.firstOrNull { it.isDefault } ?: siblings.first()
            standbyCheckBox?.isSelected = siblings.any { !it.isDefault && it.allowFailover }
        } finally {
            updatingRouting = false
        }
    }

    private fun setRoutingVisible(visible: Boolean) {
        val routing = routingPanel
        providerPanelsByType.values.forEach { it.showRouting(null) }
        if (!visible || routing == null) {
            routing?.isVisible = false
            return
        }
        routing.isVisible = true
        val type = accountListPanel?.selectedAccount()?.providerType()
        if (type != null) {
            providerPanelsByType[type]?.showRouting(routing)
        }
    }

    private fun persistAccountRouting() {
        val selected = accountListPanel?.selectedAccount() ?: return
        persistAccountFields(selected)
    }

    private fun persistAccountFields(account: ProviderAccount) {
        val panel = providerPanelsByType[account.providerType()]
        if (panel != null && panel.boundAccountId == account.id) {
            val key = panel.testConnection().apiKeyOverride
            if (key == null) testApiKeyDrafts.remove(account.id)
            else testApiKeyDrafts[account.id] = key
        }
        panel?.writeAccountFields(account)
    }

    private fun selectedAccountExtrasModified(state: QuotaSettingsState): Boolean {
        val selected = accountListPanel?.selectedAccount() ?: return false
        val panel = providerPanelsByType[selected.providerType()] ?: return false
        val persisted = state.account(selected.id)
        return panel.accountFieldsModified(selected, persisted, state)
    }

    private fun captureProxyTestSettings(): ProxyTestSettings {
        persistAccountRouting()
        val draft = QuotaSettingsState.getInstance().state
        draft.accounts =
            (accountListPanel?.accounts() ?: draft.accounts).map { it.snapshot() }.toMutableList()
        draft.syncLegacyAccountFields()
        val ids = draft.accounts.map { it.id }.toSet()
        val keys = testApiKeyDrafts.filterKeys { it in ids }.toMutableMap()
        providerPanelsByType.forEach { (type, panel) ->
            val liveDrafts = panel.testApiKeyDrafts() ?: return@forEach
            draft.accounts.filter { it.providerType() == type }.forEach { keys.remove(it.id) }
            keys.putAll(liveDrafts.filterKeys { it in ids })
        }
        return ProxyTestSettings(draft, keys)
    }

    /**
     * Password Safe saves and deletes block, so they run off the EDT behind a modal progress bar. A
     * failure keeps the dialog open with its drafts, and settings stay as they were.
     */
    private fun runPasswordSafeWork(work: () -> Unit) {
        var failure: Throwable? = null
        val done =
            ProgressManager.getInstance()
                .runProcessWithProgressSynchronously(
                    { failure = runCatching(work).exceptionOrNull() },
                    message("settings.secret.saving"),
                    false,
                    null,
                    rootComponent,
                )
        failure?.rethrowIfCancellation()
        if (!done || failure != null) {
            throw ConfigurationException(message("settings.secret.saveFailed"))
        }
    }

    private fun compatiblePanels(): List<CompatibleSettingsPanel> =
        providerPanelsByType.values.filterIsInstance<CompatibleSettingsPanel>()

    private fun normalizeTargets(targets: List<McpServerSyncTarget>): List<McpServerSyncTarget> {
        return targets.map { it.normalized() }
    }

    private class AccountNameRenderer : DefaultListCellRenderer() {
        override fun getListCellRendererComponent(
            list: JList<*>,
            value: Any?,
            index: Int,
            isSelected: Boolean,
            cellHasFocus: Boolean,
        ): Component {
            val component =
                super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus)
            val account = value as? ProviderAccount
            text = account?.name?.trim()?.ifEmpty { account.id } ?: ""
            return component
        }
    }

    companion object {
        private const val MCP_SERVER_STATUS_REFRESH_MILLIS = 5_000
        private const val EMPTY_CARD_ID = "empty"
        private const val DETAIL_PREF_WIDTH = 420
    }
}

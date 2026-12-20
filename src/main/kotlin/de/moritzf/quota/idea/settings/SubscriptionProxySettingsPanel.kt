package de.moritzf.quota.idea.settings

import com.intellij.icons.AllIcons
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.popup.ListSeparator
import com.intellij.openapi.util.IconLoader
import com.intellij.ui.AnimatedIcon
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPasswordField
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.AlignY
import com.intellij.ui.dsl.builder.MAX_LINE_LENGTH_WORD_WRAP
import com.intellij.ui.dsl.builder.RightGap
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import com.intellij.util.ui.components.BorderLayoutPanel
import de.moritzf.proxy.fim.CompletionsConfig
import de.moritzf.proxy.fim.FimModels
import de.moritzf.proxy.subscription.SubscriptionProxyModel
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.openai.AiCompletionSetupInspector
import de.moritzf.quota.idea.openai.CompletionsFimTestResult
import de.moritzf.quota.idea.openai.CompletionsFimTester
import de.moritzf.quota.idea.openai.OpenAiProxyApiKeyStore
import de.moritzf.quota.idea.openai.OpenAiProxyService
import de.moritzf.quota.idea.ui.QuotaUiUtil
import java.awt.Desktop
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.event.ActionEvent
import java.awt.event.HierarchyEvent
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicLong
import javax.swing.Action
import javax.swing.DefaultComboBoxModel
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JToggleButton
import javax.swing.ScrollPaneConstants
import javax.swing.Timer
import javax.swing.event.DocumentEvent
import javax.swing.text.JTextComponent

internal class SubscriptionProxySettingsPanel(
    private val testSettingsProvider: () -> ProxyTestSettings = {
        ProxyTestSettings(QuotaSettingsState.getInstance().state)
    },
    private val openAccounts: () -> Unit = {},
    private val modalityComponentProvider: () -> JComponent? = { null },
) : BorderLayoutPanel() {
    val proxyEnabledCheckBox = JBCheckBox(message("settings.proxy.enable"))
    private val proxyLogRequestsCheckBox = JBCheckBox(message("settings.proxy.log"))
    private val completionsPriorityCheckBox = JBCheckBox(message("settings.proxy.fim.priority"))

    private val providerCheckBoxes =
        QuotaSettingsState.SUBSCRIPTION_PROXY_SUPPORTED_PROVIDERS.associateWithTo(linkedMapOf()) {
            provider ->
            JBCheckBox(provider.displayName)
        }
    private val providerBoxesPanel =
        WrappingChoices().apply { providerCheckBoxes.values.forEach(::add) }
    private val initializedProviderSelections = mutableSetOf<QuotaProviderType>()
    private var configuredProviderTypes: Set<QuotaProviderType> = emptySet()
    private val proxyPortField =
        ProxyNumberField(message("settings.proxy.port"), 1..65535, OpenAiProxyService.DEFAULT_PORT)
    private val baseUrlField =
        JBTextField(1).apply {
            isEditable = false
            text = draftBaseUrl()
        }
    private val proxyApiKeyField =
        JBPasswordField().apply {
            columns = 40
            toolTipText = message("settings.proxy.key.help")
        }
    private val hiddenProxyApiKeyEchoChar = proxyApiKeyField.echoChar
    private val toggleProxyApiKeyVisibilityButton =
        JToggleButton(message("settings.hide"), AllIcons.Actions.Show).apply {
            selectedIcon =
                IconLoader.getIcon(
                    "/icons/hidePassword.svg",
                    SubscriptionProxySettingsPanel::class.java,
                )
            // Reserve the larger localized label so Copy and Generate stay put.
            val hide = preferredSize
            text = message("settings.show")
            val show = preferredSize
            preferredSize =
                Dimension(maxOf(show.width, hide.width), maxOf(show.height, hide.height))
            minimumSize = preferredSize
        }
    private val copyProxyBaseUrlButton =
        CopyButton(message("settings.proxy.url.copy"), message("settings.copy")) { draftBaseUrl() }
    private val copyProxyApiKeyButton =
        CopyButton(message("settings.proxy.key.copy"), message("settings.copy")) { proxyApiKey() }
    private val generateProxyApiKeyButton =
        JButton(
                message("settings.proxy.key.generate"),
                IconLoader.getIcon("/icons/dice.svg", SubscriptionProxySettingsPanel::class.java),
            )
            .apply {
                toolTipText = message("settings.proxy.key.generate.help")
                accessibleContext.accessibleName = toolTipText
            }
    private val showLogsButton = JButton(message("settings.proxy.logs.show"))
    private val proxyStatusLabel = JBLabel().apply { isVisible = false }
    private val proxyApiKeyHintLabel = JBLabel().apply { isVisible = false }
    private val providerStatusLabel = JBLabel().apply { isVisible = false }
    private val logsStatusLabel = JBLabel().apply { isVisible = false }
    private val completionsModelCombo =
        ComboBox<String>().shrinkable().apply { prototypeDisplayValue = "sg-grok-4.6" }
    private var completionsGroupHeaders: Map<String, ListSeparator> = emptyMap()
    private var completionsModelLabels: Map<String, String> = emptyMap()
    private val completionsModelWarning = ExplainerWarningIcon()
    private var nativeCompletionsModelIds: Set<String> = emptySet()
    private val completionsMaxTokensField =
        ProxyNumberField(
            message("settings.proxy.fim.tokens"),
            CompletionsConfig.MIN_OUTPUT_TOKENS..CompletionsConfig.MAX_OUTPUT_TOKENS,
            CompletionsConfig.DEFAULT_MAX_OUTPUT_TOKENS,
        )
    private val completionsRpmField =
        ProxyNumberField(
            message("settings.proxy.fim.rpm"),
            CompletionsConfig.MIN_REQUESTS_PER_MINUTE..CompletionsConfig.MAX_REQUESTS_PER_MINUTE,
            CompletionsConfig.DEFAULT_MAX_REQUESTS_PER_MINUTE,
        )
    private val completionsTimeoutField =
        ProxyNumberField(
            message("settings.proxy.fim.timeout"),
            CompletionsConfig.MIN_TIMEOUT_SECONDS..CompletionsConfig.MAX_TIMEOUT_SECONDS,
            CompletionsConfig.DEFAULT_TIMEOUT_SECONDS,
        )
    private val limits =
        listOf(completionsMaxTokensField, completionsRpmField, completionsTimeoutField)
    private val fimIdeModelIdField =
        JBTextField(CompletionsConfig.FIM_ALIAS_ID).apply {
            isEditable = false
            columns = 14
            toolTipText = message("settings.proxy.fim.model.help", CompletionsConfig.FIM_ALIAS_ID)
        }
    private val copyCompletionsModelButton =
        CopyButton(message("settings.proxy.fim.model.copy"), message("settings.copy")) {
            CompletionsConfig.FIM_ALIAS_ID
        }
    private val testFimButton =
        JButton(message("modelTest.completion.title")).apply {
            toolTipText = message("modelTest.completion.tooltip")
        }
    private val fimSetupStatusLabel = JBLabel().apply { isVisible = false }
    private val modelPreview =
        JBTextArea().apply {
            isEditable = false
            lineWrap = false
            wrapStyleWord = false
            font = Font(Font.MONOSPACED, Font.PLAIN, font.size)
            margin = JBUI.insets(6)
            text = message("settings.proxy.models.initial")
            accessibleContext.accessibleName = message("settings.proxy.models")
        }

    private val proxyApiKeyLoadGeneration = AtomicLong(0)
    private val modelPreviewGeneration = AtomicLong(0)
    private val proxyStatusRefreshTimer =
        Timer(PROXY_STATUS_REFRESH_MILLIS) {
            if (isShowing) {
                showGeneratedKey()
                refreshProxyRunStatus()
            }
        }
    private var updatingProviders = false
    private val fimOptions = buildFimOptions().apply { isVisible = false }
    private var savedProxyApiKey: String? = null
    private var proxyApiKeyLoading = false
    private var proxyApiKeyLoadError: String? = null

    init {
        completionsModelCombo.renderModels(group = { completionsGroupHeaders[it] }) {
            completionsModelLabels[it] ?: it
        }
        generateProxyApiKeyButton.addActionListener {
            setProxyApiKeyText(OpenAiProxyApiKeyStore.getInstance().generateApiKeyForEditing())
        }
        toggleProxyApiKeyVisibilityButton.addItemListener { updateProxyApiKeyVisibility() }
        updateProxyApiKeyVisibility()
        proxyApiKeyField.addHierarchyListener { event ->
            if (
                event.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L &&
                    !proxyApiKeyField.isShowing
            ) {
                toggleProxyApiKeyVisibilityButton.isSelected = false
            }
        }
        showLogsButton.addActionListener { openRequestLogs() }
        testFimButton.addActionListener { testFim() }
        completionsPriorityCheckBox.addItemListener { updateProxyStatus() }
        completionsModelCombo.addActionListener {
            updateProxyStatus()
            updateFimModelWarning()
        }
        limits.forEach { field -> onDocumentChange(field) { updateProxyStatus() } }

        proxyEnabledCheckBox.addItemListener {
            updateProxyApiKeyHint()
            updateProxyStatus()
        }
        proxyLogRequestsCheckBox.addItemListener { updateProxyStatus() }
        providerCheckBoxes.values.forEach { checkBox ->
            checkBox.addItemListener {
                if (updatingProviders) return@addItemListener
                updateProviderStatus()
                updateProxyStatus()
                refreshModelPreviewAsync()
            }
        }
        onDocumentChange(proxyPortField) {
            copyProxyBaseUrlButton.resetFeedback()
            baseUrlField.text = draftBaseUrl().orEmpty()
            baseUrlField.caretPosition = 0
            updateProxyStatus()
        }
        onDocumentChange(proxyApiKeyField) {
            copyProxyApiKeyButton.resetFeedback()
            updateProxyApiKeyHint()
            updateProxyStatus()
        }

        addToTop(
            panel {
                row {
                    cell(proxyEnabledCheckBox)
                        .comment(message("settings.proxy.intro"), MAX_LINE_LENGTH_WORD_WRAP)
                }
                row { statusCell(proxyStatusLabel) }
                group(message("settings.connection")) {
                    numberRow(proxyPortField)
                    row(message("settings.proxy.url")) {
                        cell(baseUrlField).resizableColumn().align(AlignX.FILL)
                        cell(copyProxyBaseUrlButton)
                    }
                    row(message("settings.proxy.key")) {
                        cell(proxyApiKeyField).resizableColumn().align(AlignX.FILL)
                        cell(
                            JPanel(FlowLayout(FlowLayout.LEADING, JBUI.scale(4), 0)).apply {
                                isOpaque = false
                                add(toggleProxyApiKeyVisibilityButton)
                                add(copyProxyApiKeyButton)
                                add(generateProxyApiKeyButton)
                            },
                        )
                    }
                    row { statusCell(proxyApiKeyHintLabel) }
                    row { comment(message("settings.proxy.clients"), MAX_LINE_LENGTH_WORD_WRAP) }
                    row {
                        link(message("settings.proxy.air.accounts")) {
                            JetBrainsAiSettingsNavigator.openAirAccounts(
                                this@SubscriptionProxySettingsPanel,
                            )
                        }
                    }
                }
                group(message("settings.proxy.providers")) {
                    row {
                        cell(providerBoxesPanel).align(AlignX.FILL).resizableColumn()
                    }
                    row { statusCell(providerStatusLabel) }
                    row { link(message("settings.accounts.manage")) { openAccounts() } }
                }
                group(message("settings.proxy.fim")) {
                    row(message("settings.proxy.fim.subscription")) {
                        cell(completionsModelCombo)
                            .resizableColumn()
                            .align(AlignX.FILL)
                            .gap(RightGap.SMALL)
                        cell(completionsModelWarning).align(AlignY.TOP)
                    }
                    row {
                        comment(
                            message("settings.proxy.fim.help"),
                            MAX_LINE_LENGTH_WORD_WRAP,
                        )
                    }
                    row { cell(fimOptions).align(AlignX.FILL).resizableColumn() }
                }
                group(message("settings.proxy.logs")) {
                    row {
                        cell(proxyLogRequestsCheckBox)
                        cell(showLogsButton)
                    }
                    row { comment(message("settings.proxy.log.help"), MAX_LINE_LENGTH_WORD_WRAP) }
                    row { statusCell(logsStatusLabel) }
                }
            },
        )
        addToCenter(
            BorderLayoutPanel().apply {
                isOpaque = false
                border = JBUI.Borders.emptyTop(8)
                addToTop(JBLabel(message("settings.proxy.models")))
                addToCenter(
                    JScrollPane(modelPreview).apply {
                        preferredSize = Dimension(1, JBUI.scale(180))
                        minimumSize = Dimension(1, JBUI.scale(120))
                        border = JBUI.Borders.emptyTop(4)
                        horizontalScrollBarPolicy =
                            ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED
                        verticalScrollBarPolicy = ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED
                    },
                )
            },
        )
    }

    private fun buildFimOptions() = panel {
        row { cell(testFimButton) }
        row(message("settings.proxy.fim.model.label")) {
            cell(fimIdeModelIdField).resizableColumn().align(AlignX.FILL)
            cell(copyCompletionsModelButton)
        }
        row {
            comment(
                message("settings.proxy.fim.model.help", CompletionsConfig.FIM_ALIAS_ID),
                MAX_LINE_LENGTH_WORD_WRAP,
            )
        }
        limits.forEach { numberRow(it) }
        row {
            cell(completionsPriorityCheckBox)
                .comment(message("settings.proxy.fim.priority.help"), MAX_LINE_LENGTH_WORD_WRAP)
        }
        row { comment(message("settings.proxy.fim.air"), MAX_LINE_LENGTH_WORD_WRAP) }
        if (AiCompletionSetupInspector.isAiAssistantEnabled()) {
            row {
                link(message("settings.proxy.fim.legacy.open")) {
                    JetBrainsAiSettingsNavigator.openAiCompletion(
                        this@SubscriptionProxySettingsPanel,
                    )
                }
            }
            row {
                comment(
                    message("settings.proxy.fim.legacy.setup", CompletionsConfig.FIM_ALIAS_ID),
                    MAX_LINE_LENGTH_WORD_WRAP,
                )
            }
        }
        row { statusCell(fimSetupStatusLabel) }
    }

    override fun addNotify() {
        super.addNotify()
        updateProxyStatus()
        proxyStatusRefreshTimer.start()
    }

    override fun removeNotify() {
        proxyStatusRefreshTimer.stop()
        inspectedBaseUrl = null
        modelPreviewGeneration.incrementAndGet()
        super.removeNotify()
    }

    fun updateFields() {
        val settings = QuotaSettingsState.getInstance()
        proxyEnabledCheckBox.isSelected = settings.openAiProxyEnabled
        proxyLogRequestsCheckBox.isSelected = settings.openAiProxyLogRequests
        resetCompletionLimits(settings)
        val selected = savedCompletionsModel(settings)
        completionsModelCombo.model =
            DefaultComboBoxModel(
                (listOf(COMPLETIONS_OFF) + listOfNotNull(selected.takeIf { it.isNotBlank() }))
                    .toTypedArray(),
            )
        completionsModelCombo.selectedItem = selected.ifBlank { COMPLETIONS_OFF }
        proxyPortField.text = OpenAiProxyService.sanitizePort(settings.openAiProxyPort).toString()
        loadProxyApiKeyField()
        updateProviderControls(resetSelections = true)
        if (isShowing) refreshModelPreviewAsync()
        updateProxyStatus()
    }

    private fun resetCompletionLimits(settings: QuotaSettingsState) {
        completionsPriorityCheckBox.isSelected = settings.proxyCompletionsPriorityTier
        completionsMaxTokensField.text =
            CompletionsConfig.clampMaxOutputTokens(settings.proxyCompletionsMaxOutputTokens)
                .toString()
        completionsRpmField.text =
            CompletionsConfig.clampMaxRequestsPerMinute(
                    settings.proxyCompletionsMaxRequestsPerMinute,
                )
                .toString()
        completionsTimeoutField.text =
            CompletionsConfig.clampTimeoutSeconds(settings.proxyCompletionsTimeoutSeconds)
                .toString()
    }

    fun refreshAfterApply() {
        toggleProxyApiKeyVisibilityButton.isSelected = false
        val settings = QuotaSettingsState.getInstance()
        proxyPortField.text = settings.openAiProxyPort.toString()
        resetCompletionLimits(settings)
        updateProviderControls(resetSelections = true)
        updateProxyApiKeyHint()
        updateProxyStatus()
        if (isShowing) refreshModelPreviewAsync()
    }

    internal fun draftBaseUrl(): String? =
        proxyPortField.number?.let(OpenAiProxyService::localBaseUrl)

    fun applyTo(state: QuotaSettingsState) {
        val port = proxyPortField.requireNumber()
        if (isCompletionsModified(state)) applyCompletionsSettings(state)
        state.openAiProxyEnabled = proxyEnabledCheckBox.isSelected
        state.openAiProxyPort = port
        state.openAiProxyLogRequests = proxyLogRequestsCheckBox.isSelected
        applyProviderSelections(state)
    }

    private fun proxyApiKey(): String? = String(proxyApiKeyField.password).trim().ifBlank { null }

    fun isProxyApiKeyModified(): Boolean = proxyApiKey() != savedProxyApiKey

    fun isModified(state: QuotaSettingsState): Boolean =
        proxyEnabledCheckBox.isSelected != state.openAiProxyEnabled ||
            proxyPortField.number != OpenAiProxyService.sanitizePort(state.openAiProxyPort) ||
            isProxyApiKeyModified() ||
            proxyLogRequestsCheckBox.isSelected != state.openAiProxyLogRequests ||
            isProviderSelectionModified(state) ||
            isCompletionsModified(state)

    private fun isProviderSelectionModified(state: QuotaSettingsState): Boolean {
        return providerCheckBoxes.any { (provider, checkBox) ->
            isProviderConfigured(provider) &&
                checkBox.isSelected != state.isSubscriptionProxyProviderEnabled(provider)
        }
    }

    /** Apply's write of the proxy API key; the write itself runs off the EDT. */
    fun pendingApiKeyWrite(): SecretWrite {
        val apiKey = proxyApiKey()
        return SecretWrite(
            accountId = null,
            write = { OpenAiProxyApiKeyStore.getInstance().saveBlocking(apiKey) },
            onSaved = {
                proxyApiKeyLoadGeneration.incrementAndGet()
                proxyApiKeyLoading = false
                savedProxyApiKey = apiKey
                proxyApiKeyLoadError = null
                updateProxyApiKeyHint()
            },
        )
    }

    private fun isCompletionsModified(state: QuotaSettingsState): Boolean {
        val model = selectedCompletionsModelId()
        if (model != savedCompletionsModel(state)) return true
        if (model.isBlank()) return false
        return completionsMaxTokensField.number !=
            CompletionsConfig.clampMaxOutputTokens(state.proxyCompletionsMaxOutputTokens) ||
            completionsRpmField.number !=
                CompletionsConfig.clampMaxRequestsPerMinute(
                    state.proxyCompletionsMaxRequestsPerMinute,
                ) ||
            completionsTimeoutField.number !=
                CompletionsConfig.clampTimeoutSeconds(state.proxyCompletionsTimeoutSeconds) ||
            completionsPriorityCheckBox.isSelected != state.proxyCompletionsPriorityTier
    }

    private fun savedCompletionsModel(state: QuotaSettingsState): String =
        if (state.proxyCompletionsEnabled) state.proxyCompletionsModelId.trim() else ""

    private fun applyCompletionsSettings(state: QuotaSettingsState) {
        val modelId = selectedCompletionsModelId()
        state.proxyCompletionsEnabled = modelId.isNotBlank()
        state.proxyCompletionsModelId = modelId
        if (modelId.isBlank()) return
        state.proxyCompletionsMaxOutputTokens = completionsMaxTokensField.requireNumber()
        state.proxyCompletionsMaxRequestsPerMinute = completionsRpmField.requireNumber()
        state.proxyCompletionsTimeoutSeconds = completionsTimeoutField.requireNumber()
        state.proxyCompletionsPriorityTier = completionsPriorityCheckBox.isSelected
    }

    private fun applyProviderSelections(state: QuotaSettingsState) {
        providerCheckBoxes.forEach { (provider, checkBox) ->
            if (isProviderConfigured(provider)) {
                state.setSubscriptionProxyProviderEnabled(provider, checkBox.isSelected)
            }
        }
    }

    private fun updateProviderControls(resetSelections: Boolean = false) {
        val state = QuotaSettingsState.getInstance()
        configuredProviderTypes =
            testSettingsProvider().settings.accounts.mapNotNull { it.providerType() }.toSet()
        updatingProviders = true
        try {
            if (resetSelections) initializedProviderSelections.clear()
            providerCheckBoxes.forEach { (provider, checkBox) ->
                val configured = isProviderConfigured(provider)
                checkBox.isVisible = configured
                if (!configured) {
                    checkBox.isSelected = false
                    initializedProviderSelections.remove(provider)
                } else if (initializedProviderSelections.add(provider)) {
                    checkBox.isSelected = state.isSubscriptionProxyProviderEnabled(provider)
                }
                checkBox.toolTipText = message("settings.proxy.provider.help", provider.displayName)
            }
            providerBoxesPanel.isVisible = providerCheckBoxes.values.any { it.isVisible }
        } finally {
            updatingProviders = false
        }
        updateProviderStatus()
    }

    private fun updateProviderStatus() {
        val hint =
            when {
                !providerBoxesPanel.isVisible -> message("settings.proxy.providers.empty")
                providerCheckBoxes.values.none { it.isSelected } ->
                    message("settings.proxy.providers.none")
                else -> null
            }
        providerStatusLabel.text = hint?.let(::wrappingHtml)
        providerStatusLabel.foreground = UIUtil.getContextHelpForeground()
        providerStatusLabel.isVisible = hint != null
    }

    private fun isProviderConfigured(provider: QuotaProviderType): Boolean {
        return provider in configuredProviderTypes
    }

    fun refreshDraftConnections() {
        inspectedBaseUrl = null
        updateProviderControls()
        updateProxyStatus()
        refreshModelPreviewAsync()
    }

    private fun updateProxyControlsEnabled() {
        copyProxyBaseUrlButton.isEnabled = proxyPortField.number != null
        copyProxyApiKeyButton.isEnabled = proxyApiKey() != null
        if (!copyProxyApiKeyButton.isEnabled) toggleProxyApiKeyVisibilityButton.isSelected = false
        toggleProxyApiKeyVisibilityButton.isEnabled = copyProxyApiKeyButton.isEnabled
        val completionsEnabled = selectedCompletionsModelId().isNotBlank()
        fimOptions.isVisible = completionsEnabled
        completionsPriorityCheckBox.isEnabled =
            completionsEnabled && FimModels.supportsPriorityTier(selectedCompletionsModelId())
        testFimButton.isEnabled = completionsEnabled && limits.all { it.number != null }
        updateFimSetupStatus()
    }

    private fun updateProxyStatus() {
        updateProxyControlsEnabled()
        refreshProxyRunStatus()
    }

    private fun refreshProxyRunStatus() {
        val settings = QuotaSettingsState.getInstance()
        val configuredEnabled = settings.openAiProxyEnabled
        val configuredPort = OpenAiProxyService.sanitizePort(settings.openAiProxyPort)
        val requestedPort = proxyPortField.number
        if (requestedPort == null) {
            setProxyStatus(message("settings.proxy.port.invalid"), ProxyRunState.ERROR)
            return
        }

        if (!proxyEnabledCheckBox.isSelected) {
            if (configuredEnabled) {
                setProxyStatus(message("settings.proxy.stop"), ProxyRunState.PENDING)
            } else {
                setProxyStatus(message("settings.proxy.off"), ProxyRunState.OFF)
            }
            return
        }
        if (!configuredEnabled) {
            setProxyStatus(
                message("settings.proxy.start", OpenAiProxyService.localBaseUrl(requestedPort)),
                ProxyRunState.PENDING,
            )
            return
        }
        if (configuredPort != requestedPort) {
            setProxyStatus(
                message(
                    "settings.proxy.changePort",
                    OpenAiProxyService.localBaseUrl(requestedPort),
                ),
                ProxyRunState.PENDING,
            )
            return
        }
        if (isModified(settings)) {
            setProxyStatus(
                message("settings.proxy.update"),
                ProxyRunState.PENDING,
            )
            return
        }

        val proxyStatus = OpenAiProxyService.getInstance().status()
        when {
            proxyStatus.running ->
                setProxyStatus(
                    message("settings.proxy.running", proxyStatus.baseUrl),
                    ProxyRunState.RUNNING,
                )
            proxyStatus.error != null ->
                setProxyStatus(
                    message("settings.proxy.failed", proxyStatus.error),
                    ProxyRunState.ERROR,
                )
            else ->
                setProxyStatus(
                    message("settings.proxy.starting", proxyStatus.baseUrl),
                    ProxyRunState.PENDING,
                )
        }
    }

    private fun refreshModelPreviewAsync() {
        val generation = modelPreviewGeneration.incrementAndGet()
        val draft = testSettingsProvider()
        applyProviderSelections(draft.settings)
        modelPreview.text = message("settings.proxy.models.loading")
        val modality = ModalityState.stateForComponent(modalityComponentProvider() ?: this)
        ApplicationManager.getApplication().executeOnPooledThread {
            val result = runCatching {
                de.moritzf.proxy.subscription.SubscriptionModelCatalog(draft.providers()).models
            }
            ApplicationManager.getApplication()
                .invokeLater(
                    {
                        if (generation != modelPreviewGeneration.get()) return@invokeLater
                        modelPreview.text =
                            result.fold(
                                onSuccess = { models ->
                                    refreshCompletionsModelCombo(models)
                                    formatModelPreview(models)
                                },
                                onFailure = { error ->
                                    message(
                                        "settings.proxy.models.error",
                                        error.message ?: error::class.java.simpleName,
                                    )
                                },
                            )
                        modelPreview.setCaretPosition(0)
                    },
                    modality,
                )
        }
    }

    private fun formatModelPreview(models: List<SubscriptionProxyModel>): String {
        if (models.isEmpty()) {
            return message("settings.proxy.models.empty")
        }
        return models
            .groupBy { it.providerName }
            .entries
            .joinToString("\n\n") { (providerName, providerModels) ->
                buildString {
                    append(providerName).append('\n')
                    providerModels.forEach { model ->
                        append("  ").append(model.localId)
                        if (model.upstreamId != model.localId)
                            append(" -> ").append(model.upstreamId)
                        append("  [")
                            .append(model.supportedRoutes.joinToString { it.normalizedPath })
                            .append(']')
                        append('\n')
                    }
                }
                    .trimEnd()
            }
    }

    private fun loadProxyApiKeyField() {
        val store = OpenAiProxyApiKeyStore.getInstance()
        val cachedApiKey = store.cachedApiKey()
        savedProxyApiKey = cachedApiKey
        setProxyApiKeyText(cachedApiKey)

        val generation = proxyApiKeyLoadGeneration.incrementAndGet()
        val fieldValueAtRequest = proxyApiKey()
        proxyApiKeyLoading = cachedApiKey == null
        proxyApiKeyLoadError = null
        updateProxyApiKeyHint()
        val modality = ModalityState.stateForComponent(modalityComponentProvider() ?: this)
        ApplicationManager.getApplication().executeOnPooledThread {
            val result = runCatching { store.loadFreshBlocking() }
            ApplicationManager.getApplication()
                .invokeLater(
                    {
                        if (generation != proxyApiKeyLoadGeneration.get()) return@invokeLater
                        proxyApiKeyLoading = false
                        result.fold(
                            onSuccess = { apiKey ->
                                savedProxyApiKey = apiKey
                                val currentFieldValue = proxyApiKey()
                                if (currentFieldValue == fieldValueAtRequest) {
                                    setProxyApiKeyText(apiKey)
                                }
                            },
                            onFailure = { error ->
                                if (cachedApiKey == null) {
                                    proxyApiKeyLoadError =
                                        message(
                                            "settings.proxy.key.error",
                                            error.message ?: error::class.java.simpleName,
                                        )
                                }
                            },
                        )
                        updateProxyApiKeyHint()
                        updateProxyStatus()
                    },
                    modality,
                )
        }
    }

    private fun setProxyApiKeyText(apiKey: String?) {
        toggleProxyApiKeyVisibilityButton.isSelected = false
        proxyApiKeyField.text = apiKey.orEmpty()
    }

    // The server can generate the first key asynchronously after Apply.
    private fun showGeneratedKey() {
        if (proxyApiKeyLoading || savedProxyApiKey != null || proxyApiKey() != null) return
        if (!QuotaSettingsState.getInstance().openAiProxyEnabled) return
        val generated = OpenAiProxyApiKeyStore.getInstance().cachedApiKey() ?: return
        savedProxyApiKey = generated
        setProxyApiKeyText(generated)
    }

    private fun updateProxyApiKeyVisibility() {
        val visible = toggleProxyApiKeyVisibilityButton.isSelected
        proxyApiKeyField.echoChar = if (visible) 0.toChar() else hiddenProxyApiKeyEchoChar
        toggleProxyApiKeyVisibilityButton.apply {
            text = if (visible) message("settings.hide") else message("settings.show")
            toolTipText =
                if (visible) message("settings.proxy.key.hide")
                else message("settings.proxy.key.show")
            accessibleContext.accessibleName = toolTipText
        }
    }

    private fun updateProxyApiKeyHint() {
        val currentApiKey = proxyApiKey()
        val loadError = proxyApiKeyLoadError
        var isError = false
        val hint =
            when {
                proxyApiKeyLoading && currentApiKey == null -> message("settings.secret.loading")
                loadError != null -> {
                    isError = true
                    loadError
                }
                currentApiKey == null && savedProxyApiKey == null ->
                    message("settings.proxy.key.empty")
                !isProxyApiKeyModified() -> null
                currentApiKey == null ->
                    if (proxyEnabledCheckBox.isSelected) message("settings.proxy.key.replace")
                    else message("settings.secret.remove")
                else -> message("settings.secret.save")
            }
        proxyApiKeyHintLabel.foreground =
            if (isError) UIUtil.getErrorForeground() else UIUtil.getContextHelpForeground()
        proxyApiKeyHintLabel.text = wrappingHtml(hint.orEmpty())
        proxyApiKeyHintLabel.isVisible = hint != null
    }

    private fun selectedCompletionsModelId(): String {
        val item = (completionsModelCombo.selectedItem as? String)?.trim().orEmpty()
        return if (item == COMPLETIONS_OFF) "" else item
    }

    internal fun refreshCompletionsModelCombo(models: List<SubscriptionProxyModel>) {
        completionsModelLabels =
            models
                .filter {
                    it.providerId == QuotaProviderType.OPENAI_COMPATIBLE.id ||
                        it.providerId == QuotaProviderType.LITELLM.id
                }
                .associate { it.localId to "${it.providerName} · ${it.upstreamId}" }
        val eligible = models.filter(FimModels::isEligible).distinctBy { it.localId }
        val native = eligible.filter(FimModels::isNativeFimId).map { it.localId }.distinct()
        val generic = eligible.filterNot(FimModels::isNativeFimId).map { it.localId }.distinct()
        nativeCompletionsModelIds = native.toSet()
        val selected = selectedCompletionsModelId()
        val kept = selected.takeIf { it.isNotBlank() && it !in native && it !in generic }
        val choices = listOf(COMPLETIONS_OFF) + native + generic + listOfNotNull(kept)
        completionsGroupHeaders = buildMap {
            // A group that has no models keeps its heading out of the list.
            native.firstOrNull()?.let {
                put(it, ListSeparator(message("settings.model.completion.group.native")))
            }
            generic.firstOrNull()?.let {
                put(it, ListSeparator(message("settings.model.completion.group.adapted")))
            }
        }
        if (
            (0 until completionsModelCombo.itemCount).map(completionsModelCombo::getItemAt) !=
                choices
        ) {
            completionsModelCombo.model = DefaultComboBoxModel(choices.toTypedArray())
        }
        val target = selected.takeIf { it.isNotBlank() && it in choices } ?: COMPLETIONS_OFF
        completionsModelCombo.selectedItem = target
        updateFimModelWarning()
    }

    private fun testFim() {
        FimTestDialog(this, ::captureTestSettings).show()
    }

    internal fun captureTestSettings(): ProxyTestSettings {
        val draft = testSettingsProvider()
        draft.settings.openAiProxyEnabled = proxyEnabledCheckBox.isSelected
        applyProviderSelections(draft.settings)
        applyCompletionsSettings(draft.settings)
        return draft
    }

    private fun updateFimModelWarning() {
        val selected = selectedCompletionsModelId()
        if (selected.isBlank() || selected in nativeCompletionsModelIds) {
            completionsModelWarning.setExplainer(
                message("settings.model.completion.warning.title"),
                null,
            )
            return
        }
        completionsModelWarning.setExplainer(
            message("settings.model.completion.warning.title"),
            message("settings.model.completion.warning"),
        )
    }

    private var inspectedBaseUrl: String? = null

    private fun updateFimSetupStatus() {
        val url =
            draftBaseUrl()?.takeIf {
                isShowing &&
                    proxyEnabledCheckBox.isSelected &&
                    selectedCompletionsModelId().isNotBlank()
            }
        if (inspectedBaseUrl == url) return
        inspectedBaseUrl = url
        fimSetupStatusLabel.isVisible = false
        if (url == null || !AiCompletionSetupInspector.isAiAssistantEnabled()) return
        val modality = ModalityState.stateForComponent(modalityComponentProvider() ?: this)
        ApplicationManager.getApplication().executeOnPooledThread {
            val report = AiCompletionSetupInspector.inspect(url, CompletionsConfig.FIM_ALIAS_ID)
            ApplicationManager.getApplication()
                .invokeLater(
                    {
                        if (url != inspectedBaseUrl) return@invokeLater
                        val ready =
                            report.baseUrlFound && report.modelFound && report.issues.isEmpty()
                        fimSetupStatusLabel.text =
                            statusDotHtml(
                                report.summary,
                                if (ready) AuthStatusKind.CONNECTED else AuthStatusKind.PENDING,
                            )
                        fimSetupStatusLabel.isVisible = true
                    },
                    modality,
                )
        }
    }

    private fun openRequestLogs() {
        val logDir = OpenAiProxyService.getInstance().requestLogDir()
        if (!Files.isDirectory(logDir)) {
            setLogsStatus(message("settings.proxy.logs.empty"), false)
            return
        }
        if (!Desktop.isDesktopSupported()) {
            setLogsStatus(message("settings.proxy.logs.manual", logDir), true)
            return
        }
        runCatching { Desktop.getDesktop().open(logDir.toFile()) }
            .onFailure { error ->
                setLogsStatus(
                    message(
                        "settings.proxy.logs.error",
                        error.message ?: error::class.java.simpleName,
                    ),
                    true,
                )
            }
            .onSuccess {
                setLogsStatus(message("settings.proxy.logs.opened", compactPath(logDir)), false)
            }
    }

    private fun setLogsStatus(text: String, error: Boolean) {
        logsStatusLabel.text = wrappingHtml(text)
        logsStatusLabel.foreground =
            if (error) UIUtil.getErrorForeground() else UIUtil.getContextHelpForeground()
        logsStatusLabel.isVisible = true
    }

    private fun compactPath(path: Path): String {
        val value = path.toString()
        val home = System.getProperty("user.home") ?: return value
        return if (value.startsWith(home)) "~" + value.removePrefix(home) else value
    }

    private fun onDocumentChange(field: JTextComponent, action: () -> Unit) {
        field.document.addDocumentListener(
            object : DocumentAdapter() {
                override fun textChanged(e: DocumentEvent) = action()
            },
        )
    }

    private fun setProxyStatus(text: String, state: ProxyRunState) {
        proxyStatusLabel.text = statusDotHtml(text, state.colorHex)
        proxyStatusLabel.isVisible = true
    }

    private enum class ProxyRunState(val colorHex: String) {
        RUNNING("#4CAF50"),
        OFF("#9E9E9E"),
        PENDING("#FFC107"),
        ERROR("#F44336"),
    }

    companion object {
        private const val PROXY_STATUS_REFRESH_MILLIS = 2_000
        private const val COMPLETIONS_OFF = "-"
    }
}

internal class FimTestDialog(
    parent: JComponent,
    private val prepare: () -> ProxyTestSettings,
) : DialogWrapper(parent, true) {
    private val task = TestDialogTask { isDisposed }
    private val statusIcon = JBLabel()
    private val statusLabel = JBLabel().apply { font = font.deriveFont(Font.BOLD) }
    private val latencyLabel = JBLabel().apply { foreground = UIUtil.getContextHelpForeground() }
    private val sampleSlot = slot()
    private val insertSlot = slot()
    private val resultSlot = slot()
    private val detailSlot = slot()
    private val abortAction =
        object : DialogWrapperAction(message("modelTest.action.abort")) {
            override fun doAction(event: ActionEvent) {
                abort()
            }
        }
    private val retryAction =
        object : DialogWrapperAction(message("modelTest.action.retry")) {
            override fun doAction(event: ActionEvent) {
                start()
            }
        }

    init {
        title = message("modelTest.completion.title")
        setOKButtonText(message("modelTest.action.close"))
        init()
        start()
    }

    override fun createCenterPanel(): JComponent {
        return panel {
            row {
                cell(statusIcon)
                cell(statusLabel)
                cell(latencyLabel)
            }
            group(message("modelTest.completion.sample")) {
                row { cell(sampleSlot).resizableColumn().align(AlignX.FILL) }
            }
            group(message("modelTest.completion.inserted")) {
                row { cell(insertSlot).resizableColumn().align(AlignX.FILL) }
            }
            group(message("modelTest.completion.result")) {
                row { cell(resultSlot).resizableColumn().align(AlignX.FILL) }
            }
            row { cell(detailSlot).resizableColumn().align(AlignX.FILL) }
        }
            .apply { preferredSize = Dimension(JBUI.scale(520), JBUI.scale(480)) }
    }

    override fun createActions(): Array<Action> = arrayOf(abortAction, retryAction, okAction)

    override fun dispose() {
        task.cancel()
        super.dispose()
    }

    private fun start() {
        showRunning()
        val draft =
            try {
                prepare()
            } catch (failure: Exception) {
                if (TestDialogTask.isCancellation(failure)) throw failure
                showResult(
                    CompletionsFimTestResult(
                        false,
                        message("modelTest.failed"),
                        detail = failure.message,
                    ),
                )
                return
            }
        task.start { gen -> runGeneration(gen, draft) }
    }

    private fun abort() {
        task.cancel()
        showAborted()
    }

    private fun runGeneration(gen: Int, draft: ProxyTestSettings) {
        val result =
            try {
                draft.testCompletion()
            } catch (failure: Exception) {
                if (TestDialogTask.isCancellation(failure)) throw failure
                CompletionsFimTestResult(
                    false,
                    message("modelTest.failed"),
                    detail = failure.message,
                )
            }
        if (!isActive(gen) || Thread.currentThread().isInterrupted) return
        task.onEdt(gen) { showResult(result) }
    }

    private fun showRunning() {
        statusIcon.icon = AnimatedIcon.Default.INSTANCE
        statusLabel.text = message("modelTest.status.running")
        latencyLabel.text = ""
        latencyLabel.isVisible = false
        replace(sampleSlot, codeBlock(CompletionsFimTester.SAMPLE_WITH_CURSOR.trimEnd()))
        replace(insertSlot, note(message("modelTest.waiting")))
        replace(resultSlot, note(message("modelTest.waiting")))
        clear(detailSlot)
        abortAction.isEnabled = true
        retryAction.isEnabled = false
    }

    private fun showResult(result: CompletionsFimTestResult) {
        statusIcon.icon = if (result.ok) AllIcons.General.InspectionsOK else AllIcons.General.Error
        statusLabel.text = result.status
        latencyLabel.text = result.elapsedMs?.let { message("modelTest.latency", it) }.orEmpty()
        latencyLabel.isVisible = result.elapsedMs != null
        result.sample?.let { replace(sampleSlot, codeBlock(it)) }
        if (result.insert != null) replace(insertSlot, codeBlock(result.insert))
        else replace(insertSlot, note(message("modelTest.completion.noInsert")))
        if (result.assembled != null) replace(resultSlot, codeBlock(result.assembled))
        else clear(resultSlot)
        showDetail(result.detail)
        abortAction.isEnabled = false
        retryAction.isEnabled = true
    }

    private fun showAborted() {
        statusIcon.icon = AllIcons.Actions.Cancel
        statusLabel.text = message("modelTest.status.aborted")
        latencyLabel.isVisible = false
        replace(insertSlot, note(message("modelTest.aborted")))
        clear(resultSlot)
        clear(detailSlot)
        abortAction.isEnabled = false
        retryAction.isEnabled = true
    }

    private fun showDetail(detail: String?) {
        if (detail.isNullOrBlank()) {
            clear(detailSlot)
            return
        }
        val html = QuotaUiUtil.escapeHtml(detail).replace("\n", "<br>")
        replace(detailSlot, JBLabel("<html><body style='width: 460px'>$html</body></html>"))
    }

    private fun isActive(gen: Int) = task.isActive(gen)

    private fun codeBlock(text: String): JComponent =
        TestDialogUi.codeBlock(text, height = 96, wrapWords = false)

    private fun note(text: String) = TestDialogUi.note(text)

    private fun replace(slot: JPanel, component: JComponent) = TestDialogUi.replace(slot, component)

    private fun clear(slot: JPanel) = TestDialogUi.clear(slot)

    private fun slot() = TestDialogUi.slot()
}

package de.moritzf.quota.idea.settings

import com.intellij.icons.AllIcons
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.util.IconLoader
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPasswordField
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.MAX_LINE_LENGTH_WORD_WRAP
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import com.intellij.util.ui.components.BorderLayoutPanel
import de.moritzf.proxy.subscription.SubscriptionModelCatalog
import de.moritzf.proxy.subscription.SubscriptionProxyModel
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.openai.OpenAiProxyApiKeyStore
import de.moritzf.quota.idea.openai.OpenAiProxyService
import java.awt.Desktop
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.event.HierarchyEvent
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicLong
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
    private var savedProxyApiKey: String? = null
    private var proxyApiKeyLoading = false
    private var proxyApiKeyLoadError: String? = null

    init {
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

    override fun addNotify() {
        super.addNotify()
        updateProxyStatus()
        proxyStatusRefreshTimer.start()
    }

    override fun removeNotify() {
        proxyStatusRefreshTimer.stop()
        modelPreviewGeneration.incrementAndGet()
        super.removeNotify()
    }

    fun updateFields() {
        val settings = QuotaSettingsState.getInstance()
        proxyEnabledCheckBox.isSelected = settings.openAiProxyEnabled
        proxyLogRequestsCheckBox.isSelected = settings.openAiProxyLogRequests
        proxyPortField.text = OpenAiProxyService.sanitizePort(settings.openAiProxyPort).toString()
        loadProxyApiKeyField()
        updateProviderControls(resetSelections = true)
        if (isShowing) refreshModelPreviewAsync()
        updateProxyStatus()
    }

    fun refreshAfterApply() {
        toggleProxyApiKeyVisibilityButton.isSelected = false
        val settings = QuotaSettingsState.getInstance()
        proxyPortField.text = settings.openAiProxyPort.toString()
        updateProviderControls(resetSelections = true)
        updateProxyApiKeyHint()
        updateProxyStatus()
        if (isShowing) refreshModelPreviewAsync()
    }

    internal fun draftBaseUrl(): String? =
        proxyPortField.number?.let(OpenAiProxyService::localBaseUrl)

    fun applyTo(state: QuotaSettingsState) {
        val port = proxyPortField.requireNumber()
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
            isProviderSelectionModified(state)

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
        updateProviderControls()
        updateProxyStatus()
        refreshModelPreviewAsync()
    }

    private fun updateProxyControlsEnabled() {
        copyProxyBaseUrlButton.isEnabled = proxyPortField.number != null
        copyProxyApiKeyButton.isEnabled = proxyApiKey() != null
        if (!copyProxyApiKeyButton.isEnabled) toggleProxyApiKeyVisibilityButton.isSelected = false
        toggleProxyApiKeyVisibilityButton.isEnabled = copyProxyApiKeyButton.isEnabled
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
            val result = runCatching { SubscriptionModelCatalog(draft.providers()).proxyModels() }
            ApplicationManager.getApplication()
                .invokeLater(
                    {
                        if (generation != modelPreviewGeneration.get()) return@invokeLater
                        modelPreview.text =
                            result.fold(
                                onSuccess = ::formatModelPreview,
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
    }
}

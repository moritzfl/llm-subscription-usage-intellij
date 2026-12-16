package de.moritzf.quota.idea.settings

import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPasswordField
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.MAX_LINE_LENGTH_WORD_WRAP
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.UIUtil
import de.moritzf.quota.compatible.CompatibleEndpoint
import de.moritzf.quota.compatible.proxy.CompatibleSubscriptionProxyProvider
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.compatible.CompatibleApiKeyStore
import de.moritzf.quota.idea.compatible.isCompatibleConnection
import de.moritzf.quota.litellm.LiteLlmResponseException
import de.moritzf.quota.shared.DocumentModels
import javax.swing.DefaultComboBoxModel
import javax.swing.JButton
import javax.swing.Timer
import javax.swing.event.DocumentEvent

internal class CompatibleSettingsPanel(
    private val loadKey: (String) -> String? = {
        CompatibleApiKeyStore.forAccount(it).loadBlocking()
    },
    private val saveKey: (String, String?) -> Unit = { id, key ->
        CompatibleApiKeyStore.forAccount(id).save(key)
    },
    executor: java.util.concurrent.Executor =
        com.intellij.util.concurrency.AppExecutorUtil.getAppExecutorService(),
    dispatch: (() -> Unit) -> Unit = { javax.swing.SwingUtilities.invokeLater(it) },
) : ProviderSettingsPanel(), Disposable {
    val baseUrlField =
        JBTextField().apply {
            emptyText.text = "https://api.example.com/v1"
            columns = 1
        }
    val modelIdsField = JBTextArea(3, 25)
    override val validationTarget
        get() = baseUrlField

    val apiKeyField = JBPasswordField().apply { columns = 1 }
    val status = JBLabel()
    private val keyHint = JBLabel().apply { minimumSize = java.awt.Dimension(0, 16) }
    val modelCombo = ComboBox<String>().apply { prototypeDisplayValue = "select-a-model-to-test" }
    val refreshButton =
        JButton(message("settings.compatible.refresh"), AllIcons.Actions.Refresh).apply {
            addActionListener { refreshModels() }
        }
    val testButton =
        ModelTestButton(message("modelTest.chat.title"), message("modelTest.chat.tooltip")).apply {
            addActionListener { testModel() }
        }
    val visionModel = VisionModelCombo(groupUnverified = true)
    val documentModel = DocumentModelCombo(DocumentModels.OFF, vision = true)
    val visionTest =
        VisionTestButton(
            visionModel,
            { this },
            prepare = ::prepareVisionTest,
        )
    val documentTest =
        DocumentTestButton(
            { documentModel.selected().orEmpty() },
            { this },
            documentModel.combo,
            prepare = ::prepareDocumentTest,
        )
    val budgetStatus = JBLabel().apply { isVisible = false }
    private var checkingBudget = false
    private val budgetButton =
        JButton(message("settings.litellm.check")).apply {
            addActionListener {
                if (checkingBudget) {
                    budgetTask.cancel()
                    showBudget(message("settings.litellm.canceled"))
                } else checkBudget()
            }
        }
    private val cancelButton =
        JButton(message("settings.compatible.cancel")).apply {
            addActionListener {
                cancelModelRequest()
                setStatus(message("settings.compatible.canceled"))
            }
        }
    private val requestTask = TestDialogTask(executor, dispatch, ownerDisposed = { inactive() })
    private val budgetTask = TestDialogTask(executor, dispatch, ownerDisposed = { inactive() })
    private val keyTask = TestDialogTask(executor, dispatch, ownerDisposed = { inactive() })
    private val refreshTimer = Timer(700) { refreshModels() }.apply { isRepeats = false }

    private data class KeyDraft(var saved: String?, var value: String?)

    private val keys = mutableMapOf<String, KeyDraft>()
    private var shownAccountId = ""
    private var updating = false
    private var disposed = false
    private var discovered = emptyList<String>()
    private var declaredVision = emptyList<String>()
    private var busy = false
    private var keyLoadError: String? = null
    private var manualGroup: com.intellij.ui.dsl.builder.CollapsibleRow? = null
    private var responseRow: com.intellij.ui.dsl.builder.Row? = null

    init {
        modelCombo.shrinkable()
        modelCombo.renderModels()
        installForm(
            panel {
                row(message("settings.proxy.url")) {
                    cell(baseUrlField).align(AlignX.FILL).resizableColumn()
                }
                row { comment(message("settings.compatible.url.help"), MAX_LINE_LENGTH_WORD_WRAP) }
                row(message("settings.proxy.key")) {
                    cell(apiKeyField).align(AlignX.FILL).resizableColumn()
                    cell(budgetButton)
                }
                row { statusCell(keyHint) }
                row { statusCell(budgetStatus) }
            },
            panel {
                group(message("settings.compatible.group.models")) {
                    row {
                        cell(refreshButton)
                        cell(cancelButton)
                    }
                    row { statusCell(status) }
                    row(message("settings.compatible.chat")) {
                        cell(modelCombo).align(AlignX.FILL).resizableColumn()
                        cell(testButton)
                    }
                    row { comment(message("modelTest.chat.tooltip"), MAX_LINE_LENGTH_WORD_WRAP) }
                }
                group(message("settings.compatible.group.media")) {
                    documentModelRow(
                        documentModel.combo,
                        documentTest,
                        documentModel.warning,
                        nativePdf = true,
                    )
                    visionModelRow(visionModel, visionTest)
                }
                manualGroup =
                    collapsibleGroup(message("settings.compatible.group.modelIds")) {
                            row {
                                comment(
                                    message("settings.compatible.manual.help"),
                                    MAX_LINE_LENGTH_WORD_WRAP,
                                )
                            }
                            row {
                                cell(JBScrollPane(modelIdsField))
                                    .align(AlignX.FILL)
                                    .resizableColumn()
                            }
                        }
                        .apply { expanded = false }
                row {
                    comment(
                        message("settings.compatible.proxy.help"),
                        MAX_LINE_LENGTH_WORD_WRAP,
                    )
                }
                row { cell(proxySettingsLinkHost()).align(AlignX.FILL).resizableColumn() }
                responseRow =
                    row {
                            cell(quotaResponse).align(AlignX.FILL).resizableColumn()
                        }
                        .visible(false)
            },
        )
        val listener =
            object : DocumentAdapter() {
                override fun textChanged(e: DocumentEvent) {
                    if (updating || inactive()) return
                    if (e.document === apiKeyField.document)
                        keys[shownAccountId]?.value = currentKey()
                    cancelModelRequest()
                    discovered = emptyList()
                    declaredVision = emptyList()
                    if (e.document !== modelIdsField.document) {
                        budgetTask.cancel()
                        showBudget(null)
                        quotaResponse.showResponse(null, null)
                        updateResponseArea()
                    }
                    updateModelChoices()
                    updateStatus()
                    val error = endpointError()
                    setStatus(
                        error
                            ?: if (currentKey() == null) message("modelTest.enterApiKey")
                            else message("settings.compatible.ready"),
                        error != null && baseUrlField.text.isNotBlank(),
                    )
                    if (e.document === modelIdsField.document) refreshTimer.restart()
                }
            }
        baseUrlField.document.addDocumentListener(listener)
        apiKeyField.document.addDocumentListener(listener)
        modelIdsField.document.addDocumentListener(listener)
        modelCombo.addActionListener { updateButtons() }
        visionModel.combo.addActionListener { updateButtons() }
        documentModel.combo.addActionListener { updateButtons() }
        // Do not send partial URLs/keys while typing. Discover when the edited field is left.
        val focusListener =
            object : java.awt.event.FocusAdapter() {
                override fun focusLost(e: java.awt.event.FocusEvent) {
                    if (!inactive() && !busy) refreshTimer.restart()
                }
            }
        baseUrlField.addFocusListener(focusListener)
        apiKeyField.addFocusListener(focusListener)
        baseUrlField.addActionListener { refreshModels() }
        apiKeyField.addActionListener { refreshModels() }
    }

    override fun updateFields() {
        cancelRequests()
        val account = boundAccount?.takeIf { it.providerType().isCompatibleConnection() } ?: return
        shownAccountId = account.id
        updating = true
        baseUrlField.text = account.extra(ProviderAccount.EXTRA_COMPATIBLE_BASE_URL).orEmpty()
        modelIdsField.text = account.extra(ProviderAccount.EXTRA_COMPATIBLE_MODELS).orEmpty()
        apiKeyField.text = ""
        manualGroup?.expanded = modelIdsField.text.isNotBlank()
        keyLoadError = null
        discovered = emptyList()
        declaredVision = emptyList()
        visionModel.show(
            account.extra(ProviderAccount.EXTRA_VISION_MODEL),
            listOfNotNull(account.extra(ProviderAccount.EXTRA_VISION_MODEL)),
        )
        documentModel.show(
            account.extra(ProviderAccount.EXTRA_DOCUMENT_MODEL),
            listOfNotNull(account.extra(ProviderAccount.EXTRA_DOCUMENT_MODEL)),
        )
        budgetButton.isVisible = account.providerType() == QuotaProviderType.LITELLM
        responseRow?.visible(budgetButton.isVisible)
        quotaResponse.showResponse(null, null)
        val cached = keys[account.id]
        apiKeyField.isEnabled = cached != null
        apiKeyField.text = cached?.value.orEmpty()
        updating = false
        updateModelChoices()
        updateStatus()
        setStatus(message("settings.compatible.setup"))
        if (cached != null) {
            refreshTimer.restart()
        } else {
            keyTask.start { gen ->
                try {
                    val value = loadKey(account.id)
                    keyTask.onEdt(gen) {
                        keys[account.id] = KeyDraft(value, value)
                        updating = true
                        apiKeyField.text = value.orEmpty()
                        apiKeyField.isEnabled = true
                        updating = false
                        updateStatus()
                        updateResponseArea()
                        refreshTimer.restart()
                    }
                } catch (failure: Exception) {
                    if (TestDialogTask.isCancellation(failure)) return@start
                    keyTask.onEdt(gen) {
                        keyLoadError = message("settings.compatible.key.error")
                        updateStatus()
                        setStatus("")
                    }
                }
            }
        }
    }

    override fun updateStatus() {
        keyHint.text =
            wrappingHtml(
                when {
                    keyLoadError != null -> keyLoadError!!
                    keys[shownAccountId] == null -> message("settings.secret.loading")
                    keys[shownAccountId]?.let { it.saved != it.value && it.value == null } ==
                        true -> message("settings.secret.remove")
                    keys[shownAccountId]?.let { it.saved != it.value } == true ->
                        message("settings.secret.save")
                    currentKey() != null -> message("settings.secret.stored")
                    else -> message("modelTest.enterApiKey")
                },
            )
        keyHint.foreground =
            if (keyLoadError != null) UIUtil.getErrorForeground()
            else UIUtil.getContextHelpForeground()
        updateButtons()
        refreshApplyNote()
    }

    // The quota refresh action targets the saved connection; Check key budget uses the draft.
    private fun hasBudgetDraft(): Boolean {
        val account =
            boundAccount?.takeIf { it.providerType() == QuotaProviderType.LITELLM } ?: return false
        val key = keys[account.id] ?: return false
        val saved = QuotaSettingsState.getInstance().account(account.id)
        return key.value != key.saved ||
            saved?.extra(ProviderAccount.EXTRA_COMPATIBLE_BASE_URL)?.trimEnd('/') !=
                baseUrlField.text.trim().trimEnd('/')
    }

    override fun refreshApplyNote() {
        if (hasBudgetDraft())
            quotaResponse.updateRefreshTarget("", message("settings.litellm.draft"))
        else super.refreshApplyNote()
    }

    override fun updateResponseArea() {
        if (
            boundAccount?.providerType() == QuotaProviderType.LITELLM &&
                keys[shownAccountId] != null &&
                !hasBudgetDraft()
        )
            super.updateResponseArea()
    }

    override fun writeAccountFields(account: ProviderAccount) {
        if (account.id != shownAccountId) return
        account.setExtra(
            ProviderAccount.EXTRA_COMPATIBLE_BASE_URL,
            baseUrlField.text.trim().trimEnd('/'),
        )
        account.setExtra(
            ProviderAccount.EXTRA_COMPATIBLE_MODELS,
            CompatibleEndpoint.parseModelIds(modelIdsField.text).joinToString("\n"),
        )
        keys[account.id]?.value = currentKey()
        account.setExtra(ProviderAccount.EXTRA_VISION_MODEL, visionModel.storedValue())
        account.setExtra(ProviderAccount.EXTRA_DOCUMENT_MODEL, documentModel.storedValue())
    }

    override fun accountFieldsModified(
        account: ProviderAccount,
        saved: ProviderAccount?,
        state: QuotaSettingsState,
    ): Boolean = differsFrom(saved ?: account)

    fun differsFrom(account: ProviderAccount): Boolean =
        baseUrlField.text.trim().trimEnd('/') !=
            account.extra(ProviderAccount.EXTRA_COMPATIBLE_BASE_URL).orEmpty() ||
            CompatibleEndpoint.parseModelIds(modelIdsField.text) !=
                CompatibleEndpoint.parseModelIds(
                    account.extra(ProviderAccount.EXTRA_COMPATIBLE_MODELS).orEmpty(),
                ) ||
            visionModel.differs(account.extra(ProviderAccount.EXTRA_VISION_MODEL)) ||
            documentModel.differs(account.extra(ProviderAccount.EXTRA_DOCUMENT_MODEL))

    override fun secretsModified(keptIds: Set<String>): Boolean = keys.any { (id, draft) ->
        id in keptIds && draft.value != draft.saved
    }

    override fun pendingSecretWrites(keptIds: Set<String>): List<SecretWrite> =
        keys
            .filter { (id, draft) -> id in keptIds && draft.value != draft.saved }
            .map { (id, draft) ->
                val value = draft.value
                SecretWrite(
                    id,
                    write = { saveKey(id, value) },
                    onSaved = {
                        draft.saved = value
                        keys.keys.retainAll(keptIds)
                        updateStatus()
                    },
                )
            }

    override fun discardSecretDrafts() {
        super.discardSecretDrafts()
        cancelRequests()
        keys.clear()
        updating = true
        apiKeyField.text = ""
        updating = false
    }

    private fun cancelModelRequest() {
        requestTask.cancel()
        refreshTimer.stop()
        busy = false
    }

    fun cancelRequests() {
        cancelModelRequest()
        keyTask.cancel()
        budgetTask.cancel()
        showBudget(null)
        updateButtons()
    }

    override fun dispose() {
        disposed = true
        discardSecretDrafts()
        apiKeyField.text = ""
    }

    private fun inactive() =
        disposed ||
            boundAccount?.id != shownAccountId ||
            !boundAccount?.providerType().isCompatibleConnection()

    private fun currentKey() = String(apiKeyField.password).trim().takeIf(String::isNotEmpty)

    private fun provider(): CompatibleSubscriptionProxyProvider {
        val endpoint = draftEndpoint()
        val key = currentKey()
        require(key != null) { message("modelTest.enterApiKey") }
        return CompatibleSubscriptionProxyProvider(
            shownAccountId,
            boundAccount?.name.orEmpty(),
            endpoint,
            { key },
        )
    }

    private fun draftEndpoint() =
        CompatibleEndpoint.parse(baseUrlField.text, modelIdsField.text)
            .copy(
                liteLlm = boundAccount?.providerType() == QuotaProviderType.LITELLM,
                visionModel = visionModel.storedValue(),
                documentModel = documentModel.storedValue(),
            )

    override fun testConnection(): ProviderTestConnection =
        ProviderTestConnection(
            checkNotNull(boundAccount).snapshot().also(::writeAccountFields),
            if (apiKeyField.isEnabled) currentKey().orEmpty() else null,
        )

    internal fun prepareVisionTest(model: String): VisionTestExecution =
        prepareVisionTest(
            de.moritzf.quota.idea.mcp.VisionProvider.entries.first {
                it.providerType == boundAccount?.providerType()
            },
            model,
        )

    internal fun prepareDocumentTest(model: String): DocumentTestExecution =
        prepareDocumentTest(
            de.moritzf.quota.idea.mcp.DocumentToMarkdownProvider.entries.first {
                it.providerType == boundAccount?.providerType()
            },
            model,
        )

    private fun showBudget(text: String?, running: Boolean = false, error: Boolean = false) {
        checkingBudget = running
        budgetButton.text =
            if (running) message("settings.litellm.cancel") else message("settings.litellm.check")
        budgetStatus.text = text?.let(::wrappingHtml).orEmpty()
        budgetStatus.isVisible = text != null
        budgetStatus.foreground =
            if (error) UIUtil.getErrorForeground() else UIUtil.getLabelForeground()
    }

    private fun checkBudget() {
        val endpoint = draftEndpoint()
        val key = currentKey() ?: return
        showBudget(message("settings.litellm.checking"), running = true)
        budgetTask.start { gen ->
            try {
                val quota = de.moritzf.quota.litellm.LiteLlmClient(endpoint).quota(key)
                budgetTask.onEdt(gen) {
                    quotaResponse.showResponse(quota.rawJson, null)
                    showBudget(
                        when {
                            quota.blocked -> quota.budgetText()
                            quota.hasUsageState() ->
                                message("settings.litellm.budget", quota.budgetText())
                            else -> message("quota.litellm.unavailable")
                        },
                        error = quota.blocked,
                    )
                }
            } catch (failure: Exception) {
                if (TestDialogTask.isCancellation(failure)) return@start
                budgetTask.onEdt(gen) {
                    val reason = failureMessage(failure)
                    quotaResponse.showResponse(
                        (failure as? LiteLlmResponseException)?.rawResponse,
                        reason,
                    )
                    showBudget(reason, error = true)
                }
            }
        }
    }

    private fun refreshModels() {
        if (inactive() || busy || !apiKeyField.isEnabled) return
        refreshTimer.stop()
        val provider =
            try {
                provider()
            } catch (failure: IllegalArgumentException) {
                setStatus(failure.message.orEmpty(), baseUrlField.text.isNotBlank())
                return
            }
        val manual = CompatibleEndpoint.parseModelIds(modelIdsField.text)
        if (manual.isNotEmpty()) {
            requestTask.cancel()
            updateModelChoices()
            setStatus(message("settings.compatible.manual", manual.size))
            return
        }
        busy = true
        setStatus(message("settings.proxy.models.loading"))
        requestTask.start { gen ->
            try {
                val details = provider.discoverModelDetails()
                val models = details.map { it.id }
                requestTask.onEdt(gen) {
                    busy = false
                    discovered = models
                    declaredVision = details.filter { it.supportsVision == true }.map { it.id }
                    if (models.isEmpty()) manualGroup?.expanded = true
                    updateModelChoices()
                    setStatus(
                        if (models.isEmpty()) message("settings.compatible.empty")
                        else message("settings.compatible.available", models.size),
                    )
                }
            } catch (failure: Exception) {
                if (TestDialogTask.isCancellation(failure)) return@start
                requestTask.onEdt(gen) {
                    busy = false
                    manualGroup?.expanded = true
                    setStatus(failureMessage(failure), true)
                }
            }
        }
    }

    private fun testModel() {
        refreshTimer.stop()
        val model = modelCombo.selectedItem as? String ?: return
        val provider =
            try {
                provider()
            } catch (failure: IllegalArgumentException) {
                setStatus(failure.message.orEmpty(), true)
                return
            }
        busy = true
        setStatus(message("modelTest.chat.running", model))
        requestTask.start { gen ->
            try {
                val start = System.nanoTime()
                val reply = provider.testModel(model)
                val elapsed = (System.nanoTime() - start) / 1_000_000
                requestTask.onEdt(gen) {
                    busy = false
                    setStatus(message("modelTest.chat.success", model, elapsed, reply))
                }
            } catch (failure: Exception) {
                if (TestDialogTask.isCancellation(failure)) return@start
                requestTask.onEdt(gen) {
                    busy = false
                    setStatus(failureMessage(failure), true)
                }
            }
        }
    }

    private fun updateModelChoices() {
        val selected = modelCombo.selectedItem
        val models = CompatibleEndpoint.parseModelIds(modelIdsField.text).ifEmpty { discovered }
        modelCombo.model = DefaultComboBoxModel(models.toTypedArray())
        if (selected in models) modelCombo.selectedItem = selected
        val visionSelected = visionModel.selected()
        val documentSelected = documentModel.selected()
        val choices =
            (models + listOfNotNull(visionSelected, documentSelected))
                .filter { it != DocumentModels.OFF }
                .distinct()
        visionModel.show(
            visionSelected,
            declaredVision.filter { it in choices },
            choices.filter { it !in declaredVision },
        )
        documentModel.show(documentSelected, choices)
        updateButtons()
    }

    private fun updateButtons() {
        val ready = apiKeyField.isEnabled && currentKey() != null && endpointError() == null
        refreshButton.isEnabled = !busy && ready
        testButton.isEnabled = refreshButton.isEnabled && modelCombo.selectedItem != null
        modelCombo.isEnabled = !busy && modelCombo.itemCount > 0
        cancelButton.isVisible = busy
        visionTest.isEnabled =
            refreshButton.isEnabled &&
                visionModel.selected().let { !it.isNullOrBlank() && it != DocumentModels.OFF }
        documentTest.isEnabled =
            refreshButton.isEnabled &&
                documentModel.selected().let { !it.isNullOrBlank() && it != DocumentModels.OFF }
        budgetButton.isEnabled = ready
    }

    private fun endpointError(): String? =
        try {
            CompatibleEndpoint.parse(baseUrlField.text, modelIdsField.text)
            null
        } catch (failure: IllegalArgumentException) {
            failure.message
        }

    private fun setStatus(text: String, error: Boolean = false) {
        status.text = wrappingHtml(text)
        status.toolTipText = text
        status.foreground =
            if (error) UIUtil.getErrorForeground() else UIUtil.getContextHelpForeground()
        updateButtons()
    }

    private fun failureMessage(failure: Exception): String =
        when (failure) {
            is java.net.http.HttpTimeoutException -> message("settings.compatible.timeout")
            is java.net.ConnectException -> message("settings.compatible.unreachable")
            is java.net.UnknownHostException -> message("settings.compatible.hostname")
            is IllegalStateException -> failure.message ?: message("settings.compatible.failed")
            else -> message("settings.compatible.failed")
        }
}

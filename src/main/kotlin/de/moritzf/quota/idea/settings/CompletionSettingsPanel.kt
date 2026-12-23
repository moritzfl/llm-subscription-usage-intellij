package de.moritzf.quota.idea.settings

import com.intellij.ide.DataManager
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.popup.ListSeparator
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.CollapsibleRow
import com.intellij.ui.dsl.builder.MAX_LINE_LENGTH_WORD_WRAP
import com.intellij.ui.dsl.builder.Row
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.UIUtil
import de.moritzf.proxy.fim.CompletionsConfig
import de.moritzf.proxy.fim.FimModels
import de.moritzf.proxy.subscription.SubscriptionProxyModel
import de.moritzf.quota.idea.common.ProviderCatalog
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.compatible.isCompatibleConnection
import de.moritzf.quota.idea.completion.CompletionFormat
import javax.swing.DefaultComboBoxModel
import javax.swing.JButton
import javax.swing.event.DocumentEvent

internal class CompletionSettingsPanel(
    private val capture: () -> ProxyTestSettings,
    openAccounts: (String) -> Unit,
    private val discovery: TestDialogTask = TestDialogTask(),
    private val checks: TestDialogTask = TestDialogTask(),
    private val inspect: (Project?) -> CompletionSetupCheck = { CompletionSetupCheck.inspect(it) },
) {
    private var updating = false
    private var accounts = emptyMap<String, String>()
    private var customAccounts = emptySet<String>()
    private var models = emptyMap<String, SubscriptionProxyModel>()
    private var headings = emptyMap<String, ListSeparator>()
    private var preferences = InlinePreferences()
    private var loading = false
    private var discoveryFailed = false
    private var lastAccount = ""
    private var lastModel = ""
    private val defaults = CompletionProfile()
    private val enabled = JBCheckBox(message("settings.completion.enable"))
    private val account = ComboBox<String>().shrinkable()
    private val model = ComboBox<String>().shrinkable()
    private val format =
        ComboBox(CompletionFormat.entries.map { it.name }.toTypedArray()).shrinkable()
    private val status = JBLabel().apply { foreground = UIUtil.getContextHelpForeground() }
    private val input =
        ProxyNumberField(
            message("settings.completion.input"),
            CompletionProfile.INPUT_RANGE,
            defaults.inputTokens,
        )
    private val output =
        ProxyNumberField(
            message("settings.completion.tokens"),
            CompletionsConfig.MIN_OUTPUT_TOKENS..CompletionsConfig.MAX_OUTPUT_TOKENS,
            defaults.outputTokens,
        )
    private val rpm =
        ProxyNumberField(
            message("settings.completion.rpm"),
            CompletionsConfig.MIN_REQUESTS_PER_MINUTE..CompletionsConfig.MAX_REQUESTS_PER_MINUTE,
            defaults.requestsPerMinute,
        )
    private val timeout =
        ProxyNumberField(
            message("settings.completion.timeout"),
            CompletionProfile.TIMEOUT_RANGE,
            defaults.timeoutSeconds,
        )
    private val fields = listOf(input, output, rpm, timeout)
    private val priority = JBCheckBox(message("settings.completion.priority"))
    private val test =
        JButton(message("modelTest.completion.title")).apply {
            toolTipText = message("modelTest.completion.tooltip")
        }
    private val refresh = JButton(message("settings.compatible.refresh"))
    private val check =
        JButton(message("settings.completion.check")).apply {
            toolTipText = message("settings.completion.check.help")
        }
    private val report = CompletionSetupReport()
    private lateinit var reportRow: Row
    private lateinit var popupLink: Row
    private lateinit var advanced: CollapsibleRow
    private lateinit var schemaRow: Row
    private lateinit var priorityRow: Row
    private val accountId
        get() = account.selectedItem as? String ?: ""

    private val modelId
        get() = model.selectedItem as? String ?: ""

    private val schema
        get() = CompletionFormat.valueOf(format.selectedItem as String)

    val component = panel {
        group(message("settings.completion.setup")) {
            row(message("settings.completion.account")) {
                cell(account).align(AlignX.FILL).resizableColumn()
                link(message("settings.completion.accounts")) { openAccounts(accountId) }
            }
            row(message("settings.completion.model")) {
                cell(model).align(AlignX.FILL).resizableColumn()
                cell(refresh)
            }
            row { statusCell(status) }
            row { cell(test) }
            row { comment(message("settings.completion.preview"), MAX_LINE_LENGTH_WORD_WRAP) }
        }
        group(message("settings.completion.editor")) {
            row { cell(enabled) }
            row { comment(message("settings.completion.privacy"), MAX_LINE_LENGTH_WORD_WRAP) }
            row {
                link(message("settings.completion.inline.link")) {
                        JetBrainsAiSettingsNavigator.openInline(enabled)
                    }
                    .comment(
                        message("settings.completion.inline.detail"),
                        MAX_LINE_LENGTH_WORD_WRAP,
                    )
            }
            row { comment(message("settings.completion.shortcuts"), MAX_LINE_LENGTH_WORD_WRAP) }
            row {
                cell(check).resizableColumn()
                link(message("settings.completion.keymap")) {
                    JetBrainsAiSettingsNavigator.openKeymap(check)
                }
            }
            reportRow = row { cell(report).align(AlignX.FILL).resizableColumn() }.visible(false)
            popupLink =
                row {
                        link(message("settings.completion.popup")) {
                            JetBrainsAiSettingsNavigator.openPopup(check)
                        }
                    }
                    .visible(false)
        }
        advanced =
            collapsibleGroup(message("settings.completion.limits")) {
                    schemaRow =
                        row(message("settings.completion.schema")) {
                            cell(format)
                                .align(AlignX.FILL)
                                .resizableColumn()
                                .comment(
                                    message("settings.completion.schema.help"),
                                    MAX_LINE_LENGTH_WORD_WRAP,
                                )
                        }
                    numberRow(input)
                    numberRow(output)
                    row {
                        comment(message("settings.completion.estimate"), MAX_LINE_LENGTH_WORD_WRAP)
                    }
                    numberRow(rpm)
                    numberRow(timeout)
                    priorityRow = row {
                        cell(priority)
                            .comment(
                                message("settings.completion.priority.help"),
                                MAX_LINE_LENGTH_WORD_WRAP,
                            )
                    }
                    row { link(message("settings.completion.restore")) { resetAdvanced(defaults) } }
                }
                .apply { expanded = false }
    }

    init {
        account.renderModels { accounts[it] ?: message("settings.completion.choose") }
        model.renderModels(group = { headings[it] }) {
            if (it.isBlank()) message("settings.completion.choose")
            else models[it]?.upstreamId ?: it
        }
        format.renderModels { message("settings.completion.schema.$it") }
        account.addActionListener {
            if (!updating && accountId != lastAccount) {
                format.selectedItem = CompletionFormat.AUTO.name
                priority.isSelected = false
                loadModels("", selectSingle = true)
            }
        }
        model.addActionListener {
            if (!updating && modelId != lastModel) {
                lastModel = modelId
                format.selectedItem = CompletionFormat.AUTO.name
                priority.isSelected = false
                updateStatus()
            }
        }
        format.addActionListener { if (!updating) updateStatus() }
        val limitsChanged =
            object : DocumentAdapter() {
                override fun textChanged(e: DocumentEvent) {
                    if (!updating) updateStatus()
                }
            }
        fields.forEach { it.document.addDocumentListener(limitsChanged) }
        refresh.addActionListener { loadModels(modelId) }
        check.addActionListener { checkSetup() }
        test.addActionListener {
            FimTestDialog(component) { capture().forEditor(validated()) }.show()
        }
    }

    private fun checkSetup() {
        val project =
            if (check.isShowing)
                CommonDataKeys.PROJECT.getData(DataManager.getInstance().getDataContext(check))
            else null
        val prefs = preferences.copy()
        check.isEnabled = false
        popupLink.visible(false)
        report.showMessage(message("settings.completion.check.running"))
        reportRow.visible(true)
        checks.start { gen ->
            val result =
                try {
                    inspect(project)
                } catch (failure: Exception) {
                    if (TestDialogTask.isCancellation(failure)) {
                        checks.onEdt(gen) {
                            check.isEnabled = true
                            reportRow.visible(false)
                        }
                        throw failure
                    }
                    null
                } catch (_: LinkageError) {
                    // A broken third-party extension must not prevent setup.
                    null
                }
            checks.onEdt(gen) {
                check.isEnabled = true
                if (result == null) report.showMessage(message("settings.completion.check.failed"))
                else report.show(result.sections(prefs))
                popupLink.visible(prefs.syncLookup && result?.autoPopup == false)
            }
        }
    }

    private fun resetAdvanced(profile: CompletionProfile) {
        updating = true
        format.selectedItem = profile.format.name
        input.text = profile.inputTokens.toString()
        output.text = profile.outputTokens.toString()
        rpm.text = profile.requestsPerMinute.toString()
        timeout.text = profile.timeoutSeconds.toString()
        priority.isSelected = profile.priority
        updating = false
        updateStatus()
    }

    fun reset(profile: CompletionProfile) {
        discovery.cancel()
        checks.cancel()
        check.isEnabled = true
        reportRow.visible(false)
        popupLink.visible(false)
        loading = false
        discoveryFailed = false
        models = emptyMap()
        headings = emptyMap()
        updating = true
        enabled.isSelected = profile.enabled
        account.model = DefaultComboBoxModel(arrayOf(profile.accountId))
        model.model = DefaultComboBoxModel(arrayOf(profile.modelId))
        lastAccount = accountId
        lastModel = modelId
        resetAdvanced(profile)
        if (component.isShowing) refreshAccounts()
    }

    fun refreshAccounts() {
        val state = capture().settings
        preferences = state.inlinePreferences
        val available =
            state.accounts.filter { it.providerType() in ProviderCatalog.proxySupportedProviders() }
        accounts = available.associate { it.id to state.accountListLabel(it) }
        customAccounts =
            available.filter { it.providerType().isCompatibleConnection() }.map { it.id }.toSet()
        val selected = accountId
        val saved = modelId
        updating = true
        account.model = DefaultComboBoxModel((listOf("") + accounts.keys).toTypedArray())
        account.selectedItem = selected.takeIf { it in accounts }.orEmpty()
        if (selected != accountId) {
            enabled.isSelected = false
            format.selectedItem = CompletionFormat.AUTO.name
            priority.isSelected = false
        }
        updating = false
        loadModels(if (selected == accountId) saved else "")
    }

    private fun loadModels(saved: String, selectSingle: Boolean = false) {
        discovery.cancel()
        val id = accountId
        lastAccount = id
        lastModel = saved
        loading = id.isNotEmpty()
        discoveryFailed = false
        models = emptyMap()
        headings = emptyMap()
        updating = true
        model.model = DefaultComboBoxModel(arrayOf(saved))
        updating = false
        updateStatus()
        if (id.isEmpty()) return
        val draft = capture()
        discovery.start { gen ->
            val discovered =
                try {
                    draft
                        .editorCatalog(id)
                        .models
                        .filter(FimModels::isEligible)
                        .sortedWith(
                            compareBy(
                                { CompletionFormat.AUTO.resolve(it) == CompletionFormat.CHAT },
                                { it.upstreamId },
                            ),
                        )
                } catch (failure: Exception) {
                    if (TestDialogTask.isCancellation(failure)) throw failure
                    null
                }
            discovery.onEdt(gen) {
                loading = false
                discoveryFailed = discovered == null
                val choices = discovered.orEmpty()
                models = choices.associateBy { it.localId }
                headings = buildMap {
                    choices
                        .firstOrNull { CompletionFormat.AUTO.resolve(it) != CompletionFormat.CHAT }
                        ?.let {
                            put(
                                it.localId,
                                ListSeparator(message("settings.model.completion.group.native")),
                            )
                        }
                    choices
                        .firstOrNull { CompletionFormat.AUTO.resolve(it) == CompletionFormat.CHAT }
                        ?.let {
                            put(
                                it.localId,
                                ListSeparator(message("settings.model.completion.group.adapted")),
                            )
                        }
                }
                updating = true
                val ids = (listOf("") + models.keys + saved).distinct()
                model.model = DefaultComboBoxModel(ids.toTypedArray())
                model.selectedItem =
                    if (selectSingle && choices.size == 1) choices.single().localId else saved
                lastModel = modelId
                updating = false
                updateStatus()
            }
        }
    }

    private fun updateStatus() {
        account.isEnabled = accounts.isNotEmpty()
        refresh.isEnabled = accountId.isNotBlank() && !loading
        model.isEnabled = models.isNotEmpty()
        val selected = models[modelId]
        schemaRow.visible(accountId in customAccounts && modelId.isNotBlank())
        priorityRow.visible(selected?.let(FimModels::supportsPriorityTier) == true)
        test.isEnabled =
            modelId.isNotBlank() && refresh.isEnabled && fields.all { it.number != null }
        if (modelId.isBlank()) enabled.isSelected = false
        // A saved choice with a model must remain switchable off even if discovery or sign-in
        // fails.
        enabled.isEnabled = modelId.isNotBlank() && (enabled.isSelected || test.isEnabled)
        model.toolTipText = selected?.upstreamId ?: modelId.ifBlank { null }
        val detail =
            when {
                accounts.isEmpty() -> message("settings.completion.noAccounts")
                accountId.isBlank() -> message("settings.completion.connect")
                loading -> message("settings.proxy.models.loading")
                discoveryFailed -> message("settings.completion.failed")
                models.isEmpty() && accountId in customAccounts ->
                    message("settings.completion.emptyCustom")
                models.isEmpty() -> message("settings.completion.empty")
                modelId.isBlank() -> message("settings.completion.chooseModel")
                selected == null -> message("settings.completion.missing")
                fields.any { it.number == null } -> message("settings.completion.invalid")
                else -> describe(selected)
            }
        status.text = wrappingHtml(detail)
    }

    private fun describe(selected: SubscriptionProxyModel): String {
        val resolved = schema.resolve(selected)
        val limits = resolved.limits(current().config(), selected, preferences)
        val method =
            when (resolved) {
                CompletionFormat.CHAT,
                CompletionFormat.PREFIX_SUFFIX -> message("settings.completion.schema.$resolved")
                else ->
                    message(
                        "settings.completion.native",
                        message("settings.completion.schema.$resolved"),
                    )
            }
        return message(
            "settings.completion.resolved",
            method,
            limits.maxPromptChars / CompletionProfile.CHARS_PER_TOKEN,
            limits.maxOutputTokens,
            limits.maxRequestsPerMinute,
        )
    }

    private fun current() =
        CompletionProfile(
            enabled.isSelected,
            accountId,
            modelId,
            schema,
            input.number ?: -1,
            output.number ?: -1,
            rpm.number ?: -1,
            timeout.number ?: -1,
            priority.isSelected,
        )

    fun isModified(state: QuotaSettingsState) = current() != state.completionProfile

    fun validated(): CompletionProfile {
        val profile = current()
        if (profile.enabled && accountId.isBlank())
            settingsError(message("settings.completion.connect"), account)
        if (profile.enabled && modelId.isBlank())
            settingsError(message("settings.completion.chooseModel"), model)
        fields
            .firstOrNull { it.number == null }
            ?.let {
                advanced.expanded = true
                it.requireNumber()
            }
        return profile
    }

    fun dispose() {
        discovery.cancel()
        checks.cancel()
    }
}

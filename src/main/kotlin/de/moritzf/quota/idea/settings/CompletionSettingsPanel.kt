package de.moritzf.quota.idea.settings

import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.popup.ListSeparator
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.MAX_LINE_LENGTH_WORD_WRAP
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

internal class CompletionSettingsPanel(
    private val capture: () -> ProxyTestSettings,
    openAccounts: () -> Unit,
    private val discovery: TestDialogTask = TestDialogTask(),
) {
    private var updating = false
    private var accounts = emptyMap<String, String>()
    private var customAccounts = emptySet<String>()
    private var models = emptyMap<String, SubscriptionProxyModel>()
    private var headings = emptyMap<String, ListSeparator>()
    private val enabled = JBCheckBox(message("settings.completion.enable"))
    private val account = ComboBox<String>().shrinkable()
    private val model = ComboBox<String>().shrinkable()
    private val format = ComboBox(CompletionFormat.entries.map { it.name }.toTypedArray())
    private val status = JBLabel().apply { foreground = UIUtil.getContextHelpForeground() }
    private val context = ProxyNumberField(message("settings.completion.context"), 512..65536, 4096)
    private val output =
        ProxyNumberField(
            message("settings.proxy.fim.tokens"),
            CompletionsConfig.MIN_OUTPUT_TOKENS..CompletionsConfig.MAX_OUTPUT_TOKENS,
            CompletionsConfig.DEFAULT_MAX_OUTPUT_TOKENS,
        )
    private val rpm =
        ProxyNumberField(
            message("settings.proxy.fim.rpm"),
            CompletionsConfig.MIN_REQUESTS_PER_MINUTE..CompletionsConfig.MAX_REQUESTS_PER_MINUTE,
            CompletionsConfig.DEFAULT_MAX_REQUESTS_PER_MINUTE,
        )
    private val timeout =
        ProxyNumberField(
            message("settings.proxy.fim.timeout"),
            CompletionsConfig.MIN_TIMEOUT_SECONDS..CompletionsConfig.MAX_TIMEOUT_SECONDS,
            CompletionsConfig.DEFAULT_TIMEOUT_SECONDS,
        )
    private val priority = JBCheckBox(message("settings.proxy.fim.priority"))
    private val test = JButton(message("modelTest.completion.title"))
    private val refresh = JButton(message("settings.compatible.refresh"))
    private val accountId
        get() = account.selectedItem as? String ?: ""

    private val modelId
        get() = model.selectedItem as? String ?: ""

    private val schema
        get() = CompletionFormat.valueOf(format.selectedItem as String)

    val component = panel {
        group(message("settings.proxy.fim")) {
            row { cell(enabled) }
            row { comment(message("settings.completion.privacy"), MAX_LINE_LENGTH_WORD_WRAP) }
            row(message("settings.completion.account")) {
                cell(account).align(AlignX.FILL).resizableColumn()
                link(message("settings.completion.accounts")) { openAccounts() }
            }
            row(message("settings.completion.model")) {
                cell(model).align(AlignX.FILL).resizableColumn()
                cell(refresh)
            }
            row(message("settings.completion.schema")) { cell(format) }
            row { statusCell(status) }
            row { cell(test) }
            row {
                link(message("settings.completion.inline")) {
                    JetBrainsAiSettingsNavigator.openInline(enabled)
                }
            }
            row { comment(message("settings.completion.shortcuts"), MAX_LINE_LENGTH_WORD_WRAP) }
        }
        group(message("settings.completion.limits")) {
            numberRow(context)
            numberRow(output)
            row { comment(message("settings.completion.estimate"), MAX_LINE_LENGTH_WORD_WRAP) }
            numberRow(rpm)
            numberRow(timeout)
            row { cell(priority) }
            row { comment(message("settings.proxy.fim.priority.help"), MAX_LINE_LENGTH_WORD_WRAP) }
        }
    }

    init {
        account.renderModels { accounts[it] ?: message("settings.completion.choose") }
        model.renderModels(group = { headings[it] }) {
            if (it.isBlank()) message("settings.completion.choose")
            else models[it]?.upstreamId ?: it
        }
        format.renderModels { message("settings.completion.schema.$it") }
        account.addActionListener {
            if (!updating) {
                format.selectedItem = CompletionFormat.AUTO.name
                loadModels("")
            }
        }
        model.addActionListener {
            if (!updating) {
                format.selectedItem = CompletionFormat.AUTO.name
                updateStatus()
            }
        }
        format.addActionListener { if (!updating) updateStatus() }
        refresh.addActionListener { loadModels(modelId) }
        test.addActionListener {
            FimTestDialog(component) { capture().forEditor(validated()) }.show()
        }
    }

    fun reset(profile: CompletionProfile) {
        discovery.cancel()
        updating = true
        enabled.isSelected = profile.enabled
        account.model = DefaultComboBoxModel(arrayOf(profile.accountId))
        model.model = DefaultComboBoxModel(arrayOf(profile.modelId))
        format.selectedItem = profile.format.name
        context.text = profile.contextTokens.toString()
        output.text = profile.outputTokens.toString()
        rpm.text = profile.requestsPerMinute.toString()
        timeout.text = profile.timeoutSeconds.toString()
        priority.isSelected = profile.priority
        updating = false
        updateStatus()
        if (component.isShowing) refreshAccounts()
    }

    fun refreshAccounts() {
        val state = capture().settings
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
        }
        updating = false
        loadModels(if (selected == accountId) saved else "")
    }

    private fun loadModels(saved: String) {
        discovery.cancel()
        val id = accountId
        models = emptyMap()
        headings = emptyMap()
        updating = true
        model.model = DefaultComboBoxModel(arrayOf(saved))
        updating = false
        updateStatus()
        if (id.isEmpty()) return
        status.text = message("settings.proxy.models.loading")
        val draft = capture()
        discovery.start { gen ->
            val choices =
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
                    emptyList()
                }
            discovery.onEdt(gen) {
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
                model.selectedItem = saved
                updating = false
                updateStatus()
            }
        }
    }

    private fun updateStatus() {
        refresh.isEnabled = accountId.isNotBlank()
        model.isEnabled = models.isNotEmpty()
        format.isEnabled = accountId in customAccounts && modelId.isNotBlank()
        priority.isEnabled = FimModels.supportsPriorityTier(modelId)
        test.isEnabled = modelId.isNotBlank() && refresh.isEnabled
        val selected = models[modelId]
        val detail =
            when {
                accounts.isEmpty() -> message("settings.completion.noAccounts")
                !refresh.isEnabled -> message("settings.completion.connect")
                models.isEmpty() -> message("settings.completion.empty")
                modelId.isBlank() -> message("settings.completion.chooseModel")
                selected == null -> message("settings.completion.missing")
                else ->
                    message(
                        "settings.completion.resolved",
                        message("settings.completion.schema.${schema.resolve(selected)}"),
                    )
            }
        status.text = wrappingHtml(detail)
    }

    private fun current() =
        CompletionProfile(
            enabled.isSelected,
            accountId,
            modelId,
            schema,
            context.number ?: -1,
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
        listOf(context, output, rpm, timeout).forEach { it.requireNumber() }
        if (profile.outputTokens >= profile.contextTokens)
            settingsError(message("settings.completion.budget"), output)
        return profile
    }

    fun dispose() = discovery.cancel()
}

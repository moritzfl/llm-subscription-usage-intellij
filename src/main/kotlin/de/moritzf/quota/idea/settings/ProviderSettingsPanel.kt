package de.moritzf.quota.idea.settings

import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.Panel
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.components.BorderLayoutPanel
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.common.QuotaUsageService
import de.moritzf.quota.idea.mcp.DocumentToMarkdownProvider
import de.moritzf.quota.idea.mcp.VisionProvider
import java.awt.Dimension
import javax.swing.JComponent

/** Common surface the settings dialog uses to drive a provider's panel. */
internal abstract class ProviderSettingsPanel(
    responseTitle: String = message("settings.response.title"),
) : BorderLayoutPanel() {
    private var accountUiGeneration = 0L
    private val secrets = mutableListOf<StoredSecret>()
    protected val quotaResponse =
        QuotaResponsePanel(responseTitle) {
            updateResponseArea()
            updateStatus()
            refreshApplyNote()
        }

    var boundAccountId: String = ""
        set(value) {
            if (field != value) {
                accountUiGeneration++
                quotaResponse.reset()
            }
            field = value
        }

    var boundAccount: ProviderAccount? = null

    /** Field to reveal after selecting an account whose connection draft failed validation. */
    open val validationTarget: JComponent?
        get() = secrets.firstOrNull()?.firstField

    /** Registers a secret this panel edits; Apply saves it, Cancel and Reset discard it. */
    protected fun storedSecret(
        fields: List<javax.swing.text.JTextComponent>,
        read: (String) -> String?,
        write: (String, String?) -> Unit,
        split: (String?) -> List<String> = { listOf(it.orEmpty()) },
        join: (List<String>) -> String? = { it.single().trim().ifEmpty { null } },
    ): StoredSecret =
        StoredSecret(
                fields,
                read,
                write,
                split,
                join,
                onChange = {
                    updateStatus()
                    refreshApplyNote()
                },
            )
            .also(secrets::add)

    protected fun accountUiGuard(): () -> Boolean {
        val generation = accountUiGeneration
        return { generation == accountUiGeneration }
    }

    /** Whether Apply has secrets to save for [keptIds]. */
    open fun secretsModified(keptIds: Set<String>): Boolean = secrets.any { it.isModified(keptIds) }

    /** The Password Safe writes Apply runs; throws [IllegalArgumentException] for invalid input. */
    open fun pendingSecretWrites(keptIds: Set<String>): List<SecretWrite> = secrets.flatMap {
        it.pendingWrites(keptIds)
    }

    open fun discardSecretDrafts() {
        accountUiGeneration++
        secrets.forEach { it.discard() }
    }

    /** A new account has no quota until Apply, and unapplied secrets are not used for refreshes. */
    open fun refreshApplyNote() {
        val id = boundAccountId
        val saved =
            id.isNotBlank() &&
                runCatching { QuotaUsageService.getInstance().providerForAccount(id) }
                    .getOrNull() != null
        val text =
            when {
                id.isBlank() -> null
                !saved -> message("settings.response.unapplied")
                secretsModified(setOf(id)) -> message("settings.response.unsavedSecret")
                else -> null
            }
        quotaResponse.updateRefreshTarget(if (saved) id else "", text)
    }

    private val routingHost =
        BorderLayoutPanel().apply {
            isOpaque = false
            isVisible = false
        }
    private val proxyLinkHost = BorderLayoutPanel().apply { isOpaque = false }

    protected fun accountKey(type: de.moritzf.quota.idea.common.QuotaProviderType): String =
        boundAccountId.ifBlank {
            type.id
        }

    fun showRouting(component: JComponent?) {
        routingHost.removeAll()
        if (component != null) {
            routingHost.addToCenter(component)
            routingHost.isVisible = true
        } else {
            routingHost.isVisible = false
        }
        routingHost.revalidate()
        routingHost.repaint()
    }

    /**
     * Host for the proxy link. It must sit directly above the quota response, because the response
     * grows and a bottom-pinned action loses visibility.
     */
    protected fun proxySettingsLinkHost(): JComponent = proxyLinkHost

    fun showProxySettingsLink(openProxySettings: () -> Unit) {
        proxyLinkHost.removeAll()
        proxyLinkHost.addToCenter(
            panel { row { link(message("settings.proxy.open")) { openProxySettings() } } }
                .apply { border = JBUI.Borders.emptyTop(6) },
        )
        proxyLinkHost.revalidate()
        proxyLinkHost.repaint()
    }

    /** Per-account model pickers; [writeAccountFields] and [accountFieldsModified] cover them. */
    protected open val documentModelCombo: DocumentModelCombo?
        get() = null

    protected open val visionModelCombo: VisionModelCombo?
        get() = null

    /** Writes the fields this panel edits for its bound account into [account]. */
    open fun writeAccountFields(account: ProviderAccount) {
        documentModelCombo?.let {
            account.setExtra(ProviderAccount.EXTRA_DOCUMENT_MODEL, it.storedValue())
        }
        visionModelCombo?.let {
            account.setExtra(ProviderAccount.EXTRA_VISION_MODEL, it.storedValue())
        }
    }

    /** Whether those fields differ from [saved], the persisted copy of [account]. */
    open fun accountFieldsModified(
        account: ProviderAccount,
        saved: ProviderAccount?,
        state: QuotaSettingsState,
    ): Boolean =
        documentModelCombo?.differs(saved?.extra(ProviderAccount.EXTRA_DOCUMENT_MODEL)) == true ||
            visionModelCombo?.differs(saved?.extra(ProviderAccount.EXTRA_VISION_MODEL)) == true

    open fun testConnection(): ProviderTestConnection =
        ProviderTestConnection(checkNotNull(boundAccount) { message("modelTest.selectAccount") })

    /**
     * Live per-account drafts, when the panel owns their lifecycle rather than the configurable.
     */
    open fun testApiKeyDrafts(): Map<String, String>? = null

    protected fun Panel.documentModelRow(
        provider: DocumentToMarkdownProvider,
        combo: ComboBox<String>,
        modality: () -> JComponent?,
    ) {
        val test =
            DocumentTestButton({ (combo.selectedItem as? String).orEmpty() }, modality, combo) {
                model ->
                prepareDocumentTest(provider, model)
            }
        documentModelRow(
            combo,
            test,
            documentModelCombo?.warning,
            nativePdf =
                provider == DocumentToMarkdownProvider.GITHUB ||
                    provider == DocumentToMarkdownProvider.OPEN_CODE,
        )
    }

    protected fun Panel.visionModelRow(
        provider: VisionProvider,
        picker: VisionModelCombo,
        modality: () -> JComponent?,
    ) {
        val test =
            VisionTestButton(picker, modality) { model -> prepareVisionTest(provider, model) }
        visionModelRow(picker, test)
    }

    internal fun prepareDocumentTest(
        provider: DocumentToMarkdownProvider,
        model: String,
    ): DocumentTestExecution {
        val connection = testConnection()
        require(model.isNotBlank() && model != de.moritzf.quota.shared.DocumentModels.OFF) {
            message("modelTest.document.selectModel")
        }
        return { pdf, output, progress ->
            de.moritzf.quota.idea.action.PdfDocumentConversion.convert(
                    provider,
                    pdf,
                    output,
                    false,
                    progress = progress,
                    model = model,
                    connection = connection,
                )
                .warnings
        }
    }

    internal fun prepareVisionTest(
        provider: VisionProvider,
        model: String,
    ): VisionTestExecution {
        val connection = testConnection()
        require(model.isNotBlank() && model != de.moritzf.quota.shared.DocumentModels.OFF) {
            message("modelTest.vision.selectModel")
        }
        return { image, prompt ->
            de.moritzf.quota.idea.action.VisionImageAnalysis.analyze(
                provider,
                image,
                prompt,
                model,
                connection = connection,
            )
        }
    }

    /**
     * Connection form, routing, proxy link, then [response]. Everything scrolls vertically as one
     * surface; when the pane has spare height, [response] takes it.
     */
    protected fun install(config: JComponent, response: JComponent = quotaResponse) {
        addToCenter(
            verticalScrollPane(
                BorderLayoutPanel().apply {
                    isOpaque = false
                    addToTop(
                        BorderLayoutPanel().apply {
                            isOpaque = false
                            addToTop(connectionGroup(config))
                            addToCenter(routingHost)
                            addToBottom(proxyLinkHost)
                        },
                    )
                    addToCenter(response)
                },
            ),
        )
    }

    /**
     * For long forms whose [body] places [proxySettingsLinkHost] and the quota response itself,
     * after the connection group and routing.
     */
    protected fun installForm(config: JComponent, body: JComponent) {
        addToCenter(
            verticalScrollPane(
                panel {
                    connectionGroup(config)
                    row { cell(routingHost).align(AlignX.FILL).resizableColumn() }
                    row { cell(body).align(AlignX.FILL).resizableColumn() }
                },
            ),
        )
    }

    private fun connectionGroup(config: JComponent): JComponent = panel { connectionGroup(config) }

    private fun Panel.connectionGroup(config: JComponent) {
        group(message("settings.connection")) {
            row { cell(config).align(AlignX.FILL).resizableColumn() }
        }
    }

    override fun getPreferredSize(): Dimension {
        val size = super.getPreferredSize()
        return Dimension(size.width.coerceAtMost(JBUI.scale(420)), size.height)
    }

    abstract fun updateFields()

    abstract fun updateStatus()

    open fun updateResponseArea() {
        if (boundAccountId.isBlank()) return
        quotaResponse.showProvider(
            QuotaUsageService.getInstance().providerForAccount(boundAccountId),
        )
    }
}

/** Clears an OAuth login and its usage data. Call off the EDT: Password Safe writes are slow. */
internal fun clearOAuthLogin(
    accountId: String,
    type: de.moritzf.quota.idea.common.QuotaProviderType,
    usageError: String? = message("settings.status.notLoggedIn"),
): Boolean {
    val cleared =
        de.moritzf.quota.idea.auth.QuotaAuthService.getInstance().clearCredentials(accountId, type)
    if (cleared) QuotaUsageService.getInstance().clearUsageData(accountId, usageError)
    return cleared
}

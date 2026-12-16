package de.moritzf.quota.idea.settings

import com.intellij.icons.AllIcons
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.Panel
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.components.BorderLayoutPanel
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.common.QuotaUsageService
import de.moritzf.quota.shared.JsonSupport
import java.awt.Cursor
import java.awt.Dimension
import java.awt.Font
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.ScrollPaneConstants
import javax.swing.Timer

/** Common surface the settings dialog uses to drive a provider's panel. */
internal abstract class ProviderSettingsPanel : BorderLayoutPanel() {
    private var accountUiGeneration = 0L
    private val secrets = mutableListOf<StoredSecret>()
    var boundAccountId: String = ""
        set(value) {
            if (field != value) accountUiGeneration++
            field = value
            refreshButton?.accountId = value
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

    private var refreshButton: QuotaRefreshButton? = null

    /** Says when the quota below does not reflect this dialog yet. */
    private val applyNote =
        JBLabel().apply {
            font = com.intellij.util.ui.JBFont.small()
            foreground = com.intellij.util.ui.UIUtil.getContextHelpForeground()
            isVisible = false
        }

    /**
     * Updates [applyNote]: a new account has no quota until Apply, and an unapplied key or cookie
     * is not used for quota yet.
     */
    fun refreshApplyNote() {
        val id = boundAccountId
        val text =
            when {
                id.isBlank() -> null
                runCatching { QuotaUsageService.getInstance().providerForAccount(id) }
                    .getOrNull() == null -> message("settings.response.unapplied")
                secretsModified(setOf(id)) -> message("settings.response.unsavedSecret")
                else -> null
            }
        applyNote.text = text.orEmpty()
        applyNote.isVisible = text != null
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

    protected fun documentTestButton(
        provider: de.moritzf.quota.idea.mcp.DocumentToMarkdownProvider,
        selectedModel: () -> String,
        modality: () -> JComponent?,
        watch: javax.swing.JComboBox<*>,
    ): DocumentTestButton =
        DocumentTestButton(selectedModel, modality, watch) { model ->
            prepareDocumentTest(provider, model)
        }

    protected fun visionTestButton(
        provider: de.moritzf.quota.idea.mcp.VisionProvider,
        combo: VisionModelCombo,
        modality: () -> JComponent?,
    ): VisionTestButton =
        VisionTestButton(combo, modality) { model -> prepareVisionTest(provider, model) }

    internal fun prepareDocumentTest(
        provider: de.moritzf.quota.idea.mcp.DocumentToMarkdownProvider,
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
        provider: de.moritzf.quota.idea.mcp.VisionProvider,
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
    protected fun install(config: JComponent, response: JComponent) {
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
        group("Connection") { row { cell(config).align(AlignX.FILL).resizableColumn() } }
    }

    override fun getPreferredSize(): Dimension {
        val size = super.getPreferredSize()
        return Dimension(size.width.coerceAtMost(JBUI.scale(420)), size.height)
    }

    abstract fun updateFields()

    abstract fun updateStatus()

    abstract fun updateResponseArea()

    /** Read-only view of the provider's raw quota response. */
    protected fun createResponseViewer(): JBTextArea {
        return object : JBTextArea() {
                override fun setText(text: String?) {
                    super.setText(JsonSupport.prettyResponse(text))
                }

                // A compact JSON line must not set the panel's minimum width. The scroll pane
                // tracks the viewport.
                override fun getMinimumSize(): Dimension =
                    Dimension(0, super.getMinimumSize().height)

                override fun getPreferredSize(): Dimension =
                    Dimension(0, super.getPreferredSize().height)

                override fun getScrollableTracksViewportWidth(): Boolean = true
            }
            .apply {
                isEditable = false
                lineWrap = true
                wrapStyleWord = false
                columns = 1
                font = Font(Font.MONOSPACED, Font.PLAIN, font.size)
                margin = JBUI.insets(6)
            }
    }

    /**
     * Scroll pane for [createResponseViewer]. The preferred height stays small on purpose: panels
     * add this to their centre, so it grows with the dialog, while a large preferred size would
     * push every settings tab to the same tall minimum.
     */
    protected fun createResponseViewerPanel(viewer: JBTextArea): JComponent {
        return object : JBScrollPane(viewer) {
                override fun getPreferredSize(): Dimension =
                    Dimension(JBUI.scale(1), JBUI.scale(140))

                override fun getMinimumSize(): Dimension = Dimension(JBUI.scale(1), JBUI.scale(80))
            }
            .apply {
                border = JBUI.Borders.emptyTop(4)
                horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
                verticalScrollBarPolicy = ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED
            }
    }

    protected fun createResponseSection(
        viewer: JBTextArea,
        title: String = "Last quota response",
    ): JComponent {
        val refreshButton =
            QuotaRefreshButton(
                    refresh = { accountId ->
                        QuotaUsageService.getInstance().refreshAsync(accountId, forceUpdate = true)
                    },
                    onCompleted = {
                        val service = QuotaUsageService.getInstance()
                        if (service.providerForAccount(boundAccountId) == null) {
                            viewer.text = message("settings.response.unapplied")
                            viewer.caretPosition = 0
                        } else {
                            updateResponseArea()
                            updateStatus()
                        }
                        refreshApplyNote()
                    },
                )
                .also {
                    it.accountId = boundAccountId
                    this.refreshButton = it
                }
        val copyButton =
            JButton(AllIcons.Actions.Copy).apply {
                isOpaque = false
                isBorderPainted = false
                isContentAreaFilled = false
                cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                toolTipText = "Copy last quota response"
                accessibleContext.accessibleName = "Copy last quota response"
                addActionListener {
                    CopyPasteManager.copyTextToClipboard(viewer.text)
                    icon = AllIcons.Actions.Checked
                    toolTipText = "Copied"
                    Timer(1_500) {
                            icon = AllIcons.Actions.Copy
                            toolTipText = "Copy last quota response"
                        }
                        .apply {
                            isRepeats = false
                            start()
                        }
                }
            }
        val headerRow =
            BorderLayoutPanel().apply {
                isOpaque = false
                addToLeft(JBLabel(title))
                addToRight(
                    BorderLayoutPanel().apply {
                        isOpaque = false
                        addToLeft(refreshButton)
                        addToRight(copyButton)
                    },
                )
            }
        return BorderLayoutPanel().apply {
            isOpaque = false
            addToTop(
                BorderLayoutPanel().apply {
                    isOpaque = false
                    addToTop(headerRow)
                    addToBottom(applyNote)
                },
            )
            addToCenter(createResponseViewerPanel(viewer))
        }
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

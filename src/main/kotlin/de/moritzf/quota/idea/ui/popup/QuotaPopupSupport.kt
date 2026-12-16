package de.moritzf.quota.idea.ui.popup

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.VerticalFlowLayout
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.util.Disposer
import com.intellij.ui.awt.RelativePoint
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.messages.MessageBusConnection
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.components.BorderLayoutPanel
import de.moritzf.quota.idea.common.ProviderCatalog
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.common.QuotaProviderRegistry
import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.common.QuotaUsageListener
import de.moritzf.quota.idea.common.QuotaUsageService
import de.moritzf.quota.idea.common.QuotaUsageSnapshot
import de.moritzf.quota.idea.openai.OpenAiProxyService
import de.moritzf.quota.idea.openai.OpenAiProxyStatus
import de.moritzf.quota.idea.settings.CreateProviderAccounts
import de.moritzf.quota.idea.settings.QuotaSettingsListener
import de.moritzf.quota.idea.settings.QuotaSettingsState
import de.moritzf.quota.idea.ui.QuotaUiUtil
import de.moritzf.quota.idea.ui.indicator.CompatibleUi
import de.moritzf.quota.idea.ui.indicator.ProviderAuthState
import de.moritzf.quota.idea.ui.indicator.ProviderUiRegistry
import de.moritzf.quota.shared.ProviderQuota
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Dimension
import java.awt.Point
import java.awt.Rectangle
import java.awt.Toolkit
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.Scrollable
import javax.swing.Timer

internal const val POPUP_WIDTH = 280
internal const val POPUP_SIDE_INSET = 8

internal enum class QuotaPopupLocation {
    ABOVE,
    BELOW,
}

internal object QuotaPopupSupport {
    fun showPopup(
        project: Project,
        component: Component,
        location: QuotaPopupLocation,
    ) {
        if (project.isDisposed) {
            return
        }

        val service = QuotaUsageService.getInstance()
        service.refreshNowAsync()
        var popup: JBPopup? = null

        val contentPanel = QuotaPopupContentPanel {
            openSettings(project, component) { popup?.cancel() }
        }
        val scrollPane = QuotaPopupScrollPane(contentPanel)
        val content =
            RefreshablePopupPanel<QuotaUsageSnapshot>(scrollPane) { state ->
                contentPanel.update(state)
                scrollPane.fitHeight(availablePopupHeight(component, location))
            }
        var latestState = service.currentSnapshot()
        content.refresh(latestState)

        popup =
            JBPopupFactory.getInstance()
                .createComponentPopupBuilder(content, contentPanel.preferredFocus)
                .setRequestFocus(true)
                .setFocusable(true)
                .setResizable(false)
                .setMovable(false)
                .createPopup()

        val currentPopup = popup
        val popupConnection: MessageBusConnection =
            ApplicationManager.getApplication().messageBus.connect(currentPopup)
        var refreshScheduled = false
        fun scheduleRefresh() {
            if (refreshScheduled) {
                return
            }
            refreshScheduled = true
            ApplicationManager.getApplication().invokeLater {
                refreshScheduled = false
                refreshPopup(currentPopup, content, component, location, latestState)
            }
        }
        popupConnection.subscribe(
            QuotaUsageListener.TOPIC,
            object : QuotaUsageListener {
                override fun onQuotaUpdated(
                    type: QuotaProviderType,
                    quota: ProviderQuota?,
                    error: String?,
                ) {
                    latestState = service.currentSnapshot()
                    scheduleRefresh()
                }

                override fun onQuotaUpdated(
                    type: QuotaProviderType,
                    quota: ProviderQuota?,
                    error: String?,
                    accountId: String,
                ) {
                    latestState = service.currentSnapshot()
                    scheduleRefresh()
                }
            },
        )
        popupConnection.subscribe(
            QuotaSettingsListener.TOPIC,
            QuotaSettingsListener {
                latestState = service.currentSnapshot()
                scheduleRefresh()
            },
        )
        // Connection-only mode has no quota events. Read local proxy/credential state while open.
        val connectionRefresh = Timer(1000) { if (contentPanel.isConnectionOnly) scheduleRefresh() }
        Disposer.register(currentPopup) { connectionRefresh.stop() }
        connectionRefresh.start()

        latestState = service.currentSnapshot()
        content.refresh(latestState)
        popup.show(RelativePoint(component, popupPoint(component, content, location)))
    }

    private fun refreshPopup(
        currentPopup: JBPopup,
        content: RefreshablePopupPanel<QuotaUsageSnapshot>,
        component: Component,
        location: QuotaPopupLocation,
        state: QuotaUsageSnapshot,
    ) {
        if (currentPopup.isDisposed || !currentPopup.isVisible) {
            return
        }
        val oldHeight = content.preferredSize.height
        content.refresh(state)
        val newHeight = content.preferredSize.height
        if (oldHeight != newHeight) {
            currentPopup.size = Dimension(JBUI.scale(POPUP_WIDTH), newHeight)
            val newPoint = popupPoint(component, content, location)
            val screenPoint = RelativePoint(component, newPoint).getScreenPoint()
            currentPopup.setLocation(screenPoint)
        }
    }

    private fun popupPoint(
        component: Component,
        content: JComponent,
        location: QuotaPopupLocation,
    ): Point {
        val popupSize = content.preferredSize
        val x = (component.width - popupSize.width) / 2
        val gap = JBUI.scale(4)
        val y =
            when (location) {
                QuotaPopupLocation.ABOVE -> -popupSize.height - gap
                QuotaPopupLocation.BELOW -> component.height + gap
            }
        return Point(x, y)
    }

    private fun availablePopupHeight(component: Component, location: QuotaPopupLocation): Int {
        val screen = component.graphicsConfiguration.bounds
        val insets = Toolkit.getDefaultToolkit().getScreenInsets(component.graphicsConfiguration)
        val anchor = component.locationOnScreen
        val gap = JBUI.scale(4)
        val height =
            when (location) {
                QuotaPopupLocation.ABOVE -> anchor.y - (screen.y + insets.top) - gap
                QuotaPopupLocation.BELOW ->
                    screen.y + screen.height - insets.bottom - (anchor.y + component.height) - gap
            }
        return (height - JBUI.scale(4)).coerceAtLeast(1)
    }
}

internal class QuotaPopupScrollPane(content: JComponent) :
    JBScrollPane(
        ScrollablePopupContent(content),
        VERTICAL_SCROLLBAR_AS_NEEDED,
        HORIZONTAL_SCROLLBAR_NEVER,
    ) {
    init {
        border = null
        isOpaque = false
        viewport.isOpaque = false
        verticalScrollBar.unitIncrement = JBUI.scale(16)
    }

    fun fitHeight(maxHeight: Int) {
        preferredSize =
            Dimension(
                JBUI.scale(POPUP_WIDTH),
                viewport.view.preferredSize.height.coerceAtMost(maxHeight),
            )
        revalidate()
    }
}

private class ScrollablePopupContent(content: JComponent) : JPanel(BorderLayout()), Scrollable {
    init {
        isOpaque = false
        add(content, BorderLayout.CENTER)
    }

    override fun getPreferredScrollableViewportSize(): Dimension = preferredSize

    override fun getScrollableUnitIncrement(
        visibleRect: Rectangle,
        orientation: Int,
        direction: Int,
    ): Int = JBUI.scale(16)

    override fun getScrollableBlockIncrement(
        visibleRect: Rectangle,
        orientation: Int,
        direction: Int,
    ): Int = visibleRect.height

    override fun getScrollableTracksViewportWidth(): Boolean = true

    override fun getScrollableTracksViewportHeight(): Boolean = false
}

internal class RefreshablePopupPanel<T>(
    content: JComponent,
    private val updater: (T) -> Unit,
) : BorderLayoutPanel() {
    init {
        isOpaque = false
        addToCenter(content)
    }

    fun refresh(state: T) {
        updater(state)
        invalidate()
        validate()
        repaint()
    }
}

internal class QuotaPopupContentPanel(
    private val settingsProvider: () -> QuotaSettingsState = QuotaSettingsState::getInstance,
    private val proxyStatusProvider: () -> OpenAiProxyStatus = {
        OpenAiProxyService.getInstance().status()
    },
    credentialState: (String) -> ProviderAuthState = CompatibleUi::authState,
    onOpenSettings: () -> Unit,
) : JPanel(VerticalFlowLayout(VerticalFlowLayout.TOP, 0, 0, true, false)) {

    private val title = createPopupTitleLabel()
    private val settingsButton = createOpenSettingsButton(onOpenSettings)
    private val header =
        BorderLayoutPanel().apply {
            isOpaque = false
            addToCenter(title)
            addToRight(settingsButton)
        }
    private val connectionPanel = ConnectionOnlyPopupPanel(credentialState)
    var isConnectionOnly = false
        private set

    private val emptyMessage = JBLabel()
    private val emptyAction = ActionLink(message("quota.popup.settings")) { onOpenSettings() }
    private val emptyState =
        JPanel(VerticalFlowLayout(VerticalFlowLayout.TOP, 0, 0, true, false)).apply {
            isOpaque = false
            add(createSeparatedBlock())
            add(emptyMessage)
            add(emptyAction.apply { border = JBUI.Borders.emptyTop(4) })
        }

    val preferredFocus: JComponent
        get() = if (emptyState.isVisible) emptyAction else settingsButton

    private data class Section(val type: QuotaProviderType, val panel: ProviderPopupSection<*>)

    private val sections = linkedMapOf<String, Section>()
    private val updatedAtSeparator = createSeparatedBlock()
    private val updatedAtRow = UpdatedAtPanel()

    init {
        isOpaque = false
        border = JBUI.Borders.empty(6, POPUP_SIDE_INSET, 5, POPUP_SIDE_INSET)
        add(header)
        add(connectionPanel)
        add(emptyState)
        add(updatedAtSeparator)
        add(updatedAtRow)
    }

    override fun getPreferredSize(): Dimension {
        val size = super.getPreferredSize()
        return Dimension(JBUI.scale(POPUP_WIDTH), size.height)
    }

    fun update(state: QuotaUsageSnapshot) {
        val settings = settingsProvider()
        rebuildSections(settings)
        isConnectionOnly = settings.connectionOnlyAccount() != null
        connectionPanel.isVisible = isConnectionOnly
        title.text =
            if (isConnectionOnly) message("quota.popup.connections")
            else message("quota.popup.usage")
        if (isConnectionOnly) {
            showEmptyState(null)
            showUpdates(emptyList())
            connectionPanel.update(settings, proxyStatusProvider())
            return
        }
        var allHidden = sections.isNotEmpty()
        val updates = sections.mapNotNull { (id, entry) ->
            val (type, section) = entry
            val account = settings.account(id)
            val hidden = account?.hiddenFromPopup ?: settings.isHiddenFromPopup(type)
            if (!hidden) allHidden = false
            val ui = ProviderUiRegistry.forType(type)
            val visible = !hidden && ui.authState(id) != ProviderAuthState.UNAUTHENTICATED
            section.accountTitle = account?.name?.takeIf { settings.accountTypeHasDuplicates(type) }
            val snapshot = state.forAccount(id, type)
            section.update(snapshot.quota, snapshot.error, visible)
            if (!visible || !snapshot.error.isNullOrBlank()) return@mapNotNull null
            val time =
                QuotaUiUtil.formatInstant(snapshot.quota?.fetchedAt) ?: return@mapNotNull null
            UpdatedAtItem(
                listOf(UpdatedAtIcon(ui.updatedAtLabel, ui.icon, section.accountTitle)),
                time,
            )
        }
        showEmptyState(
            when {
                sections.values.any { it.panel.isVisible } -> null
                sections.isEmpty() -> message("quota.popup.empty")
                allHidden -> message("quota.popup.hidden")
                else -> message("quota.popup.setup")
            },
        )
        showUpdates(groupUpdatedAtItems(updates))
    }

    private fun showEmptyState(text: String?) {
        emptyMessage.text = text
        emptyState.isVisible = text != null
        settingsButton.isVisible = text == null
    }

    private fun showUpdates(items: List<UpdatedAtItem>) {
        updatedAtSeparator.isVisible = items.isNotEmpty()
        updatedAtRow.updateItems(items)
    }

    private fun rebuildSections(settings: QuotaSettingsState) {
        val desired =
            if (
                settings.accounts.isEmpty() &&
                    settings.settingsVersion < CreateProviderAccounts.version
            ) {
                QuotaProviderRegistry.defaultProviderOrder()
                    .filter { ProviderCatalog.get(it).capabilities.quota }
                    .map { it.id to it }
            } else {
                settings.accounts.mapNotNull { account ->
                    val type = account.providerType() ?: return@mapNotNull null
                    if (!ProviderCatalog.get(type).capabilities.quota) return@mapNotNull null
                    account.id to type
                }
            }
        if (desired == sections.map { (id, entry) -> id to entry.type }) return
        sections.values.forEach { remove(it.panel) }
        sections.clear()
        desired.forEach { (id, type) ->
            val section = ProviderUiRegistry.forType(type).createPopupSection() ?: return@forEach
            section.accountId = id
            sections[id] = Section(type, section)
            add(section, getComponentZOrder(updatedAtSeparator))
        }
        revalidate()
    }
}

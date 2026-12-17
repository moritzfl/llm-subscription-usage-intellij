package de.moritzf.quota.idea.ui.popup

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.VerticalFlowLayout
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.util.Disposer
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
import javax.swing.LayoutFocusTraversalPolicy
import javax.swing.Scrollable
import javax.swing.Timer
import kotlin.time.Duration

internal const val POPUP_WIDTH = 280
internal const val POPUP_SIDE_INSET = 8

internal enum class QuotaPopupLocation {
    ABOVE,
    BELOW,
    WINDOW_TOP,
}

internal class QuotaPopupAnchor(
    private val bounds: Rectangle,
    private val screen: Rectangle,
    private val location: QuotaPopupLocation,
    private val gap: Int,
) {
    private val below =
        if (location == QuotaPopupLocation.WINDOW_TOP) bounds.y else bounds.y + bounds.height
    private val aboveSpace = bounds.y - screen.y
    private val belowSpace = screen.y + screen.height - below
    private val above =
        location == QuotaPopupLocation.ABOVE ||
            (location == QuotaPopupLocation.BELOW &&
                belowSpace < JBUI.scale(120) &&
                aboveSpace > belowSpace)
    val maxHeight = ((if (above) aboveSpace else belowSpace) - 2 * gap).coerceAtLeast(1)

    fun point(size: Dimension): Point {
        val x = bounds.x + (bounds.width - size.width) / 2
        val y = if (above) bounds.y - size.height - gap else below + gap
        val left = screen.x + gap
        val top = screen.y + gap
        return Point(
            x.coerceIn(left, maxOf(left, screen.x + screen.width - size.width - gap)),
            y.coerceIn(top, maxOf(top, screen.y + screen.height - size.height - gap)),
        )
    }
}

private fun Component.popupAnchor(location: QuotaPopupLocation): QuotaPopupAnchor {
    val screen = Rectangle(graphicsConfiguration.bounds)
    val insets = Toolkit.getDefaultToolkit().getScreenInsets(graphicsConfiguration)
    screen.x += insets.left
    screen.y += insets.top
    screen.width -= insets.left + insets.right
    screen.height -= insets.top + insets.bottom
    return QuotaPopupAnchor(Rectangle(locationOnScreen, size), screen, location, JBUI.scale(4))
}

internal object QuotaPopupSupport {
    fun showPopup(
        project: Project,
        component: Component,
        location: QuotaPopupLocation,
    ) {
        if (project.isDisposed || !component.isShowing) {
            return
        }

        val service = QuotaUsageService.getInstance()
        service.refreshNowAsync()
        var popup: JBPopup? = null

        val contentPanel =
            QuotaPopupContentPanel(refreshDuration = service::refreshDuration) {
                openSettings(project, component) { popup?.cancel() }
            }
        val scrollPane = QuotaPopupScrollPane(contentPanel)
        var anchor = component.popupAnchor(location)
        val content =
            RefreshablePopupPanel<QuotaUsageSnapshot>(scrollPane) { state ->
                contentPanel.update(state)
                scrollPane.fitHeight(anchor.maxHeight)
            }
        content.refresh(service.currentSnapshot())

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
                if (currentPopup.isDisposed || !currentPopup.isVisible) return@invokeLater
                // A toolbar rebuild may detach the original button while the popup is open.
                if (component.isShowing) anchor = component.popupAnchor(location)
                val oldSize = content.preferredSize
                content.refresh(service.currentSnapshot())
                val size = content.preferredSize
                if (oldSize != size) {
                    currentPopup.size = size
                    currentPopup.setLocation(anchor.point(size))
                }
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
                    scheduleRefresh()
                }
            },
        )
        popupConnection.subscribe(
            QuotaSettingsListener.TOPIC,
            QuotaSettingsListener { scheduleRefresh() },
        )
        // Completed requests publish updates. Only check for slow requests while the popup is open.
        // Connection-only mode has no quota events and reads local proxy/credential state instead.
        val timer =
            Timer(1000) {
                if (contentPanel.isConnectionOnly) scheduleRefresh()
                else contentPanel.updateRefreshProgress()
            }
        timer.initialDelay = 350
        Disposer.register(currentPopup) { timer.stop() }
        timer.start()

        popup.showInScreenCoordinates(component, anchor.point(content.preferredSize))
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
        // The popup window cycles back to its initial focus target. Let Tab reach the actions.
        isFocusCycleRoot = true
        focusTraversalPolicy = LayoutFocusTraversalPolicy()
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
    refreshDuration: (String) -> Duration? = { null },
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
        get() = if (emptyState.isVisible) emptyAction else this

    private data class Section(val type: QuotaProviderType, val panel: ProviderPopupSection<*>)

    private val sections = linkedMapOf<String, Section>()
    private val refreshSeparator = createSeparatedBlock()
    private val refreshRow = RefreshStatusRow(refreshDuration)

    init {
        isOpaque = false
        border = JBUI.Borders.empty(6, POPUP_SIDE_INSET, 5, POPUP_SIDE_INSET)
        title.labelFor = this
        add(header)
        add(connectionPanel)
        add(emptyState)
        add(refreshSeparator)
        add(refreshRow)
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
            if (!visible) return@mapNotNull null
            RefreshItem(
                id,
                section.accountLabel,
                ui.icon,
                snapshot.lastSuccess,
                snapshot.refreshError,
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
        showUpdates(updates)
    }

    private fun showEmptyState(text: String?) {
        emptyMessage.text = text
        emptyState.isVisible = text != null
        settingsButton.isVisible = text == null
    }

    fun updateRefreshProgress() = refreshRow.updateProgress()

    private fun showUpdates(items: List<RefreshItem>) {
        refreshSeparator.isVisible = items.isNotEmpty()
        refreshRow.updateItems(items)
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
            add(section, getComponentZOrder(refreshSeparator))
        }
        revalidate()
    }
}

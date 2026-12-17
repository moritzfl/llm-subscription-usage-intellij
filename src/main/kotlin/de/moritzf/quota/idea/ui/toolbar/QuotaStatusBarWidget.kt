package de.moritzf.quota.idea.ui.toolbar

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.StatusBar
import com.intellij.util.messages.MessageBusConnection
import de.moritzf.quota.idea.common.QuotaUsageListener
import de.moritzf.quota.idea.common.QuotaUsageService
import de.moritzf.quota.idea.settings.QuotaDisplayMode
import de.moritzf.quota.idea.settings.QuotaSettingsListener
import de.moritzf.quota.idea.settings.QuotaSettingsState
import de.moritzf.quota.idea.ui.indicator.QuotaIndicatorComponent
import de.moritzf.quota.idea.ui.indicator.QuotaIndicatorData
import de.moritzf.quota.idea.ui.indicator.QuotaIndicatorLocation
import de.moritzf.quota.idea.ui.popup.QuotaPopupLocation
import de.moritzf.quota.idea.ui.popup.QuotaPopupSupport
import java.awt.Component
import java.awt.GridLayout
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.Timer

/** Status bar widget that displays the current quota state and shows a detailed popup. */
class QuotaStatusBarWidget(private val project: Project) : CustomComponentStatusBarWidget() {
    private val connection: MessageBusConnection
    private val widgetComponent = QuotaStatusBarIndicators { component, _ ->
        QuotaPopupSupport.showPopup(project, component, QuotaPopupLocation.ABOVE)
    }
    private var statusBar: StatusBar? = null
    // Each snapshot publishes one event per account. Redraw the row once for the whole batch.
    private val quotaUpdate = Timer(0) { updateWidget() }.apply { isRepeats = false }

    init {
        connection = ApplicationManager.getApplication().messageBus.connect(this)
        connection.subscribe(
            QuotaUsageListener.TOPIC,
            object : QuotaUsageListener {
                override fun onQuotaUpdated(
                    type: de.moritzf.quota.idea.common.QuotaProviderType,
                    quota: de.moritzf.quota.shared.ProviderQuota?,
                    error: String?,
                ) {
                    quotaUpdate.start()
                }
            },
        )
        connection.subscribe(QuotaSettingsListener.TOPIC, QuotaSettingsListener { updateWidget() })
        updateWidget()
    }

    override fun ID(): String = QuotaStatusBarWidgetFactory.ID

    override fun getComponent(): JComponent = widgetComponent

    override fun install(statusBar: StatusBar) {
        this.statusBar = statusBar
        updateWidget()
    }

    override fun dispose() {
        quotaUpdate.stop()
        connection.dispose()
    }

    private fun updateWidget() {
        val settings = QuotaSettingsState.getInstance()
        val inStatusBar = settings.location() == QuotaIndicatorLocation.STATUS_BAR
        widgetComponent.isVisible = inStatusBar
        if (inStatusBar) {
            widgetComponent.updateUsage(QuotaUsageService.getInstance(), settings.displayMode())
        }
        statusBar?.updateWidget(ID())
    }
}

internal class QuotaStatusBarIndicators(
    private val onClick: (Component, QuotaIndicatorData) -> Unit,
) : JPanel(GridLayout(1, 0)) {
    private val buttons = mutableListOf<QuotaIndicatorComponent>()

    init {
        isOpaque = false
    }

    fun updateUsage(service: QuotaUsageService, mode: QuotaDisplayMode) {
        val compact = mode == QuotaDisplayMode.COMPACT_BARS
        val bars = if (compact) service.getCompactIndicatorData() else emptyList()
        val readings = bars.ifEmpty { listOf(service.getEffectiveIndicatorData()) }
        val style = if (compact && bars.isEmpty()) QuotaDisplayMode.ICON_ONLY else mode

        // Keep focus and the popup anchor stable across quota refreshes.
        while (buttons.size > readings.size) remove(buttons.removeLast())
        while (buttons.size < readings.size) {
            buttons.add(QuotaIndicatorComponent(horizontalPadding = 4, onClick).also { add(it) })
        }
        readings.forEachIndexed { index, reading -> buttons[index].updateUsage(reading, style) }
    }
}

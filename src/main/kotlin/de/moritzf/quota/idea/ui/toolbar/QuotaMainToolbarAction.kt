package de.moritzf.quota.idea.ui.toolbar

import com.intellij.ide.impl.ProjectUtil
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.actionSystem.RightAlignedToolbarAction
import com.intellij.openapi.actionSystem.ex.CustomComponentAction
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.openapi.wm.WindowManager
import com.intellij.util.messages.MessageBusConnection
import com.intellij.util.ui.JBUI
import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.common.QuotaUsageListener
import de.moritzf.quota.idea.common.QuotaUsageService
import de.moritzf.quota.idea.settings.QuotaDisplayMode
import de.moritzf.quota.idea.settings.QuotaSettingsListener
import de.moritzf.quota.idea.settings.QuotaSettingsState
import de.moritzf.quota.idea.ui.indicator.QuotaIndicatorComponent
import de.moritzf.quota.idea.ui.indicator.QuotaIndicatorLocation
import de.moritzf.quota.idea.ui.popup.QuotaPopupLocation
import de.moritzf.quota.idea.ui.popup.QuotaPopupSupport
import de.moritzf.quota.shared.ProviderQuota
import java.awt.event.HierarchyEvent
import java.awt.event.MouseEvent
import javax.swing.JComponent
import javax.swing.JMenuItem
import javax.swing.Timer

private val toolbarProject = Key.create<Project>("quota.toolbar.project")

class QuotaMainToolbarAction :
    AnAction(), CustomComponentAction, RightAlignedToolbarAction, DumbAware {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(event: AnActionEvent) {
        val project = event.project
        // The title bar can sit outside the project data context. Keep this per presentation:
        // the action instance is shared by every open project window.
        event.presentation.putClientProperty(toolbarProject, project)
        event.presentation.isEnabledAndVisible =
            project != null &&
                !project.isDisposed &&
                QuotaSettingsState.getInstance().location() == QuotaIndicatorLocation.MAIN_TOOLBAR
    }

    override fun actionPerformed(event: AnActionEvent) {
        val project = event.project ?: return
        val button = (event.inputEvent as? MouseEvent)?.component
        if (button != null && button !is JMenuItem && button.isShowing) {
            QuotaPopupSupport.showPopup(project, button, QuotaPopupLocation.BELOW)
        } else {
            // Overflow menus disappear before the popup opens. Use the project window instead.
            val root = WindowManager.getInstance().getFrame(project)?.rootPane ?: return
            QuotaPopupSupport.showPopup(project, root, QuotaPopupLocation.WINDOW_TOP)
        }
    }

    override fun createCustomComponent(presentation: Presentation, place: String): JComponent {
        return QuotaIndicatorComponent(
                horizontalPadding = 6,
                onClick = { component, _ ->
                    val project =
                        presentation.getClientProperty(toolbarProject)?.takeUnless { it.isDisposed }
                            ?: ProjectUtil.getProjectForComponent(component)
                    if (project != null) {
                        QuotaPopupSupport.showPopup(project, component, QuotaPopupLocation.BELOW)
                    }
                },
            )
            .apply { border = JBUI.Borders.empty(6) }
            .also(::updateComponent)
            .also(::watchWhileShowing)
    }

    // IDE action updates can pause until the next input event. Refresh idle windows too.
    private fun watchWhileShowing(button: QuotaIndicatorComponent) {
        val refresh =
            Timer(0) { if (button.isShowing) updateComponent(button) }.apply { isRepeats = false }
        var connection: MessageBusConnection? = null
        button.addHierarchyListener { event ->
            if (event.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() == 0L)
                return@addHierarchyListener
            connection?.disconnect()
            connection = null
            refresh.stop()
            if (!button.isShowing) return@addHierarchyListener
            val bus = ApplicationManager.getApplication().messageBus.connect()
            connection = bus
            bus.subscribe(QuotaSettingsListener.TOPIC, QuotaSettingsListener { refresh.start() })
            bus.subscribe(
                QuotaUsageListener.TOPIC,
                object : QuotaUsageListener {
                    override fun onQuotaUpdated(
                        type: QuotaProviderType,
                        quota: ProviderQuota?,
                        error: String?,
                    ) {
                        refresh.start()
                    }
                },
            )
            refresh.start()
        }
    }

    override fun updateCustomComponent(component: JComponent, presentation: Presentation) {
        (component as? QuotaIndicatorComponent)?.let(::updateComponent)
    }

    private fun updateComponent(component: QuotaIndicatorComponent) {
        val service = QuotaUsageService.getInstance()
        component.updateUsage(
            data = service.getEffectiveIndicatorData(),
            displayMode =
                QuotaDisplayMode.sanitizeFor(
                    QuotaIndicatorLocation.MAIN_TOOLBAR,
                    QuotaSettingsState.getInstance().displayMode(),
                ),
        )
    }
}

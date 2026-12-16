package de.moritzf.quota.idea.ui

import com.intellij.mock.MockApplication
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPopupMenu
import com.intellij.openapi.actionSystem.ActionToolbar
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.KeyboardShortcut
import com.intellij.openapi.actionSystem.TimerListener
import com.intellij.openapi.client.ClientAppSession
import com.intellij.openapi.client.ClientSessionsManager
import com.intellij.openapi.extensions.PluginId
import com.intellij.openapi.util.ActionCallback
import com.intellij.openapi.util.Disposer
import com.intellij.ui.ExperimentalUI
import java.awt.Component
import java.awt.event.InputEvent
import java.util.function.Supplier
import javax.swing.JComponent
import javax.swing.JPopupMenu
import javax.swing.SwingUtilities
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/** IntelliJ tooltips and controls need a live application and a scheduler on the EDT. */
internal fun onFormEdt(block: MockApplication.() -> Unit) = SwingUtilities.invokeAndWait {
    val disposable = Disposer.newDisposable()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    try {
        val app = MockApplication.setUp(disposable)
        app.registerService(CoroutineScope::class.java, scope)
        app.registerService(ActionManager::class.java, FormActionManager())
        app.registerService(
            ClientSessionsManager::class.java,
            ClientSessionsManager<ClientAppSession>(scope),
        )
        app.registerService(
            ExperimentalUI::class.java,
            object : ExperimentalUI() {
                override fun saveCurrentValueAndReapplyDefaultLaf() = Unit

                override fun earlyInitValue() = true
            },
        )
        app.block()
    } finally {
        scope.cancel()
        Disposer.dispose(disposable)
    }
}

/** Collapsible groups and browser links look up shortcuts and popup menus during construction. */
private class FormActionManager : ActionManager() {
    private val action =
        object : AnAction() {
            override fun actionPerformed(e: AnActionEvent) = Unit
        }

    override fun getAction(id: String) = action

    override fun getActionOrStub(id: String) = action

    override fun getId(action: AnAction): String? = null

    @Suppress("OVERRIDE_DEPRECATION")
    override fun getActionIds(prefix: String) = emptyArray<String>()

    override fun getActionIdList(prefix: String) = emptyList<String>()

    override fun isGroup(id: String) = false

    override fun getKeyboardShortcut(id: String): KeyboardShortcut? = null

    override fun addTimerListener(listener: TimerListener) = Unit

    override fun removeTimerListener(listener: TimerListener) = Unit

    override fun registerAction(id: String, action: AnAction) = Unit

    override fun registerAction(id: String, action: AnAction, pluginId: PluginId?) = Unit

    override fun unregisterAction(id: String) = Unit

    override fun replaceAction(id: String, action: AnAction) = Unit

    override fun createActionPopupMenu(place: String, group: ActionGroup): ActionPopupMenu =
        object : ActionPopupMenu {
            override fun getComponent() = JPopupMenu()

            override fun getPlace() = place

            override fun getActionGroup() = group

            override fun setTargetComponent(component: JComponent) = Unit

            override fun setDataContext(dataProvider: Supplier<out DataContext>) = Unit
        }

    override fun createActionToolbar(
        place: String,
        group: ActionGroup,
        horizontal: Boolean,
    ): ActionToolbar = error("Not used")

    override fun tryToExecute(
        action: AnAction,
        inputEvent: InputEvent?,
        contextComponent: Component?,
        place: String?,
        now: Boolean,
    ): ActionCallback = error("Not used")
}

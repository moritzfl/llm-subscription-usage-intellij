package de.moritzf.quota.idea.ui

import com.intellij.mock.MockApplication
import com.intellij.openapi.client.ClientAppSession
import com.intellij.openapi.client.ClientSessionsManager
import com.intellij.openapi.util.Disposer
import com.intellij.ui.ExperimentalUI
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

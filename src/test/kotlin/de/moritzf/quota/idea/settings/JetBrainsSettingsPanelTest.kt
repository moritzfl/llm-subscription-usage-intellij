package de.moritzf.quota.idea.settings

import com.intellij.mock.MockApplication
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.openapi.util.Disposer
import com.intellij.ui.ExperimentalUI
import com.intellij.ui.components.ActionLink
import de.moritzf.quota.idea.auth.OAuthCredentialCoordinator
import de.moritzf.quota.idea.auth.OAuthCredentialStore
import de.moritzf.quota.idea.auth.QuotaAuthService
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.common.QuotaUsageService
import de.moritzf.quota.shared.auth.OAuthCredentials
import java.awt.Component
import javax.swing.AbstractButton
import javax.swing.JComboBox
import javax.swing.JLabel
import javax.swing.JScrollPane
import javax.swing.SwingUtilities
import javax.swing.text.JTextComponent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

class JetBrainsSettingsPanelTest {
    @Test
    fun inactivePanelDoesNotReadAnotherProvidersAuthStateOnReset() {
        SwingUtilities.invokeAndWait {
            val panel = JetBrainsSettingsPanel { null }
            panel.boundAccountId = "openai"
            panel.boundAccount = ProviderAccount("openai", "openai", "OpenAI")
            panel.updateFields()
            panel.updateStatus()
            panel.updateResponseArea()
        }
    }

    @Test
    fun connectionMethodShowsOnlyRelevantRowsAndKeepsDrafts() = withServices {
        val account =
            ProviderAccount("jetbrains", QuotaProviderType.JETBRAINS.id, "JetBrains AI").apply {
                setExtra(ProviderAccount.EXTRA_JETBRAINS_EXECUTABLE, "/saved/air")
                setExtra(ProviderAccount.EXTRA_JETBRAINS_SOURCE, "workspace:example")
            }
        val panel = JetBrainsSettingsPanel { null }
        panel.boundAccountId = account.id
        panel.boundAccount = account
        panel.updateFields()

        val combos = panel.descendants().filterIsInstance<JComboBox<*>>()
        val method = combos.single {
            it.itemCount > 0 && it.getItemAt(0) == message("settings.jetbrains.cli")
        }
        val source = combos.single { it !== method }
        val executable = panel.descendants().filterIsInstance<TextFieldWithBrowseButton>().single()
        val login =
            panel.descendants().filterIsInstance<ActionLink>().single {
                it.text == message("settings.login.logIn")
            }
        val loadSources =
            panel.descendants().filterIsInstance<AbstractButton>().single {
                it.text == message("settings.jetbrains.loadSources")
            }

        assertTrue(executable.visibleIn(panel))
        assertFalse(login.visibleIn(panel))
        assertFalse(source.visibleIn(panel))
        assertFalse(loadSources.visibleIn(panel))
        assertTrue(
            panel.hasVisibleText("Run air login first"),
            panel.visibleTexts().joinToString(" | "),
        )
        assertTrue(panel.hasVisibleText(message("settings.jetbrains.docs")))
        assertFalse(panel.hasVisibleText("undocumented JetBrains endpoints"))
        assertFalse(panel.hasVisibleText("Load sources after login"))

        executable.text = "/draft/air"
        method.selectedIndex = 1
        assertFalse(executable.visibleIn(panel))
        assertTrue(login.visibleIn(panel))
        assertTrue(source.visibleIn(panel))
        assertTrue(loadSources.visibleIn(panel))
        assertFalse(panel.hasVisibleText("Run air login first"))
        assertFalse(panel.hasVisibleText(message("settings.jetbrains.docs")))
        assertTrue(panel.hasVisibleText("undocumented JetBrains endpoints"))
        assertTrue(panel.hasVisibleText("Unofficial browser login"))
        assertTrue(panel.hasVisibleText("Load sources after login"))

        val loginDraft = account.snapshot()
        panel.writeAccountFields(loginDraft)
        assertEquals("login", loginDraft.extra(ProviderAccount.EXTRA_JETBRAINS_METHOD))
        assertEquals("/draft/air", loginDraft.extra(ProviderAccount.EXTRA_JETBRAINS_EXECUTABLE))
        assertEquals("workspace:example", loginDraft.extra(ProviderAccount.EXTRA_JETBRAINS_SOURCE))

        val text = method.getItemAt(1).toString()
        val requiredWidth = method.getFontMetrics(method.font).stringWidth(text) + 32
        for (width in listOf(420, 760)) {
            panel.setSize(width, 850)
            layoutHeadless(panel)
            assertTrue(
                method.width >= requiredWidth,
                "At ${width}px, dropdown ${method.width}px must fit its ${requiredWidth}px label",
            )
            val scroll = panel.descendants().filterIsInstance<JScrollPane>().first()
            assertFalse(scroll.horizontalScrollBar.isVisible, "No horizontal scroll at ${width}px")
        }

        method.selectedIndex = 0
        val cliDraft = account.snapshot()
        panel.writeAccountFields(cliDraft)
        assertEquals(null, cliDraft.extra(ProviderAccount.EXTRA_JETBRAINS_METHOD))
        assertEquals("/draft/air", cliDraft.extra(ProviderAccount.EXTRA_JETBRAINS_EXECUTABLE))
        assertEquals("workspace:example", cliDraft.extra(ProviderAccount.EXTRA_JETBRAINS_SOURCE))
        assertTrue(executable.visibleIn(panel))
        assertFalse(source.visibleIn(panel))
    }

    private fun Component.visibleIn(root: Component): Boolean =
        generateSequence(this) { it.parent }.takeWhile { it !== root }.all { it.isVisible }

    private fun JetBrainsSettingsPanel.hasVisibleText(text: String): Boolean =
        visibleTexts().any { it.contains(text) }

    private fun JetBrainsSettingsPanel.visibleTexts(): List<String> =
        descendants().mapNotNull { component ->
            val value =
                when (component) {
                    is JLabel -> component.text
                    is AbstractButton -> component.text
                    is JTextComponent -> component.text
                    else -> null
                }
            value?.takeIf { component.visibleIn(this) }?.replace(Regex("\\s+"), " ")
        }

    private fun withServices(block: () -> Unit) {
        SwingUtilities.invokeAndWait {
            val disposable = Disposer.newDisposable()
            val app = MockApplication.setUp(disposable)
            val settings = QuotaSettingsState()
            val authScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            app.registerService(
                com.intellij.openapi.client.ClientSessionsManager::class.java,
                com.intellij.openapi.client.ClientSessionsManager<
                    com.intellij.openapi.client.ClientAppSession,
                >(
                    uiScope,
                ),
            )
            app.registerService(CoroutineScope::class.java, uiScope)
            app.registerService(
                com.intellij.openapi.actionSystem.ActionManager::class.java,
                CompatibleSettingsPanelTest.FormActionManager(),
            )
            app.registerService(
                ExperimentalUI::class.java,
                object : ExperimentalUI() {
                    override fun saveCurrentValueAndReapplyDefaultLaf() = Unit

                    override fun earlyInitValue() = true
                },
            )
            val store =
                object : OAuthCredentialStore {
                    override val coordinator = OAuthCredentialCoordinator()

                    override fun load() = null

                    override fun save(credentials: OAuthCredentials) = Unit

                    override fun clear() = Unit
                }
            val auth =
                QuotaAuthService(scope = authScope, credentialStoreFactory = { _, _ -> store })
            val usage =
                QuotaUsageService(
                    providers = emptyList(),
                    settingsProvider = { settings },
                    updatePublisher = {},
                    scheduleOnInit = false,
                )
            app.registerService(QuotaSettingsState::class.java, settings)
            app.registerService(QuotaAuthService::class.java, auth)
            app.registerService(QuotaUsageService::class.java, usage)
            try {
                block()
            } finally {
                usage.dispose()
                auth.dispose()
                uiScope.cancel()
                Disposer.dispose(disposable)
            }
        }
    }
}

package de.moritzf.quota.idea.settings

import com.intellij.mock.MockApplication
import com.intellij.openapi.options.ConfigurationException
import com.intellij.ui.components.JBPasswordField
import de.moritzf.quota.idea.common.AzureQuotaProvider
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.common.QuotaUsageService
import de.moritzf.quota.idea.mcp.VisionProvider
import de.moritzf.quota.idea.openai.OpenAiProxyApiKeyStore
import de.moritzf.quota.idea.openai.OpenAiProxyService
import de.moritzf.quota.idea.ui.onFormEdt
import de.moritzf.quota.idea.ui.writeUiSnapshot
import java.awt.Container
import java.nio.file.Path
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JPanel
import javax.swing.JTabbedPane
import javax.swing.JTextField
import javax.swing.JToggleButton
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProviderTestConnectionTest {
    private fun registerProxy(): OpenAiProxyService {
        val app =
            com.intellij.openapi.application.ApplicationManager.getApplication() as MockApplication
        val keyStore = OpenAiProxyApiKeyStore()
        val proxy =
            OpenAiProxyService(
                apiKeyStore = keyStore,
                executor = java.util.concurrent.Executor { error("Must not start proxy") },
            )
        app.registerService(OpenAiProxyService::class.java, proxy)
        return proxy
    }

    @Test
    fun portPreviewAndApplyUseTheDraftEvenBeforeTheServerRestarts() = onEdt {
        val proxy = registerProxy()
        val settings = QuotaSettingsState.getInstance()
        settings.openAiProxyEnabled = true
        val panel = SubscriptionProxySettingsPanel()
        val tabs =
            JTabbedPane().apply {
                addTab("Accounts", JPanel())
                addTab("Proxy", verticalScrollPane(panel))
            }
        panel.proxyEnabledCheckBox.isSelected = true
        val port =
            panel.descendants().filterIsInstance<ProxyNumberField>().single {
                it.label == message("settings.proxy.port")
            }
        val copy =
            panel.descendants().filterIsInstance<CopyButton>().single {
                it.accessibleContext.accessibleName == message("settings.proxy.url.copy")
            }
        val url =
            panel.descendants().filterIsInstance<JTextField>().single {
                it.text == OpenAiProxyService.localBaseUrl(settings.openAiProxyPort)
            }
        for (invalid in listOf("", "0", "65536", "1.5")) {
            port.text = invalid
            assertNull(panel.draftBaseUrl())
            assertTrue(url.text.isBlank())
            assertFalse(copy.isEnabled)
            assertTrue(panel.isModified(settings))
            assertFailsWith<ConfigurationException> { panel.applyTo(settings.state) }
            assertEquals(1, tabs.selectedIndex)
        }
        port.text = "45678"
        assertTrue(copy.isEnabled)
        assertEquals("http://127.0.0.1:45678", panel.draftBaseUrl())
        assertEquals(panel.draftBaseUrl(), url.text)
        val draft = settings.state
        panel.applyTo(draft)
        assertEquals(45678, draft.openAiProxyPort)
        assertEquals(OpenAiProxyService.DEFAULT_PORT, settings.openAiProxyPort)
        proxy.dispose()
    }

    @Test
    fun proxyKeyVisibilityKeepsTheRowStillAndRemasksOnTabChangeAndReplacement() = onFormEdt {
        registerService(QuotaSettingsState::class.java, QuotaSettingsState())
        registerService(OpenAiProxyApiKeyStore::class.java, OpenAiProxyApiKeyStore())
        val panel = SubscriptionProxySettingsPanel()
        val tabs =
            JTabbedPane().apply {
                addTab("Proxy", panel)
                addTab("Accounts", JPanel())
            }
        val field = fields(panel).single()
        val toggle =
            panel.descendants().filterIsInstance<JToggleButton>().single {
                it.toolTipText == message("settings.proxy.key.show")
            }
        val generate =
            panel.descendants().filterIsInstance<JButton>().single {
                it.text == message("settings.proxy.key.generate")
            }
        fun bounds() =
            listOf(field.bounds, toggle.parent.bounds) + toggle.parent.components.map { it.bounds }
        tabs.addNotify()
        try {
            field.text = "example"
            for (width in listOf(520, 800)) {
                panel.setSize(width, 1200)
                layoutHeadless(panel)
                assertTrue(field.echoCharIsSet())
                assertEquals(message("settings.show"), toggle.text)
                val masked = bounds()
                val minimum = toggle.parent.minimumSize
                toggle.doClick(0)
                layoutHeadless(panel)
                assertFalse(field.echoCharIsSet())
                assertEquals(message("settings.hide"), toggle.text)
                assertEquals(
                    message("settings.proxy.key.hide"),
                    toggle.accessibleContext.accessibleName,
                )
                assertTrue(toggle.selectedIcon != null && toggle.selectedIcon != toggle.icon)
                assertEquals(masked, bounds())
                assertEquals(minimum, toggle.parent.minimumSize)
                toggle.doClick(0)
                layoutHeadless(panel)
                assertEquals(masked, bounds())
            }
            toggle.doClick(0)
            tabs.selectedIndex = 1
            tabs.selectedIndex = 0
            assertTrue(field.echoCharIsSet())
            assertEquals(message("settings.show"), toggle.text)
            toggle.doClick(0)
            generate.doClick(0)
            assertTrue(field.echoCharIsSet())
            assertTrue(panel.isProxyApiKeyModified())
            toggle.doClick(0)
            field.text = ""
            assertTrue(field.echoCharIsSet())
            assertFalse(toggle.isEnabled)
        } finally {
            tabs.removeNotify()
        }
    }

    @Test
    fun completionDraftSelectionSurvivesModelRefreshAndWorksWhileProxyIsOff() = onEdt {
        val proxy = registerProxy()
        val settings = QuotaSettingsState.getInstance()
        settings.addAccount(QuotaProviderType.OPENAI_COMPATIBLE)
        settings.addAccount(QuotaProviderType.GITHUB)
        val panel =
            SubscriptionProxySettingsPanel(
                testSettingsProvider = { ProxyTestSettings(settings.state) },
            )
        val models =
            listOf(
                de.moritzf.proxy.subscription.SubscriptionProxyModel(
                    "draft-model",
                    "draft-model",
                    "openai-compatible",
                    "Draft",
                    "openai",
                    setOf(de.moritzf.proxy.subscription.SubscriptionProxyRoute.CHAT_COMPLETIONS),
                ),
            )
        val combo = panel.descendants().filterIsInstance<JComboBox<*>>().single()
        panel.refreshAfterApply()
        val providers =
            QuotaSettingsState.SUBSCRIPTION_PROXY_SUPPORTED_PROVIDERS.map { it.displayName }
        val offered =
            panel.descendants().filterIsInstance<JCheckBox>().filter {
                it.isVisible && it.text in providers
            }
        assertEquals(
            setOf(
                QuotaProviderType.GITHUB.displayName,
                QuotaProviderType.OPENAI_COMPATIBLE.displayName,
            ),
            offered.map { it.text }.toSet(),
        )
        panel.refreshCompletionsModelCombo(models)
        assertFalse(panel.isModified(settings), "No model selected in a fresh installation")
        combo.selectedItem = "draft-model"
        val testButton =
            panel.descendants().filterIsInstance<JButton>().single {
                it.text == message("modelTest.completion.title")
            }
        assertTrue(testButton.isEnabled)
        val timeout =
            panel.descendants().filterIsInstance<ProxyNumberField>().single {
                it.label == message("settings.proxy.fim.timeout")
            }
        timeout.text = "29"
        assertFalse(testButton.isEnabled)
        val scroll = verticalScrollPane(panel)
        scroll.setSize(520, 2000)
        layoutHeadless(scroll)
        assertFalse(scroll.horizontalScrollBar.isVisible)
        assertTrue(timeout.isVisible && timeout.height > 0)
        val keyButtons = panel.descendants().filterIsInstance<JButton>()
        val copyKey = keyButtons.single {
            it.accessibleContext.accessibleName == message("settings.proxy.key.copy")
        }
        val generateKey = keyButtons.single { it.text == message("settings.proxy.key.generate") }
        assertTrue(
            copyKey.x + copyKey.width <= generateKey.x,
            "Copy and Generate overlap: ${copyKey.bounds}, ${generateKey.bounds}",
        )
        panel.setSize(520, panel.preferredSize.height)
        layoutHeadless(panel)
        panel.writeUiSnapshot("proxy-settings")
        assertFailsWith<ConfigurationException> { panel.applyTo(settings.state) }
        timeout.text = "15"
        assertTrue(testButton.isEnabled)
        assertEquals(15, panel.captureTestSettings().settings.proxyCompletionsTimeoutSeconds)
        assertFalse(panel.proxyEnabledCheckBox.isSelected)
        assertEquals("draft-model", panel.captureTestSettings().settings.proxyCompletionsModelId)
        timeout.text = ""
        combo.selectedItem = "-"
        panel.refreshCompletionsModelCombo(models)
        assertEquals("-", combo.selectedItem)
        assertFalse(panel.captureTestSettings().settings.proxyCompletionsEnabled)
        assertFalse(panel.isModified(settings))
        proxy.dispose()
    }

    @Test
    fun providerMediaTestsCaptureUnsavedKeysAndNeverFallBackWhenDraftKeyIsCleared() = onEdt {
        val panels =
            listOf(
                MistralSettingsPanel({ null }) to VisionProvider.MISTRAL,
                ZaiSettingsPanel({ null }) to VisionProvider.ZAI,
                OllamaSettingsPanel({ null }) to VisionProvider.OLLAMA,
            )
        panels.forEach { (panel, provider) ->
            val account =
                ProviderAccount("unsaved-${provider.name}", provider.providerType.id, "Draft")
            panel.boundAccount = account
            panel.boundAccountId = account.id
            val keyField = fields(panel).single { it.toolTipText?.contains("API key") == true }
            keyField.text = "unsaved-key"
            val captured = panel.testConnection()
            keyField.text = ""
            val cleared = panel.prepareVisionTest(provider, "selected-before-apply")
            keyField.text = "a-different-key"
            panel.boundAccount = ProviderAccount("sibling", provider.providerType.id, "Sibling")
            panel.boundAccountId = "sibling"
            assertEquals("unsaved-key", captured.apiKey { error("Must not read saved keys") })
            assertEquals(account.id, captured.account.id)
            val failure =
                assertFailsWith<IllegalStateException> {
                    cleared(Path.of("unused.png"), "Describe this image")
                }
            assertTrue(failure.message.orEmpty().contains("API key missing"), failure.message)
        }
    }

    @Test
    fun azureTestsKeepUnsavedTargetAndSubscriptionSnapshot() = onEdt {
        val panel = AzureSettingsPanel()
        val account = ProviderAccount("azure", QuotaProviderType.AZURE.id, "Azure")
        panel.boundAccount = account
        panel.boundAccountId = account.id
        panel.subscriptionField.text = "11111111-1111-1111-1111-111111111111"
        panel.resourceField.text = "draft-resource"
        panel.deploymentsField.text = "draft-model"
        val captured = panel.testConnection()
        panel.subscriptionField.text = "another-subscription"
        panel.resourceField.text = "another-resource"
        val config = AzureQuotaProvider.configFor(captured.account)
        assertEquals("11111111-1111-1111-1111-111111111111", config.subscriptionId)
        assertEquals("draft-resource", config.resourceName)
        assertEquals(listOf("draft-model"), config.deploymentNames)
        assertTrue(account.extras.isEmpty())
    }

    private fun fields(component: Container): List<JBPasswordField> =
        component.components.flatMap {
            when (it) {
                is JBPasswordField -> listOf(it)
                is Container -> fields(it)
                else -> emptyList()
            }
        }

    private fun onEdt(block: () -> Unit) = onFormEdt {
        val settings = QuotaSettingsState()
        registerService(QuotaSettingsState::class.java, settings)
        val usage =
            QuotaUsageService(
                providers = emptyList(),
                settingsProvider = { settings },
                updatePublisher = {},
                scheduleOnInit = false,
            )
        registerService(QuotaUsageService::class.java, usage)
        try {
            block()
        } finally {
            usage.dispose()
        }
    }
}

package de.moritzf.quota.idea.ui.popup

import com.intellij.ide.passwordSafe.PasswordSafe
import com.intellij.mock.MockApplication
import com.intellij.openapi.util.Disposer
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import de.moritzf.quota.idea.MemoryPasswordSafe
import de.moritzf.quota.idea.common.ProviderSnapshot
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.common.QuotaUsageSnapshot
import de.moritzf.quota.idea.compatible.CompatibleApiKeyStore
import de.moritzf.quota.idea.openai.OpenAiProxyStatus
import de.moritzf.quota.idea.settings.ProviderAccount
import de.moritzf.quota.idea.settings.QuotaDisplayMode
import de.moritzf.quota.idea.settings.QuotaSettingsState
import de.moritzf.quota.idea.ui.indicator.QuotaIcons
import de.moritzf.quota.idea.ui.indicator.QuotaIndicatorComponent
import de.moritzf.quota.idea.ui.indicator.QuotaIndicatorData
import de.moritzf.quota.idea.ui.writeUiSnapshot
import de.moritzf.quota.litellm.LiteLlmQuota
import java.awt.Component
import java.awt.Container
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import javax.accessibility.AccessibleRole
import javax.swing.JComponent
import javax.swing.JProgressBar
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

class ConnectionOnlyUiTest {
    @Test
    fun everyIndicatorStyleUsesClickableNeutralIconWithoutQuota() = onEdt { settings ->
        val account = addConnection(settings)
        var clicks = 0
        val indicator =
            QuotaIndicatorComponent(4) { _, data ->
                assertEquals(account.id, data.accountId)
                clicks++
            }
        val data = QuotaIndicatorData(QuotaProviderType.OPENAI_COMPATIBLE, null, null, account.id)
        QuotaDisplayMode.entries.forEach { mode ->
            indicator.updateUsage(data, mode)
            val icon = assertIs<JBLabel>(indicator.components.single())
            assertSame(QuotaIcons.STATUS, icon.icon)
            assertEquals(
                "API connection configured · Quota tracking unsupported",
                indicator.toolTipText,
            )
            assertEquals(indicator.toolTipText, indicator.getToolTipText(null))
            indicator.setSize(32, 24)
            for (button in listOf(MouseEvent.BUTTON1, MouseEvent.BUTTON3)) {
                for (id in listOf(MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED)) {
                    indicator.dispatchEvent(
                        MouseEvent(
                            indicator,
                            id,
                            System.currentTimeMillis(),
                            0,
                            1,
                            1,
                            1,
                            false,
                            button,
                        ),
                    )
                }
            }
        }
        assertEquals(QuotaDisplayMode.entries.size, clicks)

        CompatibleApiKeyStore.forAccount(account.id).clear()
        indicator.updateUsage(data, QuotaDisplayMode.PERCENTAGE_BAR)
        assertTrue(indicator.toolTipText.contains("needs setup"))
        assertFalse(indicator.toolTipText.contains("not logged in", ignoreCase = true))

        indicator.updateUsage(
            QuotaIndicatorData(QuotaProviderType.LITELLM, LiteLlmQuota(25.0, 100.0), null),
            QuotaDisplayMode.PERCENTAGE_BAR,
        )
        assertFalse(indicator.components.single() is JBLabel)
        assertTrue(indicator.toolTipText.contains("key budget used"))
    }

    @Test
    fun keyboardAndAssistiveTechnologyActivateTheCurrentIndicatorAccount() = onEdt { settings ->
        val first = addConnection(settings)
        val second = addConnection(settings, type = QuotaProviderType.LITELLM)
        val activations = mutableListOf<String>()
        val indicator = QuotaIndicatorComponent(4) { _, data -> activations.add(data.accountId) }
        fun press(key: Int) {
            for (release in listOf(false, true)) {
                val stroke = KeyStroke.getKeyStroke(key, 0, release)
                indicator
                    .getActionForKeyStroke(stroke)
                    ?.actionPerformed(
                        ActionEvent(indicator, ActionEvent.ACTION_PERFORMED, null),
                    )
            }
        }
        indicator.updateUsage(
            QuotaIndicatorData(QuotaProviderType.OPENAI_COMPATIBLE, null, null, first.id),
            QuotaDisplayMode.ICON_ONLY,
        )
        val context = indicator.accessibleContext
        assertTrue(indicator.isFocusable)
        assertEquals(AccessibleRole.PUSH_BUTTON, context.accessibleRole)
        assertEquals(message("quota.indicator.connections"), context.accessibleName)
        press(KeyEvent.VK_ENTER)
        indicator.updateUsage(
            QuotaIndicatorData(
                QuotaProviderType.LITELLM,
                LiteLlmQuota(25.0, 100.0),
                null,
                second.id,
            ),
            QuotaDisplayMode.PERCENTAGE_BAR,
        )
        assertEquals(message("quota.indicator.usage"), context.accessibleName)
        assertEquals(indicator.toolTipText, context.accessibleDescription)
        assertTrue(
            indicator.preferredSize.width >= indicator.components.single().preferredSize.width,
        )
        press(KeyEvent.VK_SPACE)
        indicator.isEnabled = false
        press(KeyEvent.VK_ENTER)
        assertEquals(listOf(first.id, second.id), activations)
    }

    @Test
    fun apiOnlyPopupShowsConnectionsAndActualLocalProxyState() = onEdt { settings ->
        addConnection(settings, "Work")
        addConnection(settings, "Personal")
        var proxy = OpenAiProxyStatus(false, false, "http://127.0.0.1:14621", null)
        var settingsOpened = false
        val panel =
            QuotaPopupContentPanel(proxyStatusProvider = { proxy }) { settingsOpened = true }
        panel.update(QuotaUsageSnapshot(emptyMap()))
        val labels = texts(panel)
        assertTrue("API Connections" in labels)
        assertTrue(labels.any { it.contains("(Work)") })
        assertTrue(labels.any { it.contains("(Personal)") })
        assertEquals(2, labels.count { it == "API key configured" })
        assertEquals(1, labels.count { it == message("quota.popup.connections.noQuota") })
        assertTrue("Off" in labels)
        assertNoQuotaUi(panel)
        visibleComponents(panel).filterIsInstance<ActionLink>().single().doClick()
        assertTrue(settingsOpened)

        proxy = proxy.copy(enabled = true)
        panel.update(QuotaUsageSnapshot(emptyMap()))
        assertTrue("Starting…" in texts(panel))
        proxy = proxy.copy(error = "Address already in use")
        panel.update(QuotaUsageSnapshot(emptyMap()))
        assertTrue("Failed to start" in texts(panel))
        assertTrue("Address already in use" in texts(panel))
        proxy = proxy.copy(running = true, error = null)
        panel.update(QuotaUsageSnapshot(emptyMap()))
        assertTrue("Running" in texts(panel))
        assertTrue(proxy.baseUrl in texts(panel))
        assertNoQuotaUi(panel)
        render(panel, "connection-only-popup")
    }

    @Test
    fun hidingConnectionsAndMissingCredentialsDoNotBecomeLoginOrQuotaErrors() = onEdt { settings ->
        val account = addConnection(settings)
        CompatibleApiKeyStore.forAccount(account.id).clear()
        val panel =
            QuotaPopupContentPanel(
                proxyStatusProvider = {
                    OpenAiProxyStatus(false, false, "http://127.0.0.1:14621", null)
                },
            ) {}
        panel.update(QuotaUsageSnapshot(emptyMap()))
        assertTrue("Connection needs setup" in texts(panel))
        assertNoQuotaUi(panel)

        account.hiddenFromPopup = true
        panel.update(QuotaUsageSnapshot(emptyMap()))
        assertTrue(texts(panel).any { it.contains("All connections are hidden") })
        assertTrue(texts(panel).any { it.contains(message("settings.account.showConnection")) })
        assertFalse(texts(panel).any { it.contains("api.example.com") })
        assertNoQuotaUi(panel)
    }

    @Test
    fun mixedPopupKeepsLiteLlmBudgetAndUnavailableBudgetDistinctFromUnsupportedQuota() =
        onEdt { settings ->
            addConnection(settings)
            val panel =
                QuotaPopupContentPanel(
                    proxyStatusProvider = {
                        OpenAiProxyStatus(false, false, "http://127.0.0.1:14621", null)
                    },
                ) {}
            panel.update(QuotaUsageSnapshot(emptyMap()))
            val liteLlm = addConnection(settings, type = QuotaProviderType.LITELLM)
            panel.update(
                QuotaUsageSnapshot(
                    mapOf(
                        QuotaProviderType.LITELLM to
                            ProviderSnapshot(LiteLlmQuota(25.0, 100.0), null),
                    ),
                ),
            )
            assertFalse(panel.isConnectionOnly)
            assertTrue("Subscription Usage" in texts(panel))
            assertTrue(texts(panel).any { it.contains("key budget used") })
            assertTrue(message("quota.refresh.title") in texts(panel))
            assertTrue(visibleComponents(panel).any { it is JProgressBar })
            panel.update(
                QuotaUsageSnapshot(
                    mapOf(
                        QuotaProviderType.LITELLM to
                            ProviderSnapshot(null, "Key budget unavailable"),
                    ),
                ),
            )
            assertTrue("Key budget unavailable" in texts(panel))
            assertFalse(message("quota.popup.connections.noQuota") in texts(panel))
            assertTrue(message("quota.refresh.title") in texts(panel))
            assertFalse(texts(panel).any { it.startsWith("loading", ignoreCase = true) })

            settings.removeAccount(liteLlm.id)
            panel.update(QuotaUsageSnapshot(emptyMap()))
            assertTrue(panel.isConnectionOnly)
            assertNoQuotaUi(panel)
        }

    @Test
    fun emptyPopupExplainsTheNextStepAndFocusesItsOnlyAction() = onEdt { settings ->
        settings.noStateLoaded()
        var opened = 0
        val panel = QuotaPopupContentPanel { opened++ }
        fun checkState(key: String) {
            panel.update(QuotaUsageSnapshot(emptyMap()))
            assertTrue(message(key) in texts(panel))
            val action = visibleComponents(panel).filterIsInstance<ActionLink>().single()
            assertSame(action, panel.preferredFocus)
            action.doClick(0)
        }
        checkState("quota.popup.empty")
        val account = addConnection(settings, type = QuotaProviderType.LITELLM)
        account.hiddenFromPopup = true
        checkState("quota.popup.hidden")
        render(panel, "hidden-quota-popup")
        account.hiddenFromPopup = false
        CompatibleApiKeyStore.forAccount(account.id).clear()
        checkState("quota.popup.setup")
        assertEquals(3, opened)
    }

    @Test
    fun refreshRowKeepsOneSlotPerVisibleAccountThroughLoadingAndErrors() = onEdt { settings ->
        val now = Clock.System.now()
        val accounts =
            listOf("Work", "Home", "Personal", "Testing", "Team", "Staging", "Other").map {
                addConnection(settings, it, QuotaProviderType.LITELLM)
            }
        accounts.last().hiddenFromPopup = true
        val state =
            QuotaUsageSnapshot(
                emptyMap(),
                accounts
                    .mapIndexed { index, account ->
                        account.id to
                            if (index == 4) ProviderSnapshot(null, "No key budget")
                            else
                                ProviderSnapshot(
                                    LiteLlmQuota(5.0, 100.0, fetchedAt = now - (index + 1).minutes),
                                    null,
                                )
                    }
                    .toMap(),
            )
        val panel =
            QuotaPopupContentPanel(
                refreshDuration = { if (it == accounts[2].id) 1.minutes else null },
            ) {}
        panel.update(state)
        render(panel, "multi-account-popup")
        val footer = visibleComponents(panel).filterIsInstance<RefreshStatusRow>().single()
        fun visibleIcons() =
            footer.components.filterIsInstance<JBLabel>().filter { it.icon != null }
        val icons = visibleIcons()
        assertEquals(6, icons.size)
        val bounds = icons.map { it.bounds }
        val height = footer.preferredSize.height
        assertTrue(texts(footer).none { it.contains(" ago") })
        assertTrue("LiteLLM (Team)" in texts(panel))
        assertFalse("LiteLLM (Other)" in texts(panel))
        assertEquals(
            accounts.dropLast(1).map { "LiteLLM (${it.name})" },
            icons.map { it.accessibleContext.accessibleName },
        )
        assertTrue("1 minute ago" in icons[0].getToolTipText(null))
        assertTrue("Refreshing" in icons[2].getToolTipText(null))
        assertTrue("No key budget" in icons[4].getToolTipText(null))
        assertTrue(footer.y + footer.height <= panel.height)
        assertEquals(1, footer.components.map { it.y }.distinct().size)
        visibleComponents(footer).filterIsInstance<JBLabel>().forEach {
            val bounds = SwingUtilities.convertRectangle(it.parent, it.bounds, footer)
            assertTrue(
                footer.contains(bounds.x, bounds.y) &&
                    bounds.maxX <= footer.width &&
                    bounds.maxY <= footer.height,
                "${it.text} $bounds outside footer ${footer.size}",
            )
        }
        panel.update(QuotaUsageSnapshot(emptyMap()))
        render(panel, "multi-account-loading")
        assertEquals(height, footer.preferredSize.height)
        assertEquals(icons, visibleIcons())
        assertEquals(bounds, visibleIcons().map { it.bounds })
        assertTrue(message("quota.refresh.never") in icons[0].getToolTipText(null))
        assertTrue(message("quota.popup.loading") in texts(panel))
    }

    private fun assertNoQuotaUi(panel: JComponent) {
        assertFalse(visibleComponents(panel).any { it is JProgressBar })
        assertFalse(
            texts(panel).any {
                it.contains("Not logged in") || it == message("quota.refresh.title")
            },
        )
    }

    private fun addConnection(
        settings: QuotaSettingsState,
        name: String = "Gateway",
        type: QuotaProviderType = QuotaProviderType.OPENAI_COMPATIBLE,
    ): ProviderAccount =
        settings.addAccount(type).apply {
            id = ProviderAccount.newId()
            this.name = name
            setExtra(ProviderAccount.EXTRA_COMPATIBLE_BASE_URL, "https://api.example.com/v1")
            CompatibleApiKeyStore.forAccount(id).save("test-key")
        }

    private fun visibleComponents(component: Component): List<Component> =
        if (!component.isVisible) emptyList()
        else
            listOf(component) +
                (component as? Container)?.components.orEmpty().flatMap(::visibleComponents)

    private fun texts(panel: JComponent): List<String> =
        visibleComponents(panel).filterIsInstance<JBLabel>().map { it.text.orEmpty() }

    private fun render(panel: JComponent, name: String) {
        panel.size = panel.preferredSize
        fun layout(component: Container) {
            component.doLayout()
            component.components.filterIsInstance<Container>().forEach(::layout)
        }
        repeat(2) { layout(panel) }
        panel.writeUiSnapshot(name)
    }

    private fun onEdt(block: (QuotaSettingsState) -> Unit) {
        SwingUtilities.invokeAndWait {
            val disposable = Disposer.newDisposable()
            val app = MockApplication.setUp(disposable)
            val settings = QuotaSettingsState()
            app.registerService(QuotaSettingsState::class.java, settings)
            app.registerService(PasswordSafe::class.java, MemoryPasswordSafe())
            try {
                block(settings)
            } finally {
                Disposer.dispose(disposable)
            }
        }
    }
}

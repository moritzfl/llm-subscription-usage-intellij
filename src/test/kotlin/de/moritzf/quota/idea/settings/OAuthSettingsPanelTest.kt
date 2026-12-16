package de.moritzf.quota.idea.settings

import com.intellij.ui.components.ActionLink
import de.moritzf.quota.idea.auth.OAuthCredentialCoordinator
import de.moritzf.quota.idea.auth.OAuthCredentialStore
import de.moritzf.quota.idea.auth.QuotaAuthService
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.common.QuotaProvider
import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.common.QuotaUsageService
import de.moritzf.quota.idea.ui.onFormEdt
import de.moritzf.quota.openai.OpenAiCodexQuota
import de.moritzf.quota.shared.auth.OAuthCredentials
import javax.swing.JPasswordField
import javax.swing.JScrollPane
import javax.swing.JTextField
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestScope

class OAuthSettingsPanelTest {
    @Test
    fun codexShowsOnlyKnownIdentityFieldsAndClearsThemWhenSwitchingAccounts() = withAuth {
        val panel = OpenAiSettingsPanel()
        panel.boundAccountId = QuotaProviderType.OPEN_AI.id
        panel.updateFields()
        val fields = panel.descendants().filterIsInstance<JTextField>()
        val id = fields.single { it.text == "account-123" }
        val email = fields.single { it.text == "user@example.test" }
        assertTrue(id.isVisible && email.isVisible)
        email.selectAll()
        panel.updateStatus()
        assertEquals(email.text, email.selectedText)
        panel.boundAccountId = "logged-out"
        panel.updateFields()
        for (field in listOf(id, email)) {
            assertFalse(field.isVisible)
            assertEquals("", field.text)
        }
    }

    @Test
    fun claudeCodeEntryIsAvailableOnlyDuringLoginAndClearsOnCancel() = withAuth {
        val panel = ClaudeSettingsPanel({ null })
        panel.boundAccountId = QuotaProviderType.CLAUDE.id
        panel.updateFields()
        val code = panel.descendants().filterIsInstance<JPasswordField>().single()
        val links = panel.descendants().filterIsInstance<ActionLink>()
        assertFalse(code.isVisible)
        links.single { it.text == message("settings.login.logInWith", "Claude") }.doClick()
        assertTrue(code.isVisible && code.isEnabled)
        code.text = "example#state"
        panel.setSize(420, 540)
        layoutHeadless(panel)
        assertFalse(
            panel
                .descendants()
                .filterIsInstance<JScrollPane>()
                .first()
                .horizontalScrollBar
                .isVisible,
        )
        links.single { it.text == message("settings.login.cancel") }.doClick()
        assertFalse(code.isVisible)
        assertTrue(code.password.isEmpty())
    }

    private fun withAuth(block: () -> Unit) = onFormEdt {
        val provider =
            object : QuotaProvider {
                override val type = QuotaProviderType.OPEN_AI

                override fun getLastQuota() = OpenAiCodexQuota(email = "user@example.test")

                override fun clearData(error: String?) = Unit

                override fun refresh() = Unit
            }
        val scope = TestScope()
        val auth =
            QuotaAuthService(
                scope = scope,
                credentialStoreFactory = { id, _ ->
                    object : OAuthCredentialStore {
                        override val coordinator = OAuthCredentialCoordinator()

                        override fun load() =
                            if (id == provider.accountId)
                                OAuthCredentials(
                                    "test",
                                    expiresAt = Long.MAX_VALUE,
                                    accountId = "account-123",
                                )
                            else null

                        override fun save(credentials: OAuthCredentials) = error("Unexpected write")

                        override fun clear() = error("Unexpected clear")
                    }
                },
                browserOpener = { error("Unexpected browser login") },
            )
        val usage =
            QuotaUsageService(
                providers = listOf(provider),
                settingsProvider = { null },
                scheduleOnInit = false,
                updatePublisher = {},
            )
        registerService(QuotaAuthService::class.java, auth)
        registerService(QuotaUsageService::class.java, usage)
        try {
            // Only preload credentials. Keep login suspended until the user cancels.
            scope.testScheduler.runCurrent()
            block()
        } finally {
            usage.dispose()
            auth.dispose()
        }
    }
}

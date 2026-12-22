package de.moritzf.quota.idea.settings

import com.intellij.openapi.options.ConfigurationException
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.completion.CompletionFormat
import de.moritzf.quota.idea.ui.onFormEdt
import de.moritzf.quota.idea.ui.writeUiSnapshot
import java.util.concurrent.Executor
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JLabel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CompletionSettingsPanelTest {
    @Test
    fun explicitAccountSelectionOffersItsOnlyModelAndResetsOverrides() = onFormEdt {
        val state = QuotaSettingsState()
        state.accounts =
            listOf("first", "second")
                .map { id ->
                    ProviderAccount(id, QuotaProviderType.OPENAI_COMPATIBLE.id, id).apply {
                        setExtra(
                            ProviderAccount.EXTRA_COMPATIBLE_BASE_URL,
                            "https://$id.invalid/v1",
                        )
                        setExtra(ProviderAccount.EXTRA_COMPATIBLE_MODELS, "qwen2.5-coder")
                    }
                }
                .toMutableList()
        val panel =
            CompletionSettingsPanel(
                { ProxyTestSettings(state, state.accounts.associate { it.id to "draft" }) },
                {},
                TestDialogTask(Executor { it.run() }, { it() }),
            )
        try {
            panel.reset(state.completionProfile)
            panel.refreshAccounts()
            val fields = panel.component.descendants()
            val account =
                fields.filterIsInstance<JComboBox<*>>().single {
                    it.itemCount == 3 && it.getItemAt(1) == "first"
                }
            assertFalse(panel.isModified(state))
            account.selectedItem = "first"
            val first = CompletionProfile(false, "first", "api-first/qwen2.5-coder")
            assertEquals(first, panel.validated())
            val status =
                fields.filterIsInstance<JLabel>().single {
                    it.text.orEmpty().contains("128 output")
                }
            assertTrue(status.text.contains("Qwen Coder"))
            val formats =
                fields.filterIsInstance<JComboBox<*>>().single { it.selectedItem == "AUTO" }
            formats.selectedItem = "CHAT"
            assertTrue(status.text.contains("512 output"))
            account.selectedItem = "second"
            assertEquals(
                first.copy(accountId = "second", modelId = "api-second/qwen2.5-coder"),
                panel.validated(),
            )
            assertFalse(state.completionProfile.enabled)
        } finally {
            panel.dispose()
        }
    }

    @Test
    fun emptyAccountSetupAndBudgetValidationStayInTheDraft() = onFormEdt {
        val state = QuotaSettingsState()
        val panel = CompletionSettingsPanel({ ProxyTestSettings(state) }, {})
        try {
            panel.reset(state.completionProfile)
            panel.refreshAccounts()
            val fields = panel.component.descendants()
            val enable =
                fields.filterIsInstance<JCheckBox>().single {
                    it.text == message("settings.completion.enable")
                }
            val test =
                fields.filterIsInstance<JButton>().single {
                    it.text == message("modelTest.completion.title")
                }
            assertFalse(test.isEnabled)
            assertFalse(enable.isEnabled)
            assertFalse(panel.isModified(state))
            enable.isSelected = true
            assertFailsWith<ConfigurationException> { panel.validated() }
            val saved =
                CompletionProfile(
                    false,
                    "second",
                    "api-second/qwen2.5-coder",
                    CompletionFormat.QWEN,
                )
            panel.reset(saved)
            assertTrue(test.isEnabled)
            assertTrue(enable.isEnabled)
            assertEquals(saved, panel.validated())
            val input =
                fields.filterIsInstance<ProxyNumberField>().single {
                    it.label == message("settings.completion.input")
                }
            assertFalse(input.isVisible)
            input.text = "0"
            assertFalse(test.isEnabled)
            assertFailsWith<ConfigurationException> { panel.validated() }
            assertTrue(input.isVisible)
            assertEquals(CompletionProfile(), state.completionProfile)
            panel.refreshAccounts()
            assertFalse(test.isEnabled)
            panel.reset(state.completionProfile)
            assertFalse(panel.isModified(state))
        } finally {
            panel.dispose()
        }
    }

    @Test
    fun deselectingModelClearsAndDisablesCompletionOptIn() = onFormEdt {
        val state = QuotaSettingsState()
        val account = ProviderAccount("first", QuotaProviderType.OPENAI_COMPATIBLE.id, "Local")
        account.setExtra(ProviderAccount.EXTRA_COMPATIBLE_BASE_URL, "https://local.invalid/v1")
        account.setExtra(ProviderAccount.EXTRA_COMPATIBLE_MODELS, "qwen2.5-coder")
        state.accounts = mutableListOf(account)
        val panel =
            CompletionSettingsPanel(
                { ProxyTestSettings(state, mapOf("first" to "draft")) },
                {},
                TestDialogTask(Executor { it.run() }, { it() }),
            )
        try {
            val saved = CompletionProfile(true, "first", "api-first/qwen2.5-coder")
            panel.reset(saved)
            panel.refreshAccounts()
            val fields = panel.component.descendants()
            val enable =
                fields.filterIsInstance<JCheckBox>().single {
                    it.text == message("settings.completion.enable")
                }
            val models =
                fields.filterIsInstance<JComboBox<*>>().single {
                    it.selectedItem == saved.modelId
                }
            assertTrue(enable.isSelected)
            assertTrue(enable.isEnabled)

            models.selectedItem = ""

            assertFalse(enable.isSelected)
            assertFalse(enable.isEnabled)
            assertEquals(saved.copy(enabled = false, modelId = ""), panel.validated())

            models.selectedItem = saved.modelId
            assertFalse(enable.isSelected)
            assertTrue(enable.isEnabled)
        } finally {
            panel.dispose()
        }
    }

    @Test
    fun narrowTabFitsAndChangingAccountClearsPreviousModelAndSchema() = onFormEdt {
        val state = QuotaSettingsState()
        val account = ProviderAccount("first", QuotaProviderType.OPENAI_COMPATIBLE.id, "Local")
        account.setExtra(ProviderAccount.EXTRA_COMPATIBLE_BASE_URL, "https://local.invalid/v1")
        account.setExtra(ProviderAccount.EXTRA_COMPATIBLE_MODELS, "qwen2.5-coder")
        state.accounts = mutableListOf(account)
        val panel =
            CompletionSettingsPanel(
                { ProxyTestSettings(state, mapOf("first" to "draft")) },
                {},
                TestDialogTask(Executor { it.run() }, { it() }),
            )
        try {
            val saved =
                CompletionProfile(true, "first", "api-first/qwen2.5-coder", CompletionFormat.QWEN)
            panel.reset(saved)
            panel.refreshAccounts()
            assertEquals(saved, panel.validated())
            val models =
                panel.component.descendants().filterIsInstance<JComboBox<*>>().single {
                    it.selectedItem == saved.modelId
                }
            assertTrue(models.isEnabled)
            val tab = verticalScrollPane(panel.component)
            tab.setSize(520, 800)
            layoutHeadless(tab)
            assertFalse(tab.horizontalScrollBar.isVisible)
            tab.writeUiSnapshot("editor-completion")
            val timeout =
                panel.component.descendants().filterIsInstance<ProxyNumberField>().single {
                    it.label == message("settings.completion.timeout")
                }
            timeout.text = "121"
            assertFailsWith<ConfigurationException> { panel.validated() }
            timeout.text = "10"
            layoutHeadless(tab)
            assertFalse(tab.horizontalScrollBar.isVisible)
            tab.writeUiSnapshot("editor-completion-advanced")
            panel.component
                .descendants()
                .filterIsInstance<JComboBox<*>>()
                .single { it.selectedItem == "first" }
                .selectedIndex = 0
            val enable =
                panel.component.descendants().filterIsInstance<JCheckBox>().single {
                    it.text == message("settings.completion.enable")
                }
            assertFalse(enable.isSelected)
            assertFalse(enable.isEnabled)
            assertEquals(CompletionProfile(), panel.validated())
        } finally {
            panel.dispose()
        }
    }
}

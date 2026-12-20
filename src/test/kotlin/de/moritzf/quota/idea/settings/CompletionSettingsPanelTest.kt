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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CompletionSettingsPanelTest {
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
            assertEquals(saved, panel.validated())
            val context =
                fields.filterIsInstance<ProxyNumberField>().single {
                    it.label == message("settings.completion.context")
                }
            context.text = saved.outputTokens.toString()
            assertFailsWith<ConfigurationException> { panel.validated() }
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
            panel.component
                .descendants()
                .filterIsInstance<JComboBox<*>>()
                .single { it.selectedItem == "first" }
                .selectedIndex = 0
            assertFailsWith<ConfigurationException> { panel.validated() }
            val enable =
                panel.component.descendants().filterIsInstance<JCheckBox>().single {
                    it.text == message("settings.completion.enable")
                }
            enable.isSelected = false
            assertEquals(CompletionProfile(), panel.validated())
        } finally {
            panel.dispose()
        }
    }
}

package de.moritzf.quota.idea.settings

import com.intellij.openapi.options.ConfigurationException
import com.intellij.ui.components.JBPasswordField
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.ui.indicator.QuotaIndicatorLocation
import de.moritzf.quota.idea.ui.indicator.QuotaIndicatorSource
import de.moritzf.quota.idea.ui.settings.AccountHeader
import de.moritzf.quota.idea.ui.writeUiSnapshot
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JTabbedPane
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class AccountSettingsUiTest {
    @Test
    fun codexTokenValidationAllowsEditingAndNeverQuotesTheSecret() = SwingUtilities.invokeAndWait {
        val field = JBPasswordField()
        field.text = "   "
        assertEquals(message("settings.codex.token.required"), validateCodexToken(field)?.message)
        for (invalid in listOf("sk-platform-key", "at-", "at-bad token", "at-ü")) {
            field.text = invalid
            val error = assertNotNull(validateCodexToken(field))
            assertSame(field, error.component)
            assertEquals(message("settings.codex.token.invalid"), error.message)
            assertEquals(invalid, String(field.password))
        }
        field.text = "  at-ok  "
        assertNull(validateCodexToken(field))
        assertEquals("  at-ok  ", String(field.password))
    }

    @Test
    fun switchingAccountsKeepsNameAndPopupChangesOnTheEditedDraft() = SwingUtilities.invokeAndWait {
        val state = QuotaSettingsState()
        val first = state.addAccount(QuotaProviderType.OPEN_AI)
        val second = state.addAccount(QuotaProviderType.OPEN_AI)
        val api = state.addAccount(QuotaProviderType.OPENAI_COMPATIBLE)
        val header = AccountHeader({ state.accounts }) {}
        val toggle = header.component.descendants().filterIsInstance<JCheckBox>().single()
        header.bind(first)
        assertTrue(toggle.isSelected)
        toggle.doClick(0)
        header.nameField.text = "Work"
        header.bind(second)
        assertTrue(toggle.isSelected)
        assertTrue(first.hiddenFromPopup)
        assertEquals("Work", first.name)
        header.nameField.text = " work "
        assertNotNull(header.nameField.accessibleContext.accessibleDescription)
        header.component.setSize(360, 185)
        layoutHeadless(header.component)
        header.component.writeUiSnapshot("account-name-error")
        val error =
            header.component.descendants().filterIsInstance<JLabel>().single {
                it.text.orEmpty().contains("Choose a different name")
            }
        assertTrue(error.height > error.getFontMetrics(error.font).height)
        assertTrue(error.y + error.height <= toggle.y)
        header.nameField.text = "Home"
        assertNull(header.nameField.accessibleContext.accessibleDescription)
        header.bind(api)
        assertFalse(toggle.isVisible)
        header.bind(first)
        assertFalse(toggle.isSelected)
        assertEquals("Work", header.nameField.text)
        assertEquals("Home", second.name)
    }

    @Test
    fun hiddenApiConnectionsCanBeRestoredWhenThePopupListsConnections() =
        SwingUtilities.invokeAndWait {
            val state = QuotaSettingsState()
            val api = state.addAccount(QuotaProviderType.OPENAI_COMPATIBLE)
            api.hiddenFromPopup = true
            val header = AccountHeader({ state.accounts }) {}
            val toggle = header.component.descendants().filterIsInstance<JCheckBox>().single()
            header.bind(api)
            assertTrue(toggle.isVisible)
            assertEquals(message("settings.account.showConnection"), toggle.text)
            assertFalse(toggle.isSelected)
            toggle.doClick(0)
            assertFalse(api.hiddenFromPopup)
            val quota = state.addAccount(QuotaProviderType.LITELLM)
            header.bind(quota)
            assertTrue(toggle.isVisible)
            assertEquals(message("settings.account.showInPopup"), toggle.text)
            header.bind(api)
            assertFalse(toggle.isVisible)
        }

    @Test
    fun failedApplyRevealsTheAffectedTab() = SwingUtilities.invokeAndWait {
        val field = JPanel()
        val tabs =
            JTabbedPane().apply {
                addTab("Other", JPanel())
                addTab("Accounts", verticalScrollPane(field))
            }
        assertFailsWith<ConfigurationException> { settingsError("Missing name", field) }
        assertEquals(1, tabs.selectedIndex)
    }

    @Test
    fun switchingLocationRestoresTheBarAndKeepsAnUnavailablePreference() =
        SwingUtilities.invokeAndWait {
            val state = QuotaSettingsState()
            state.addAccount(QuotaProviderType.GITHUB)
            state.setSource(QuotaIndicatorSource.OPEN_AI)
            state.setDisplayMode(QuotaDisplayMode.PERCENTAGE_BAR)
            val indicator = IndicatorSettingsPanel()
            indicator.reset(state)
            indicator.component.setSize(430, 300)
            layoutHeadless(indicator.component)
            indicator.component.writeUiSnapshot("indicator-settings")
            val combos = indicator.component.descendants().filterIsInstance<JComboBox<*>>()
            val location = combos.single { it.selectedItem is QuotaIndicatorLocation }
            val source = combos.single { it.selectedItem is QuotaIndicatorSource }
            assertEquals(QuotaIndicatorSource.OPEN_AI, source.selectedItem)
            assertEquals(
                setOf(
                    QuotaIndicatorSource.LAST_USED,
                    QuotaIndicatorSource.GITHUB,
                    QuotaIndicatorSource.OPEN_AI,
                ),
                (0 until source.itemCount).map(source::getItemAt).toSet(),
            )
            location.selectedItem = QuotaIndicatorLocation.MAIN_TOOLBAR
            val draft = state.state
            indicator.applyTo(draft)
            assertEquals(QuotaDisplayMode.ICON_ONLY, draft.displayMode())
            location.selectedItem = QuotaIndicatorLocation.STATUS_BAR
            assertFalse(indicator.isModified(state))
        }
}

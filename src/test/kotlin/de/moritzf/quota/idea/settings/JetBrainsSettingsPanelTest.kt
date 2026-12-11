package de.moritzf.quota.idea.settings

import javax.swing.SwingUtilities
import kotlin.test.Test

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
}

package de.moritzf.quota.idea.settings

import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.common.QuotaProvider
import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.common.QuotaUsageService
import de.moritzf.quota.idea.ui.onFormEdt
import de.moritzf.quota.idea.ui.writeUiSnapshot
import javax.swing.JTextArea
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QuotaResponsePanelTest {
    @Test
    fun showsErrorsWithTheirBodiesAndKeepsSelectionUntilResponseOrAccountChanges() = onFormEdt {
        val provider = ResponseProvider()
        val usage =
            QuotaUsageService(
                providers = listOf(provider),
                settingsProvider = { null },
                scheduleOnInit = false,
                updatePublisher = {},
            )
        registerService(QuotaUsageService::class.java, usage)
        try {
            val panel = OpenAiSettingsPanel()
            val section = panel.descendants().filterIsInstance<QuotaResponsePanel>().single()
            val viewer = section.descendants().filterIsInstance<JTextArea>().single()
            val copy = section.descendants().filterIsInstance<CopyButton>().single()
            panel.boundAccountId = provider.accountId
            panel.updateResponseArea()
            assertFalse(copy.isEnabled)

            provider.failure = "Gateway unavailable"
            provider.raw = "<html>Proxy diagnostic\nTrace 123</html>"
            panel.updateResponseArea()
            assertTrue(copy.isEnabled)
            assertEquals("Error: Gateway unavailable\n\n${provider.raw}", viewer.text)
            viewer.select(viewer.text.indexOf("Trace"), viewer.text.indexOf("</html>"))
            panel.updateResponseArea()
            assertEquals("Trace 123", viewer.selectedText)

            provider.raw = """{"unknown_pool":{"remaining":27}}"""
            provider.failure = null
            panel.updateResponseArea()
            assertEquals(0, viewer.caretPosition)
            assertNull(viewer.selectedText)
            assertTrue(viewer.text.contains("\"remaining\": 27"))
            panel.boundAccountId = "other"
            assertFalse(copy.isEnabled)
            assertFalse(viewer.text.contains("unknown_pool"))
            panel.updateResponseArea()
            assertEquals(message("settings.response.empty"), viewer.text)
        } finally {
            usage.dispose()
        }
    }

    @Test
    fun distinguishesPreviousDataFromANewFailureAndShowsBothRateLimitBodies() = onFormEdt {
        val provider =
            ResponseProvider().apply {
                raw = """{"quota":25}"""
                failure = "Connection timed out"
                received = false
            }
        val section = QuotaResponsePanel(message("settings.response.title")) {}
        val viewer = section.descendants().filterIsInstance<JTextArea>().single()
        section.showProvider(provider)
        assertTrue(viewer.text.contains(message("settings.quota.response.previous")))
        assertTrue(viewer.text.contains("\"quota\": 25"))
        provider.before = provider.raw
        provider.raw = "Try again in 60 seconds"
        provider.failure = "Rate limited"
        provider.received = true
        section.showProvider(provider)
        assertTrue(viewer.text.contains("Try again in 60 seconds"))
        assertTrue(viewer.text.contains(message("settings.quota.response.beforeRateLimit")))
        assertTrue(viewer.text.contains("\"quota\": 25"))
        section.setSize(420, 230)
        layoutHeadless(section)
        section.writeUiSnapshot("quota-response")
    }

    private class ResponseProvider : QuotaProvider {
        override val type = QuotaProviderType.OPEN_AI
        override val accountId = "work"
        var raw: String? = null
        var failure: String? = null
        var before: String? = null
        var received = true

        override fun getLastRawJson() = raw

        override fun getLastError() = failure

        override fun getRawJsonBeforeRateLimit() = before

        override fun hasResponseForLastRefresh() = received

        override fun refresh() = Unit

        override fun clearData(error: String?) = Unit
    }
}

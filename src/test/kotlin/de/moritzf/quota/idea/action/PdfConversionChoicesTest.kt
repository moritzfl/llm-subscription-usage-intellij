package de.moritzf.quota.idea.action

import com.intellij.ide.passwordSafe.PasswordSafe
import com.intellij.mock.MockApplication
import com.intellij.openapi.util.Disposer
import de.moritzf.quota.azure.AZURE_DOCUMENT_INTELLIGENCE_LAYOUT
import de.moritzf.quota.idea.MemoryPasswordSafe
import de.moritzf.quota.idea.mcp.DocumentToMarkdownProvider
import de.moritzf.quota.idea.mcp.VisionProvider
import de.moritzf.quota.idea.mistral.MistralApiKeyStore
import de.moritzf.quota.idea.mistral.MistralSessionCookieStore
import de.moritzf.quota.idea.settings.ProviderAccount
import de.moritzf.quota.idea.settings.QuotaSettingsState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PdfConversionChoicesTest {
    @Test
    fun documentAndVisionChoicesUseTheConfiguredAccountsEvenWhenTheDefaultHasOnlyAQuotaSession() {
        val disposable = Disposer.newDisposable()
        val app = MockApplication.setUp(disposable)
        val settings = QuotaSettingsState()
        app.registerService(QuotaSettingsState::class.java, settings)
        app.registerService(PasswordSafe::class.java, MemoryPasswordSafe())
        try {
            val type = VisionProvider.MISTRAL.providerType
            fun add(name: String) =
                settings.addAccount(type).apply {
                    id = ProviderAccount.newId()
                    this.name = name
                    setExtra(ProviderAccount.EXTRA_VISION_MODEL, "vision-$name")
                }
            val session = add("Session")
            MistralSessionCookieStore.forAccount(session.id).save("test-session")
            val ocr = add("Work")
            ocr.setExtra(ProviderAccount.EXTRA_VISION_MODEL, "-")
            MistralApiKeyStore.forAccount(ocr.id).save("test-key")
            val both = add("Personal")
            MistralApiKeyStore.forAccount(both.id).save("test-key")
            val visionOnly = add("Photos")
            MistralApiKeyStore.forAccount(visionOnly.id).save("test-key")
            visionOnly.setExtra(ProviderAccount.EXTRA_DOCUMENT_MODEL, "-")
            val documents = PdfDocumentConversion.availableConnections()
            val vision = VisionImageAnalysis.availableConnections()
            assertEquals(listOf(ocr.id, both.id, null), documents.map { it.accountId })
            assertEquals(DocumentToMarkdownProvider.PDFBOX, documents.last().provider)
            assertTrue(documents.first().label.contains("Work"))
            assertEquals(listOf(both.id, visionOnly.id), vision.map { it.accountId })
            assertEquals("Mistral · Personal · vision-Personal", vision.first().label)
            settings.setDefaultAccount(both.id)
            assertEquals(both.id, PdfDocumentConversion.availableConnections().first().accountId)
            both.setExtra(ProviderAccount.EXTRA_VISION_MODEL, "-")
            assertEquals("vision-Personal", vision.first().model)
            assertEquals("Photos", VisionImageAnalysis.availableConnections().single().accountName)
        } finally {
            Disposer.dispose(disposable)
        }
    }

    @Test
    fun azureFigureSupportFollowsTheConversionRouteEvenForCustomDeploymentNames() {
        fun azure(model: String) =
            DocumentConnection(DocumentToMarkdownProvider.AZURE, model = model)
        val native = azure("native:reports")
        assertEquals(FigureExport.NONE, native.figures)
        assertEquals("Azure · reports", native.label)
        assertNotNull(native.warning)
        for (deployment in
            listOf("reports", "cohere:reports", AZURE_DOCUMENT_INTELLIGENCE_LAYOUT)) {
            val ocr = azure(deployment)
            assertEquals(FigureExport.OCR, ocr.figures)
            assertFalse(ocr.label.contains("cohere:"))
        }
    }
}

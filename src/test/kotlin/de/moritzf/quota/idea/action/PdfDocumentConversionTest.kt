package de.moritzf.quota.idea.action

import com.intellij.util.ui.JBUI
import de.moritzf.quota.idea.settings.layoutHeadless
import de.moritzf.quota.idea.ui.onFormEdt
import de.moritzf.quota.idea.ui.writeUiSnapshot
import de.moritzf.quota.shared.DocumentImageExportReport
import de.moritzf.quota.shared.DocumentImageFormat
import de.moritzf.quota.shared.DocumentMarkdownWriteResult
import de.moritzf.quota.shared.DocumentModels
import de.moritzf.quota.shared.JsonSupport
import de.moritzf.quota.shared.document.PdfBoxMarkdown
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PdfDocumentConversionTest {
    @Test
    fun acceptsOnlyTheRequestedMarkdownOutput() {
        val output = Files.createTempFile("pdf-context-action", ".md")
        try {
            Files.writeString(output, "# Document")
            val response =
                JsonSupport.json.encodeToString(DocumentMarkdownWriteResult(output.toString()))
            checkConversionResult(response, output)
            assertEquals("# Document", Files.readString(output))

            val wrongFile =
                JsonSupport.json.encodeToString(
                    DocumentMarkdownWriteResult(output.resolveSibling("elsewhere.md").toString()),
                )
            assertFailsWith<IllegalStateException> { checkConversionResult(wrongFile, output) }
        } finally {
            Files.deleteIfExists(output)
        }
    }

    @Test
    fun providerErrorsCannotLookSuccessfulWhenAnOlderOutputFileExists() {
        val output = Files.createTempFile("pdf-context-action-old", ".md")
        try {
            val failure =
                assertFailsWith<IllegalStateException> {
                    checkConversionResult("""{"error":"OCR unavailable"}""", output)
                }
            assertEquals("OCR unavailable", failure.message)
        } finally {
            Files.deleteIfExists(output)
        }
    }

    @Test
    fun imageFallbackWarningsReachThePdfAction() {
        val output = Files.createTempFile("pdf-context-warning", ".md")
        try {
            val warnings = listOf("Page 3: SVG unavailable; used PNG at 300 DPI.")
            val response =
                JsonSupport.json.encodeToString(
                    DocumentMarkdownWriteResult(output.toString(), warnings = warnings),
                )
            assertEquals(warnings, checkConversionResult(response, output).warnings)
        } finally {
            Files.deleteIfExists(output)
        }
    }

    @Test
    fun imageOutcomesReachTheSummaryWhileStackTracesStayInDetails() {
        val output = Files.createTempFile("pdf-context-report", ".md")
        try {
            val trace = IllegalStateException("Encoder failed").stackTraceToString()
            val report =
                DocumentImageExportReport(
                    DocumentImageFormat.SVG,
                    300,
                    svg = 8,
                    png = 5,
                    provider = 3,
                    failed = 1,
                    reused = 2,
                    diagnostics = listOf(trace),
                )
            val response =
                JsonSupport.json.encodeToString(
                    DocumentMarkdownWriteResult(
                        output.toString(),
                        warnings = listOf("Image fallback used"),
                        imageExport = report,
                    ),
                )
            val result = checkConversionResult(response, output)
            val summary = assertNotNull(documentConversionSummary(result))
            assertTrue(summary.contains("16 of 17 saved; 1 failed"))
            assertTrue(summary.contains("Requested SVG: 8 saved"))
            assertTrue(summary.contains("5 PNG at 300 DPI; 3 provider images"))
            assertTrue(summary.contains("Duplicates: 2 reuse an identical earlier image file."))
            assertTrue(summary.contains("Image fallback used"))
            assertFalse(summary.contains("IllegalStateException"))
            assertTrue(documentConversionDetails(result).contains(trace.trim()))
            assertEquals(report, result.imageExport)
        } finally {
            Files.deleteIfExists(output)
        }
    }

    @Test
    fun routinePdfBoxNoticesNeedNoDialogButScanFailuresExplainWhy() {
        assertNull(documentConversionSummary(DocumentConversionResult()))
        assertNull(
            documentConversionSummary(
                DocumentConversionResult(
                    listOf(DocumentModels.PDFBOX_WARNING, PdfBoxMarkdown.IMAGES_IGNORED),
                ),
            ),
        )
        val failure = IllegalArgumentException(PdfBoxMarkdown.NO_EMBEDDED_TEXT + "\nDebug context")
        val summary = documentFailureSummary(failure)
        assertTrue(summary.contains(PdfBoxMarkdown.NO_EMBEDDED_TEXT))
        assertFalse(summary.contains("Debug context"))
        assertTrue(documentFailureSummary(IllegalStateException()).contains("Details"))
    }

    @Test
    fun warningsShowTheFirstProblemAndTheFinalOutcomeWithoutWideningTheDialog() = onFormEdt {
        val warnings =
            listOf(
                "Page 1: Could not save figure ${"a".repeat(900)}.png",
                "Fallback to PNG failed.",
                "Alt text failed for page 4.",
                "Alt text skipped for 12 more images after repeated failures.",
            )
        val result = DocumentConversionResult(warnings)
        val summary = assertNotNull(documentConversionSummary(result))
        assertTrue(summary.contains("Page 1:"))
        assertTrue(summary.contains("2 more"))
        assertTrue(summary.contains(warnings.last()))
        assertFalse(summary.contains(warnings.first()))
        val details = documentConversionDetails(result)
        warnings.forEach { assertTrue(details.contains(it)) }
        val panel = conversionResultPanel(summary, details)
        panel.size = panel.preferredSize
        layoutHeadless(panel)
        assertTrue(panel.width in JBUI.scale(520)..JBUI.scale(670), panel.size.toString())
        assertTrue(panel.height in JBUI.scale(110)..JBUI.scale(350), panel.size.toString())
        panel.writeUiSnapshot("pdf-warnings")
    }

    @Test
    fun relativeOutputNameResolvesBesideTheSelectedPdf() {
        val source = Path.of("project", "PDFs", "sample-report.pdf").toAbsolutePath()
        assertEquals(
            source.parent.resolve("sample-report.md"),
            resolveMarkdownOutput(source, "sample-report.md"),
        )
    }

    @Test
    fun absoluteOutputPathCanSelectAnotherDirectory() {
        val source = Path.of("project", "PDFs", "sample-report.pdf").toAbsolutePath()
        val chosen = Path.of("converted", "result.md").toAbsolutePath()
        assertEquals(chosen, resolveMarkdownOutput(source, chosen.toString()))
    }

    @Test
    fun relativeSourceAndOutputPathsAreResolvedAndNormalized() {
        val source = Path.of("project", "PDFs", "sample-report.pdf")
        assertEquals(
            Path.of("project", "converted", "result.md").toAbsolutePath(),
            resolveMarkdownOutput(source, "  ../converted/result.md  "),
        )
    }
}

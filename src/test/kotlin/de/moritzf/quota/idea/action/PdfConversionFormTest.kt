package de.moritzf.quota.idea.action

import com.intellij.util.ui.JBUI
import de.moritzf.quota.idea.mcp.DocumentToMarkdownProvider
import de.moritzf.quota.idea.mcp.VisionProvider
import de.moritzf.quota.idea.settings.descendants
import de.moritzf.quota.idea.settings.layoutHeadless
import de.moritzf.quota.idea.ui.onFormEdt
import de.moritzf.quota.idea.ui.writeUiSnapshot
import de.moritzf.quota.shared.DocumentImageFormat
import de.moritzf.quota.shared.DocumentImageOptions
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.JLabel
import javax.swing.JSpinner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class PdfConversionFormTest {
    private val source = Path.of("reports", "Annual report.pdf")
    private val ocr =
        DocumentConnection(DocumentToMarkdownProvider.MISTRAL, "work", "Work", "mistral-ocr-latest")
    private val estimated =
        DocumentConnection(DocumentToMarkdownProvider.OPEN_AI, "home", "Home", "gpt-5.5")
    private val native =
        DocumentConnection(DocumentToMarkdownProvider.AZURE, model = "native:reports")
    private val local = DocumentConnection(DocumentToMarkdownProvider.PDFBOX)
    private val vision =
        VisionConnection(VisionProvider.MISTRAL, "photos", "Photos", "pixtral-large-latest")

    @Test
    fun switchingProvidersKeepsDraftsButSubmitsOnlySupportedOptions() = onFormEdt {
        val form = PdfConversionForm(source, listOf(ocr, estimated, native, local), listOf(vision))
        with(form) {
            assertNull(altTextVision)
            assertFalse(altTextCombo.isVisible)
            altTextCheckBox.doClick(0)
            dpiCombo.selectedItem = 600
            paddingSpinner.value = 6.0
            val crop = DocumentImageOptions(DocumentImageFormat.SVG, 600, 6.0)
            assertEquals(crop, imageOptions())
            render("pdf-ocr")
            val fullHeight = height
            assertTrue(altTextCombo.width >= outputField.width - JBUI.scale(40))
            assertTrue(altTextCombo.y > altTextCheckBox.y + altTextCheckBox.height)
            assertTrue(altTextCombo.y + altTextCombo.height <= height)

            providerCombo.selectedItem = estimated
            assertTrue(includeImages)
            assertSame(vision, altTextVision)
            assertFalse(formatCombo.isVisible)
            assertFalse(paddingSpinner.isVisible)
            assertEquals(DocumentImageOptions(), imageOptions())
            render("pdf-estimated")
            assertTrue(height < fullHeight)

            for (choice in listOf(native, local)) {
                providerCombo.selectedItem = choice
                assertFalse(imagesCheckBox.isVisible)
                assertFalse(altTextCheckBox.isVisible)
                assertFalse(altTextCombo.isVisible)
                assertFalse(includeImages)
                assertNull(altTextVision)
            }
            render("pdf-local")
            assertTrue(
                descendants().filterIsInstance<JLabel>().any {
                    it.isVisible && it.text.orEmpty().contains("embedded text")
                },
            )

            providerCombo.selectedItem = ocr
            assertEquals(crop, imageOptions())
            assertSame(vision, altTextVision)
            imagesCheckBox.doClick(0)
            assertNull(altTextVision)
            assertFalse(altTextCombo.isVisible)
            assertFalse(dpiCombo.isVisible)
            providerCombo.selectedItem = local
            providerCombo.selectedItem = ocr
            assertFalse(includeImages)
            imagesCheckBox.doClick(0)
            assertSame(vision, altTextVision)
        }
    }

    @Test
    fun paddingUsesTheTextStillBeingEditedAndOnlyBlocksLocalCrops() = onFormEdt {
        val form = PdfConversionForm(source, listOf(ocr), emptyList())
        with(form) {
            assertFalse(altTextCheckBox.isEnabled)
            val editor = paddingSpinner.editor as JSpinner.NumberEditor
            for (invalid in listOf("", "73", "-1", "3pt")) {
                editor.textField.text = invalid
                assertSame(editor.textField, validateInput()?.component)
            }
            formatCombo.selectedItem = DocumentImageFormat.PROVIDER
            assertFalse(paddingSpinner.isVisible)
            assertFalse(dpiCombo.isVisible)
            assertNull(validateInput())
            assertEquals(DocumentImageOptions(DocumentImageFormat.PROVIDER), imageOptions())
            render("pdf-provider-images")
            formatCombo.selectedItem = DocumentImageFormat.PNG
            assertSame(editor.textField, validateInput()?.component)
            editor.textField.text = editor.format.format(1.5)
            assertNull(validateInput())
            assertEquals(DocumentImageOptions(DocumentImageFormat.PNG, 300, 1.5), imageOptions())
        }
    }

    @Test
    fun outputValidationAndFolderSelectionKeepTheEditedName(@TempDir folder: Path) = onFormEdt {
        val form = PdfConversionForm(folder.resolve("Report.pdf"), listOf(local), emptyList())
        with(form) {
            for (invalid in listOf(" ", "a\u0000.md", "report.pdf", "/", ".md", "report.md/..")) {
                outputField.text = invalid
                assertSame(outputField.textField, validateInput()?.component, invalid)
            }
            selectFolder(folder)
            assertEquals(folder.resolve("Report.md"), outputFile())
            outputField.text = "My.report.MD"
            assertNull(validateInput())
            val destination = Files.createDirectory(folder.resolve("Notes"))
            selectFolder(destination)
            assertEquals(destination, outputFolder())
            assertEquals(destination.resolve("My.report.MD"), outputFile())
            focusOutput()
            assertEquals("My.report", outputField.textField.selectedText)
            val directory = Files.createDirectory(outputFile())
            assertSame(outputField.textField, validateInput(checkLocation = true)?.component)
            assertEquals(directory, outputFolder())
            selectFolder(directory)
            assertEquals(directory.resolve("Report.md"), outputFile())
            assertNull(validateInput(checkLocation = true))
            val existing = Files.createFile(outputFile())
            assertNull(validateInput(checkLocation = true))
            outputField.text = existing.resolve("impossible.md").toString()
            assertSame(outputField.textField, validateInput(checkLocation = true)?.component)
            outputField.text = "new-folder/Report.md"
            assertNull(validateInput(checkLocation = true))
        }
    }

    @Test
    fun longFileAndModelNamesDoNotForceAnOversizedDialog() = onFormEdt {
        val form =
            PdfConversionForm(
                Path.of("report-".repeat(25) + ".pdf"),
                listOf(native.copy(model = "native:" + "deployment-".repeat(15))),
                emptyList(),
            )
        form.render("pdf-long-names")
        assertEquals(JBUI.scale(640), form.width)
        assertEquals(form.connection.label, form.providerCombo.toolTipText)
        assertTrue(form.providerCombo.x + form.providerCombo.width <= form.width)
    }

    private fun PdfConversionForm.render(name: String) {
        size = preferredSize
        layoutHeadless(this)
        writeUiSnapshot(name)
    }
}

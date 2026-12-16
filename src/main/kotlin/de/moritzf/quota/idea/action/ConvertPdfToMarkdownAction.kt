package de.moritzf.quota.idea.action

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.MessageDialogBuilder
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.common.rethrowIfCancellation
import de.moritzf.quota.shared.DocumentConversionProgress
import de.moritzf.quota.shared.DocumentModels
import de.moritzf.quota.shared.document.PdfBoxMarkdown
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.JComponent

/** Shown for one local PDF in the Project View or an editor's context menu. */
class ConvertPdfToMarkdownAction : AnAction(), DumbAware {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(event: AnActionEvent) {
        event.presentation.isEnabledAndVisible =
            event.project != null && event.selectedPdf() != null
    }

    private fun AnActionEvent.selectedPdf() =
        pdfFromSelection(
            getData(CommonDataKeys.VIRTUAL_FILE_ARRAY)?.toList(),
            getData(CommonDataKeys.VIRTUAL_FILE),
        )

    override fun actionPerformed(event: AnActionEvent) {
        val project = event.project ?: return
        val source = event.selectedPdf()?.let { Path.of(it.path) } ?: return
        val app = ApplicationManager.getApplication()
        app.executeOnPooledThread {
            try {
                val connections = PdfDocumentConversion.availableConnections()
                val vision = VisionImageAnalysis.availableConnections()
                app.invokeLater {
                    if (project.isDisposed) return@invokeLater
                    val form = PdfConversionForm(source, connections, vision)
                    if (ConvertPdfToMarkdownDialog(project, form).showAndGet()) {
                        ProgressManager.getInstance().run(PdfConversionTask(project, source, form))
                    }
                }
            } catch (failure: Exception) {
                failure.rethrowIfCancellation()
                app.invokeLater {
                    if (!project.isDisposed)
                        Messages.showErrorDialog(
                            project,
                            message("pdf.load.failed", failure.message.orEmpty()),
                            message("pdf.title"),
                        )
                }
            }
        }
    }
}

internal fun pdfFromSelection(files: List<VirtualFile>?, single: VirtualFile?): VirtualFile? {
    val file = if (files.isNullOrEmpty()) single else files.singleOrNull()
    return file?.takeIf {
        !it.isDirectory && it.isInLocalFileSystem && it.extension.equals("pdf", ignoreCase = true)
    }
}

private class ConvertPdfToMarkdownDialog(project: Project, private val form: PdfConversionForm) :
    DialogWrapper(project) {
    init {
        title = message("pdf.convert.title")
        setOKButtonText(message("pdf.convert"))
        isResizable = true
        form.outputField.addActionListener {
            val folder =
                FileChooser.chooseFile(
                    FileChooserDescriptorFactory.createSingleFolderDescriptor(),
                    project,
                    LocalFileSystem.getInstance().findFileByNioFile(form.outputFolder()),
                )
            if (folder != null) form.selectFolder(Path.of(folder.path))
        }
        init()
        window.minimumSize = window.preferredSize
        form.onLayoutChange = {
            // Preserve any extra space the user gave the dialog when options appear or disappear.
            val extra = (window.height - window.minimumSize.height).coerceAtLeast(0)
            val preferred = window.preferredSize
            window.minimumSize = preferred
            window.setSize(maxOf(window.width, preferred.width), preferred.height + extra)
        }
    }

    override fun createCenterPanel(): JComponent = form

    override fun getPreferredFocusedComponent(): JComponent = form.providerCombo

    override fun doValidate(): ValidationInfo? = form.validateInput()

    override fun doOKAction() {
        form.validateInput(checkLocation = true)?.let {
            setErrorText(it.message, it.component)
            it.component?.requestFocusInWindow()
            return
        }
        val destination = form.outputFile()
        if (Files.exists(destination)) {
            val overwrite =
                MessageDialogBuilder.yesNo(
                        message("pdf.overwrite.title"),
                        message("pdf.overwrite.confirm", destination),
                    )
                    .yesText(message("pdf.overwrite"))
                    .noText(message("pdf.overwrite.edit"))
                    .ask(window)
            if (!overwrite) {
                form.focusOutput()
                return
            }
        }
        super.doOKAction()
    }
}

/** Capture the completed form on the EDT; background work never reads Swing controls. */
private class PdfConversionTask(
    private val owner: Project,
    private val source: Path,
    form: PdfConversionForm,
) : Task.Backgroundable(owner, message("pdf.converting"), true) {
    private val destination = form.outputFile()
    private val connection = form.connection
    private val includeImages = form.includeImages
    private val imageOptions = form.imageOptions()
    private val altTextVision = form.altTextVision
    private var conversion = DocumentConversionResult()

    override fun run(indicator: ProgressIndicator) {
        indicator.isIndeterminate = true
        val progress = DocumentConversionProgress { completed, total, detail ->
            indicator.checkCanceled()
            indicator.text = source.fileName.toString()
            indicator.text2 = message("pdf.progress", detail)
            indicator.isIndeterminate = total <= 0
            if (total > 0) indicator.fraction = (completed.toDouble() / total).coerceAtMost(0.99)
        }
        conversion =
            PdfDocumentConversion.convert(
                connection.provider,
                source,
                destination,
                includeImages,
                imageOptions,
                model = connection.model,
                accountId = connection.accountId,
                progress = progress,
            )
        if (altTextVision != null) {
            val altText = PdfDocumentConversion.describeImages(destination, altTextVision, progress)
            conversion = conversion.copy(warnings = conversion.warnings + altText.warnings)
        }
        // NIO writes bypass the VFS. Refresh images too, before opening Markdown on the EDT.
        LocalFileSystem.getInstance()
            .refreshAndFindFileByNioFile(destination.toAbsolutePath().parent)
            ?.refresh(false, true)
        indicator.fraction = 1.0
        indicator.text2 = message("pdf.saved")
    }

    override fun onSuccess() {
        if (owner.isDisposed) return
        val result = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(destination)
        if (result == null) {
            Messages.showErrorDialog(owner, message("pdf.notFound"), message("pdf.title"))
            return
        }
        OpenFileDescriptor(owner, result).navigate(true)
        val notable =
            conversion.warnings.filter { warning ->
                warning != DocumentModels.PDFBOX_WARNING && warning != PdfBoxMarkdown.IMAGES_IGNORED
            }
        if (notable.isNotEmpty())
            DocumentConversionResultDialog(
                    owner,
                    documentConversionSummary(conversion),
                    documentConversionDetails(conversion),
                )
                .show()
    }

    override fun onThrowable(error: Throwable) {
        if (!owner.isDisposed)
            DocumentConversionResultDialog(owner, message("pdf.failed"), error.stackTraceToString())
                .show()
    }
}

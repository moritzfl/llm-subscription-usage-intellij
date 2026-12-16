package de.moritzf.quota.idea.action

import com.intellij.CommonBundle
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.dsl.builder.Align
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.shared.DocumentImageFormat
import de.moritzf.quota.shared.DocumentModels
import de.moritzf.quota.shared.document.PdfBoxMarkdown
import java.awt.Dimension
import java.awt.Font
import javax.swing.Action
import javax.swing.JComponent

/** Keep the outcome readable; full per-image logs and stack traces remain selectable in Details. */
internal class DocumentConversionResultDialog(
    project: Project?,
    private val summary: String,
    private val details: String,
) : DialogWrapper(project) {
    init {
        title = message("pdf.title")
        setOKButtonText(CommonBundle.getCloseButtonText())
        init()
    }

    override fun createActions(): Array<Action> = arrayOf(okAction)

    override fun createCenterPanel(): JComponent = conversionResultPanel(summary, details)
}

internal fun conversionResultPanel(summary: String, details: String): JComponent = panel {
    val contentWidth = JBUI.scale(620)
    row {
        cell(
                JBTextArea(summary).apply {
                    isEditable = false
                    isOpaque = false
                    font = UIUtil.getLabelFont()
                    lineWrap = true
                    wrapStyleWord = true
                    caretPosition = 0
                    // Measure wrapped text before the dialog packs, even for long paths.
                    setSize(contentWidth, Short.MAX_VALUE.toInt())
                    preferredSize = Dimension(contentWidth, preferredSize.height)
                    minimumSize = preferredSize
                },
            )
            .align(Align.FILL)
            .resizableColumn()
    }
    if (details.isBlank()) return@panel
    collapsibleGroup(message("pdf.result.details")) {
            row {
                cell(
                        JBScrollPane(
                                JBTextArea(details).apply {
                                    isEditable = false
                                    accessibleContext.accessibleName = message("pdf.result.details")
                                    font =
                                        Font(
                                            Font.MONOSPACED,
                                            Font.PLAIN,
                                            UIUtil.getLabelFont().size,
                                        )
                                    caretPosition = 0
                                },
                            )
                            .apply {
                                preferredSize = Dimension(contentWidth, JBUI.scale(280))
                            },
                    )
                    .align(Align.FILL)
            }
                .resizableRow()
        }
        .apply {
            expanded = false
            packWindowHeight = true
        }
}

/**
 * Successful conversions open the Markdown directly. PDFBox limitations were shown before Convert.
 */
internal fun documentConversionSummary(result: DocumentConversionResult): String? {
    val warnings =
        result.warnings.filter {
            it.isNotBlank() &&
                it != DocumentModels.PDFBOX_WARNING &&
                it != PdfBoxMarkdown.IMAGES_IGNORED
        }
    val images = result.imageExport
    if (warnings.isEmpty() && (images?.failed ?: 0) == 0) return null
    return buildString {
        append(message("pdf.saved"))
        if (images != null && images.total > 0) {
            append('\n')
                .append(message("pdf.result.images", images.succeeded, images.total, images.failed))
            when (images.requestedFormat) {
                DocumentImageFormat.SVG -> {
                    append('\n').append(message("pdf.result.svg", images.svg))
                    if (images.png + images.provider > 0)
                        append('\n')
                            .append(
                                message(
                                    "pdf.result.svg.fallback",
                                    images.png,
                                    images.dpi,
                                    images.provider,
                                ),
                            )
                }
                DocumentImageFormat.PNG -> {
                    append('\n').append(message("pdf.result.png", images.dpi, images.png))
                    if (images.provider > 0)
                        append('\n').append(message("pdf.result.png.fallback", images.provider))
                }
                DocumentImageFormat.PROVIDER -> Unit
            }
            if (images.reused > 0)
                append('\n').append(message("pdf.result.duplicates", images.reused))
            if (images.failed > 0) append('\n').append(message("pdf.result.omitted"))
        }
        if (warnings.isNotEmpty()) {
            append("\n\n").append(message("pdf.result.warnings")).append('\n')
            append(warnings.first().preview())
            // Alt text runs after export. Its failures must not disappear behind per-image
            // warnings.
            if (warnings.size > 2)
                append('\n').append(message("pdf.result.more", warnings.size - 2))
            if (warnings.size > 1) append('\n').append(warnings.last().preview())
        }
    }
}

internal fun documentFailureSummary(error: Throwable): String {
    val reason = error.message?.takeIf { it.isNotBlank() } ?: error.cause?.message
    return message("pdf.failed") +
        "\n" +
        (reason?.takeIf { it.isNotBlank() }?.preview() ?: message("pdf.failed.details"))
}

private fun String.preview(): String {
    val text = trim()
    val line = text.lineSequence().first().take(180)
    return if (line.length < text.length) "$line…" else line
}

internal fun documentConversionDetails(result: DocumentConversionResult): String = buildString {
    if (result.warnings.isNotEmpty()) {
        appendLine(message("pdf.result.warnings"))
        appendLine(result.warnings.joinToString("\n"))
    }
    result.imageExport
        ?.takeIf { it.diagnostics.isNotEmpty() }
        ?.let { images ->
            appendLine()
            appendLine(message("pdf.result.log", images.requestedFormat, images.dpi))
            append(images.diagnostics.joinToString("\n\n"))
        }
}
    .trim()

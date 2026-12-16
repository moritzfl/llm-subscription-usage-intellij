package de.moritzf.quota.idea.action

import com.intellij.icons.AllIcons
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.SimpleListCellRenderer
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.AlignY
import com.intellij.ui.dsl.builder.MAX_LINE_LENGTH_WORD_WRAP
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import com.intellij.util.ui.components.BorderLayoutPanel
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.mcp.DocumentToMarkdownProvider
import de.moritzf.quota.idea.settings.ExplainerWarningIcon
import de.moritzf.quota.idea.settings.shrinkable
import de.moritzf.quota.idea.settings.statusCell
import de.moritzf.quota.idea.settings.wrappingHtml
import de.moritzf.quota.shared.DocumentImageFormat
import de.moritzf.quota.shared.DocumentImageOptions
import de.moritzf.quota.shared.DocumentMarkdown
import java.awt.Dimension
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.text.ParsePosition
import javax.swing.JFormattedTextField
import javax.swing.JList
import javax.swing.JSpinner
import javax.swing.SpinnerNumberModel

/** Hidden controls retain their drafts, but only applicable options affect conversion. */
internal class PdfConversionForm(
    private val source: Path,
    connections: List<DocumentConnection>,
    visionConnections: List<VisionConnection>,
) : BorderLayoutPanel() {
    var onLayoutChange: () -> Unit = {}
    private val defaultFileName = checkNotNull(DocumentMarkdown.defaultOutput(source)).fileName
    val outputField =
        TextFieldWithBrowseButton().apply {
            textField.columns = 32
            text = defaultFileName.toString()
        }
    val providerCombo =
        ComboBox(connections.toTypedArray()).shrinkable().apply {
            renderer =
                object : SimpleListCellRenderer<DocumentConnection>() {
                    override fun customize(
                        list: JList<out DocumentConnection>,
                        value: DocumentConnection?,
                        index: Int,
                        selected: Boolean,
                        hasFocus: Boolean,
                    ) {
                        text = value?.label.orEmpty()
                        // Popup rows only. The closed field keeps the separate explainer icon.
                        icon =
                            if (index >= 0 && value?.warning != null) AllIcons.General.Warning
                            else null
                    }
                }
        }
    private val warningIcon = ExplainerWarningIcon()
    val imagesCheckBox = JBCheckBox(message("pdf.figures.save"), true)
    private val figureHint = JBLabel().apply { foreground = UIUtil.getContextHelpForeground() }
    val formatCombo =
        ComboBox(DocumentImageFormat.entries.toTypedArray()).apply {
            renderer =
                SimpleListCellRenderer.create<DocumentImageFormat>("") { format ->
                    when (format) {
                        DocumentImageFormat.SVG -> message("pdf.format.svg")
                        DocumentImageFormat.PNG -> message("pdf.format.png")
                        DocumentImageFormat.PROVIDER -> message("pdf.format.provider")
                        null -> ""
                    }
                }
        }
    val dpiCombo = ComboBox(arrayOf(150, 300, 600)).apply { selectedItem = 300 }
    val paddingSpinner = JSpinner(SpinnerNumberModel(2.0, 0.0, 72.0, 1.0))
    private val paddingEditor =
        (paddingSpinner.editor as JSpinner.NumberEditor).apply {
            format.isGroupingUsed = false
            textField.columns = 5
            textField.focusLostBehavior = JFormattedTextField.PERSIST
        }
    val altTextCheckBox =
        JBCheckBox(message("pdf.alt.generate")).apply {
            isEnabled = visionConnections.isNotEmpty()
        }
    val altTextCombo =
        ComboBox(visionConnections.toTypedArray()).shrinkable().apply {
            renderer = SimpleListCellRenderer.create<VisionConnection>("") { it.label }
            addActionListener { toolTipText = (selectedItem as? VisionConnection)?.label }
            toolTipText = (selectedItem as? VisionConnection)?.label
        }

    val connection: DocumentConnection
        get() = providerCombo.selectedItem as DocumentConnection

    val includeImages: Boolean
        get() = connection.figures != FigureExport.NONE && imagesCheckBox.isSelected

    private val usesFormat: Boolean
        get() = includeImages && connection.figures == FigureExport.OCR

    private val usesPdfCrop: Boolean
        get() = usesFormat && formatCombo.selectedItem != DocumentImageFormat.PROVIDER

    val altTextVision: VisionConnection?
        get() =
            (altTextCombo.selectedItem as? VisionConnection)?.takeIf {
                includeImages && altTextCheckBox.isSelected
            }

    init {
        addToCenter(buildForm())
    }

    // Keep the width stable even for long file names, account names and model IDs.
    override fun getPreferredSize(): Dimension =
        Dimension(maxOf(JBUI.scale(640), minimumSize.width), super.getPreferredSize().height)

    private fun buildForm() = panel {
        row(message("pdf.source")) {
            cell(
                    JBLabel(source.fileName.toString()).apply {
                        toolTipText = source.toString()
                        minimumSize = Dimension(0, minimumSize.height)
                    },
                )
                .align(AlignX.FILL)
                .resizableColumn()
        }
        row(message("pdf.output")) {
            cell(outputField)
                .align(AlignX.FILL)
                .resizableColumn()
                .comment(message("pdf.output.help"), MAX_LINE_LENGTH_WORD_WRAP)
        }
        row(message("pdf.provider")) {
            cell(providerCombo).align(AlignX.FILL).resizableColumn()
            cell(warningIcon).align(AlignY.CENTER)
        }
        val figures = row(message("pdf.figures")) { cell(imagesCheckBox) }
        val hint = row { statusCell(figureHint) }
        val format =
            row(message("pdf.format")) {
                cell(formatCombo).align(AlignX.FILL).resizableColumn()
            }
        val resolution =
            row(message("pdf.dpi")) {
                cell(dpiCombo)
                label(message("pdf.dpi.help"))
            }
        val padding =
            row(message("pdf.padding")) {
                cell(paddingSpinner)
                label(message("pdf.padding.help"))
            }
        val altText =
            row(message("pdf.alt")) {
                cell(altTextCheckBox)
                    .comment(
                        if (altTextCombo.itemCount == 0) message("pdf.alt.setup")
                        else message("pdf.alt.help"),
                        MAX_LINE_LENGTH_WORD_WRAP,
                    )
            }
        val vision =
            row(message("settings.model.vision.label")) {
                cell(altTextCombo).align(AlignX.FILL).resizableColumn()
            }
        fun update() {
            val selected = connection
            providerCombo.toolTipText = selected.label
            val local = selected.provider == DocumentToMarkdownProvider.PDFBOX
            val title =
                when {
                    local -> message("pdf.warning.local")
                    selected.figures == FigureExport.NONE -> message("pdf.warning.native")
                    else -> message("settings.model.document.warning.title")
                }
            warningIcon.setExplainer(title, selected.warning)
            val explanation =
                when {
                    local -> message("pdf.figures.local")
                    selected.figures == FigureExport.NONE -> message("pdf.figures.native")
                    !includeImages -> null
                    selected.figures == FigureExport.ESTIMATED -> message("pdf.figures.estimated")
                    else -> null
                }
            figures.visible(selected.figures != FigureExport.NONE)
            figureHint.text = explanation?.let(::wrappingHtml)
            hint.visible(explanation != null)
            format.visible(usesFormat)
            resolution.visible(usesPdfCrop)
            padding.visible(usesPdfCrop)
            altText.visible(includeImages)
            vision.visible(altTextVision != null)
            onLayoutChange()
        }
        providerCombo.addActionListener { update() }
        imagesCheckBox.addItemListener { update() }
        formatCombo.addActionListener { update() }
        altTextCheckBox.addItemListener { update() }
        update()
    }

    /** DialogWrapper polls validation while editing. Check the filesystem only on Convert. */
    fun validateInput(checkLocation: Boolean = false): ValidationInfo? {
        val field = outputField.textField
        if (field.text.isBlank()) return ValidationInfo(message("pdf.output.required"), field)
        val path =
            try {
                outputFile()
            } catch (_: InvalidPathException) {
                return ValidationInfo(message("pdf.output.invalid"), field)
            }
        if (!path.hasMarkdownName()) return ValidationInfo(message("pdf.output.extension"), field)
        if (checkLocation) {
            if (Files.isDirectory(path))
                return ValidationInfo(message("pdf.output.directory"), field)
            if (Files.exists(path.parent) && !Files.isDirectory(path.parent))
                return ValidationInfo(message("pdf.output.parent", path.parent), field)
        }
        if (usesPdfCrop && paddingPoints() == null)
            return ValidationInfo(message("pdf.padding.invalid"), paddingEditor.textField)
        return null
    }

    private fun paddingPoints(): Double? {
        val text = paddingEditor.textField.text.trim()
        val position = ParsePosition(0)
        val points = paddingEditor.format.parse(text, position)?.toDouble()
        return points?.takeIf { position.index == text.length && it in 0.0..72.0 }
    }

    fun imageOptions(): DocumentImageOptions =
        when {
            !usesFormat -> DocumentImageOptions()
            !usesPdfCrop -> DocumentImageOptions(DocumentImageFormat.PROVIDER)
            else ->
                DocumentImageOptions(
                    formatCombo.selectedItem as DocumentImageFormat,
                    dpiCombo.selectedItem as Int,
                    checkNotNull(paddingPoints()),
                )
        }

    fun outputFile(): Path = resolveMarkdownOutput(source, outputField.text)

    private fun Path.hasMarkdownName(): Boolean {
        val name = fileName?.toString() ?: return false
        return name.length > 3 && name.endsWith(".md", ignoreCase = true)
    }

    fun outputFolder(): Path {
        val path = runCatching { outputFile() }.getOrNull()
        return path?.takeIf { Files.isDirectory(it) }
            ?: path?.parent?.takeIf { Files.isDirectory(it) }
            ?: source.toAbsolutePath().parent
    }

    fun selectFolder(folder: Path) {
        val name =
            runCatching { outputFile() }
                .getOrNull()
                ?.takeIf { it.hasMarkdownName() && !Files.isDirectory(it) }
                ?.fileName ?: defaultFileName
        outputField.text = folder.resolve(name).toString()
    }

    fun focusOutput() {
        outputField.textField.apply {
            requestFocusInWindow()
            val start = maxOf(text.lastIndexOf('/'), text.lastIndexOf('\\')) + 1
            select(start, text.lastIndexOf('.').coerceAtLeast(start))
        }
    }
}

internal fun resolveMarkdownOutput(source: Path, value: String): Path {
    val selected = Path.of(value.trim())
    return (if (selected.isAbsolute) selected else source.toAbsolutePath().parent.resolve(selected))
        .normalize()
}

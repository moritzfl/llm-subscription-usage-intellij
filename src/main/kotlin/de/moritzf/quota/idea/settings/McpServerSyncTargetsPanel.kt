package de.moritzf.quota.idea.settings

import com.intellij.openapi.actionSystem.ActionToolbarPosition
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.JBColor
import com.intellij.ui.ToolbarDecorator
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.table.JBTable
import com.intellij.ui.treeStructure.Tree
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import com.intellij.util.ui.components.BorderLayoutPanel
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.mcp.McpConfigFile
import de.moritzf.quota.idea.mcp.McpJsonTargetUpdater
import de.moritzf.quota.idea.mcp.McpJsonTargetValidationError
import de.moritzf.quota.idea.mcp.McpJsonTargetValidationProblem
import de.moritzf.quota.idea.mcp.McpServerSyncFormat
import de.moritzf.quota.idea.mcp.McpServerSyncTarget
import de.moritzf.quota.idea.mcp.McpTomlTargetUpdater
import de.moritzf.quota.idea.mcp.McpYamlTargetUpdater
import java.awt.Component
import java.awt.Dimension
import java.nio.file.Files
import javax.swing.AbstractCellEditor
import javax.swing.DefaultCellEditor
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JTable
import javax.swing.SwingUtilities
import javax.swing.table.DefaultTableCellRenderer
import javax.swing.table.DefaultTableModel
import javax.swing.table.TableCellEditor
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.TreePath
import javax.swing.tree.TreeSelectionModel
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal class McpServerSyncTargetsPanel(initialTargets: List<McpServerSyncTarget>) :
    BorderLayoutPanel() {
    private val model =
        object : DefaultTableModel(COLUMNS, 0) {
            override fun isCellEditable(row: Int, column: Int): Boolean {
                if (column == PROPERTY_COLUMN) {
                    val filePath = (getValueAt(row, FILE_COLUMN) as? String).orEmpty()
                    return McpServerSyncFormat.resolve(filePath, formatAt(row)) !=
                        McpServerSyncFormat.TEXT
                }
                return true
            }

            override fun getColumnClass(columnIndex: Int): Class<*> {
                return when (columnIndex) {
                    FORMAT_COLUMN -> McpServerSyncFormat::class.java
                    else -> String::class.java
                }
            }

            private fun formatAt(row: Int): McpServerSyncFormat {
                return when (val value = getValueAt(row, FORMAT_COLUMN)) {
                    is McpServerSyncFormat -> value
                    is String -> McpServerSyncFormat.fromStorageValue(value)
                    else -> McpServerSyncFormat.AUTO
                }
            }
        }

    private val table =
        JBTable(model).apply {
            accessibleContext.accessibleName = message("settings.mcp.targets")
            emptyText.text = message("settings.mcp.targets.empty")
            tableHeader.reorderingAllowed = false
            preferredScrollableViewportSize = Dimension(JBUI.scale(760), JBUI.scale(180))
            rowHeight = maxOf(rowHeight, JBUI.scale(28))
            fillsViewportHeight = true
            columnModel.getColumn(FILE_COLUMN).preferredWidth = JBUI.scale(360)
            columnModel.getColumn(FILE_COLUMN).cellEditor = JsonFileCellEditor()
            columnModel.getColumn(FILE_COLUMN).cellRenderer = ValidationCellRenderer(FILE_COLUMN)
            columnModel.getColumn(FORMAT_COLUMN).preferredWidth = JBUI.scale(160)
            columnModel.getColumn(FORMAT_COLUMN).cellEditor =
                DefaultCellEditor(JComboBox(McpServerSyncFormat.entries.toTypedArray()))
            columnModel.getColumn(PROPERTY_COLUMN).preferredWidth = JBUI.scale(240)
            columnModel.getColumn(PROPERTY_COLUMN).cellEditor =
                PropertyPathCellEditor(::choosePropertyPath)
            columnModel.getColumn(PROPERTY_COLUMN).cellRenderer =
                ValidationCellRenderer(PROPERTY_COLUMN)
        }
    private var rowErrors = emptyMap<Int, McpJsonTargetValidationError>()
    private val feedback =
        JBLabel().apply {
            foreground = UIUtil.getErrorForeground()
            border = JBUI.Borders.emptyTop(4)
            isVisible = false
        }

    init {
        isOpaque = false
        setTargets(initialTargets)
        model.addTableModelListener { refreshValidationState() }
        addToCenter(targetsTablePanel())
        addToBottom(feedback)
    }

    fun currentTargets(): List<McpServerSyncTarget> =
        (0 until model.rowCount).map(::readTargetAt).filterNot { it.isEmptyRow() }

    fun setTargets(targets: List<McpServerSyncTarget>) {
        table.cellEditor?.cancelCellEditing()
        model.rowCount = 0
        targets.forEach(::addTarget)
        refreshValidationState()
    }

    fun validateForApply(enabled: Boolean) {
        table.cellEditor?.stopCellEditing()
        refreshValidationState(checkFiles = enabled)
        val (row, error) = rowErrors.entries.firstOrNull() ?: return
        val target = editCell(row, error.column)
        settingsError(message("settings.mcp.row.error", row + 1, error.message), target)
    }

    private fun targetsTablePanel(): JComponent {
        return ToolbarDecorator.createDecorator(table)
            .setAddAction {
                table.cellEditor?.stopCellEditing()
                addTarget(McpServerSyncTarget())
                editCell(model.rowCount - 1, FILE_COLUMN)
            }
            .setRemoveAction { removeSelectedTargets() }
            .disableUpDownActions()
            .setToolbarPosition(ActionToolbarPosition.TOP)
            .createPanel()
    }

    private fun editCell(modelRow: Int, column: Int): JComponent {
        val row = table.convertRowIndexToView(modelRow)
        table.changeSelection(row, column, false, false)
        table.scrollRectToVisible(table.getCellRect(row, column, true))
        table.editCellAt(row, column)
        val field = (table.editorComponent as? TextFieldWithBrowseButton)?.textField ?: table
        SwingUtilities.invokeLater { if (field.isShowing) field.requestFocusInWindow() }
        return field
    }

    private fun addTarget(target: McpServerSyncTarget) {
        model.addRow(
            arrayOf<Any>(
                target.jsonFilePath,
                target.format(),
                target.jsonPropertyPath,
            ),
        )
    }

    private fun removeSelectedTargets() {
        val selectedRows = table.selectedRows
        if (selectedRows.isEmpty()) {
            return
        }

        table.cellEditor?.cancelCellEditing()
        table.clearSelection()
        selectedRows.map(table::convertRowIndexToModel).sortedDescending().forEach(model::removeRow)
        table.requestFocusInWindow()
    }

    private fun readTargetAt(row: Int): McpServerSyncTarget {
        val jsonFilePath = (valueAt(row, FILE_COLUMN) as? String).orEmpty().trim()
        val format =
            when (val value = valueAt(row, FORMAT_COLUMN)) {
                is McpServerSyncFormat -> value
                is String -> McpServerSyncFormat.fromStorageValue(value)
                else -> McpServerSyncFormat.AUTO
            }
        val jsonPropertyPath = (valueAt(row, PROPERTY_COLUMN) as? String).orEmpty().trim()
        return McpServerSyncTarget(
            jsonFilePath = jsonFilePath,
            jsonPropertyPath = jsonPropertyPath,
            formatType = format.name,
        )
    }

    private fun valueAt(modelRow: Int, modelColumn: Int): Any? {
        val editingRow = table.editingRow
        val editingColumn = table.editingColumn
        if (
            editingRow >= 0 &&
                editingColumn >= 0 &&
                table.convertRowIndexToModel(editingRow) == modelRow &&
                table.convertColumnIndexToModel(editingColumn) == modelColumn
        ) {
            return table.cellEditor?.cellEditorValue
        }
        return model.getValueAt(modelRow, modelColumn)
    }

    private fun refreshValidationState(checkFiles: Boolean = false) {
        // Avoid reopening every target on the EDT whenever a cell changes or settings reset.
        rowErrors = buildMap {
            for (row in 0 until model.rowCount) {
                readTargetAt(row).validationError(checkFiles)?.let { put(row, it) }
            }
        }
        val first = rowErrors.entries.firstOrNull()
        feedback.text = first?.let {
            wrappingHtml(message("settings.mcp.row.error", it.key + 1, it.value.message))
        }
        feedback.isVisible = first != null
        table.repaint()
    }

    private val McpJsonTargetValidationError.column: Int
        get() = if (problem == McpJsonTargetValidationProblem.FILE) FILE_COLUMN else PROPERTY_COLUMN

    private inner class ValidationCellRenderer(private val modelColumn: Int) :
        DefaultTableCellRenderer() {
        override fun getTableCellRendererComponent(
            table: JTable,
            value: Any?,
            isSelected: Boolean,
            hasFocus: Boolean,
            row: Int,
            column: Int,
        ): Component {
            super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column)
            val error =
                rowErrors[table.convertRowIndexToModel(row)]?.takeIf { it.column == modelColumn }
            val wholeFile = modelColumn == PROPERTY_COLUMN && !table.isCellEditable(row, column)
            toolTipText =
                when {
                    wholeFile -> message("settings.mcp.wholeFile.help")
                    error != null -> error.message
                    else -> text
                }
            if (wholeFile) text = message("settings.mcp.wholeFile")
            foreground =
                when {
                    isSelected -> table.selectionForeground
                    error != null -> UIUtil.getErrorForeground()
                    wholeFile -> UIUtil.getContextHelpForeground()
                    else -> table.foreground
                }
            return this
        }
    }

    private fun choosePropertyPath(modelRow: Int, currentPath: String): String? {
        val format = readTargetAt(modelRow).effectiveFormat()
        if (format == McpServerSyncFormat.TEXT) {
            return null
        }
        val jsonFilePath = (model.getValueAt(modelRow, FILE_COLUMN) as? String).orEmpty().trim()
        if (jsonFilePath.isBlank()) {
            Messages.showErrorDialog(
                table,
                message("settings.mcp.property.chooseFile"),
                message("settings.mcp.property"),
            )
            return null
        }

        val rootNode = runCatching {
            PropertyPathChooserDialog.loadRoot(jsonFilePath, format)
        }
            .getOrElse { error ->
                Messages.showErrorDialog(
                    table,
                    error.message ?: message("settings.mcp.file.readError"),
                    message("settings.mcp.property"),
                )
                return null
            }

        val dialog = PropertyPathChooserDialog(table, rootNode, currentPath)
        return if (dialog.showAndGet()) dialog.selectedPath() else null
    }

    private class JsonFileCellEditor : AbstractCellEditor(), TableCellEditor {
        private val textFieldWithBrowseButton = TextFieldWithBrowseButton()

        init {
            val descriptor =
                FileChooserDescriptorFactory.singleFile()
                    .withTitle(message("settings.mcp.file.choose"))
                    .withDescription(message("settings.mcp.file.help"))
                    .withShowHiddenFiles(true)
                    .apply { setForcedToUseIdeaFileChooser(true) }
            textFieldWithBrowseButton.addBrowseFolderListener(null, descriptor)
            textFieldWithBrowseButton.textField.accessibleContext.accessibleName =
                message("settings.mcp.file")
            textFieldWithBrowseButton.textField.addActionListener { stopCellEditing() }
        }

        override fun getTableCellEditorComponent(
            table: JTable,
            value: Any?,
            isSelected: Boolean,
            row: Int,
            column: Int,
        ): Component {
            textFieldWithBrowseButton.text = value as? String ?: ""
            return textFieldWithBrowseButton
        }

        override fun getCellEditorValue(): Any = textFieldWithBrowseButton.text
    }

    private class PropertyPathCellEditor(
        private val choosePath: (modelRow: Int, currentPath: String) -> String?,
    ) : AbstractCellEditor(), TableCellEditor {
        private val textFieldWithBrowseButton = TextFieldWithBrowseButton()
        private var currentModelRow: Int = -1

        init {
            textFieldWithBrowseButton.textField.accessibleContext.accessibleName =
                message("settings.mcp.property")
            textFieldWithBrowseButton.textField.addActionListener { stopCellEditing() }
            textFieldWithBrowseButton.addActionListener {
                if (currentModelRow < 0) {
                    return@addActionListener
                }
                choosePath(currentModelRow, textFieldWithBrowseButton.text)?.let { selectedPath ->
                    textFieldWithBrowseButton.text = selectedPath
                }
            }
        }

        override fun getTableCellEditorComponent(
            table: JTable,
            value: Any?,
            isSelected: Boolean,
            row: Int,
            column: Int,
        ): Component {
            currentModelRow = table.convertRowIndexToModel(row)
            textFieldWithBrowseButton.text = value as? String ?: ""
            return textFieldWithBrowseButton
        }

        override fun getCellEditorValue(): Any = textFieldWithBrowseButton.text
    }

    private class PropertyPathChooserDialog(
        parent: Component,
        private val rootNode: DefaultMutableTreeNode,
        initialPath: String,
    ) : DialogWrapper(parent, true) {
        private val tree =
            Tree(rootNode).apply {
                isRootVisible = true
                selectionModel.selectionMode = TreeSelectionModel.SINGLE_TREE_SELECTION
            }

        init {
            title = message("settings.mcp.property.choose")
            init()
            expandAllRows()
            selectInitialPath(initialPath)
        }

        override fun createCenterPanel(): JComponent {
            val help =
                JBLabel(wrappingHtml(message("settings.mcp.property.help"))).apply {
                    foreground = JBColor.GRAY
                    border = JBUI.Borders.emptyBottom(8)
                }
            return BorderLayoutPanel().apply {
                border = JBUI.Borders.empty(8)
                preferredSize = Dimension(JBUI.scale(520), JBUI.scale(360))
                addToTop(help)
                addToCenter(JBScrollPane(tree))
            }
        }

        override fun doValidate(): ValidationInfo? {
            return if (selectedPath() != null) null
            else ValidationInfo(message("settings.mcp.property.help"), tree)
        }

        fun selectedPath(): String? {
            return selectedNode()?.takeIf { it.canUpdate }?.path
        }

        private fun selectedNode(): PropertyPathNode? {
            val node = tree.lastSelectedPathComponent as? DefaultMutableTreeNode ?: return null
            return node.userObject as? PropertyPathNode
        }

        private fun expandAllRows() {
            var row = 0
            while (row < tree.rowCount) {
                tree.expandRow(row)
                row++
            }
        }

        private fun selectInitialPath(initialPath: String) {
            val normalized = initialPath.trim().takeIf { it.isNotBlank() }
            if (normalized != null) {
                if (selectPath(normalized)) {
                    return
                }
                val normalizedSegments = runCatching {
                    McpJsonTargetUpdater.parsePropertyPath(normalized)
                }
                    .getOrNull()
                if (normalizedSegments != null && selectPathBySegments(normalizedSegments)) {
                    return
                }
            }
            val likelyPath =
                McpJsonTargetUpdater.findLikelyMcpServerPath(availablePaths()) ?: return
            selectPath(likelyPath)
        }

        private fun selectPath(pathToSelect: String): Boolean {
            val enumeration = rootNode.depthFirstEnumeration()
            while (enumeration.hasMoreElements()) {
                val node = enumeration.nextElement() as? DefaultMutableTreeNode ?: continue
                val path =
                    (node.userObject as? PropertyPathNode)?.takeIf { it.canUpdate }?.path
                        ?: continue
                if (path == pathToSelect) {
                    tree.selectionPath = TreePath(node.path)
                    tree.scrollPathToVisible(tree.selectionPath)
                    return true
                }
            }
            return false
        }

        private fun selectPathBySegments(pathSegments: List<String>): Boolean {
            val enumeration = rootNode.depthFirstEnumeration()
            while (enumeration.hasMoreElements()) {
                val node = enumeration.nextElement() as? DefaultMutableTreeNode ?: continue
                val path =
                    (node.userObject as? PropertyPathNode)?.takeIf { it.canUpdate }?.path
                        ?: continue
                val segments =
                    runCatching { McpJsonTargetUpdater.parsePropertyPath(path) }.getOrNull()
                        ?: continue
                if (segments == pathSegments) {
                    tree.selectionPath = TreePath(node.path)
                    tree.scrollPathToVisible(tree.selectionPath)
                    return true
                }
            }
            return false
        }

        private fun availablePaths(): List<String> {
            val paths = mutableListOf<String>()
            val enumeration = rootNode.depthFirstEnumeration()
            while (enumeration.hasMoreElements()) {
                val node = enumeration.nextElement() as? DefaultMutableTreeNode ?: continue
                val path =
                    (node.userObject as? PropertyPathNode)?.takeIf { it.canUpdate }?.path
                        ?: continue
                paths += path
            }
            return paths
        }

        companion object {
            fun loadRoot(
                jsonFilePath: String,
                format: McpServerSyncFormat,
            ): DefaultMutableTreeNode {
                val file = McpJsonTargetUpdater.resolveJsonFilePath(jsonFilePath)
                require(Files.exists(file)) { "Target file does not exist: $file" }

                val content = McpConfigFile.read(file).content
                if (format == McpServerSyncFormat.TOML) {
                    return loadSimplePathsRoot(
                        file.fileName?.toString() ?: file.toString(),
                        McpTomlTargetUpdater.collectStringPropertyPaths(content),
                    )
                }
                if (format == McpServerSyncFormat.YAML) {
                    return loadSimplePathsRoot(
                        file.fileName?.toString() ?: file.toString(),
                        McpYamlTargetUpdater.collectStringPropertyPaths(content),
                    )
                }

                val rootObject = McpJsonTargetUpdater.parseRootObject(content)
                val rootLabel = file.fileName?.toString() ?: file.toString()
                return DefaultMutableTreeNode(PropertyPathNode(rootLabel, null, canUpdate = false))
                    .apply {
                        rootObject.forEach { (key, value) ->
                            add(createNode(key, listOf(key), value))
                        }
                    }
            }

            private fun loadSimplePathsRoot(
                rootLabel: String,
                paths: List<String>,
            ): DefaultMutableTreeNode {
                return DefaultMutableTreeNode(PropertyPathNode(rootLabel, null, canUpdate = false))
                    .apply {
                        paths.sorted().forEach { path ->
                            addPathNode(this, McpJsonTargetUpdater.parsePropertyPath(path))
                        }
                    }
            }

            private fun addPathNode(root: DefaultMutableTreeNode, pathSegments: List<String>) {
                var current = root
                pathSegments.forEachIndexed { index, segment ->
                    val path = McpJsonTargetUpdater.formatDotPath(pathSegments.take(index + 1))
                    val canUpdate = index == pathSegments.lastIndex
                    val existing = findChild(current, path)
                    if (existing != null) {
                        current = existing
                    } else {
                        val node =
                            DefaultMutableTreeNode(
                                PropertyPathNode(
                                    if (canUpdate) "$segment (string)" else "$segment (object)",
                                    path,
                                    canUpdate,
                                ),
                            )
                        current.add(node)
                        current = node
                    }
                }
            }

            private fun findChild(
                parent: DefaultMutableTreeNode,
                path: String,
            ): DefaultMutableTreeNode? {
                for (index in 0 until parent.childCount) {
                    val child = parent.getChildAt(index) as? DefaultMutableTreeNode ?: continue
                    if ((child.userObject as? PropertyPathNode)?.path == path) {
                        return child
                    }
                }
                return null
            }

            private fun createNode(
                key: String,
                pathSegments: List<String>,
                value: JsonElement,
            ): DefaultMutableTreeNode {
                val path = McpJsonTargetUpdater.formatDotPath(pathSegments)
                return DefaultMutableTreeNode(
                        PropertyPathNode(
                            nodeLabel(key, value),
                            path,
                            McpJsonTargetUpdater.isSupportedTargetValue(value),
                        ),
                    )
                    .apply {
                        if (value is JsonObject) {
                            value.forEach { (childKey, childValue) ->
                                add(createNode(childKey, pathSegments + childKey, childValue))
                            }
                        }
                    }
            }

            private fun nodeLabel(key: String, value: JsonElement): String {
                val baseLabel = "$key (${typeLabel(value)})"
                return if (value is JsonObject) baseLabel else "$baseLabel: ${previewValue(value)}"
            }

            private fun typeLabel(value: JsonElement): String {
                return when (value) {
                    is JsonObject -> "object"
                    is JsonArray -> "array"
                    is JsonNull -> "null"
                    is JsonPrimitive -> if (value.isString) "string" else "value"
                }
            }

            private fun previewValue(value: JsonElement): String {
                val preview = value.toString().replace(Regex("\\s+"), " ")
                return if (preview.length <= VALUE_PREVIEW_LENGTH) {
                    preview
                } else {
                    preview.take(VALUE_PREVIEW_LENGTH - 3) + "..."
                }
            }

            private const val VALUE_PREVIEW_LENGTH = 120
        }
    }

    private data class PropertyPathNode(
        val label: String,
        val path: String?,
        val canUpdate: Boolean,
    ) {
        override fun toString(): String = label
    }

    companion object {
        private val COLUMNS =
            arrayOf(
                message("settings.mcp.file"),
                message("settings.mcp.format"),
                message("settings.mcp.property"),
            )
        private const val FILE_COLUMN = 0
        private const val FORMAT_COLUMN = 1
        private const val PROPERTY_COLUMN = 2
    }
}

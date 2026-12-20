package de.moritzf.quota.idea.settings

import com.intellij.lang.Language
import com.intellij.openapi.fileTypes.ExtensionFileNameMatcher
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.ui.BooleanTableCellRenderer
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.SearchTextField
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.DslComponentProperty
import com.intellij.ui.dsl.builder.MAX_LINE_LENGTH_WORD_WRAP
import com.intellij.ui.dsl.builder.Row
import com.intellij.ui.dsl.builder.panel
import com.intellij.ui.dsl.gridLayout.UnscaledGaps
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.JBUI
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.completion.CompletionLanguages
import java.awt.Dimension
import javax.swing.event.DocumentEvent
import javax.swing.table.AbstractTableModel

/**
 * The table is a filtered view. Keep the draft independent of visible rows and installed plugins.
 */
internal class CompletionLanguageSettings {
    private class Entry(language: Language) {
        val id = language.id
        val name = language.displayName
        val defaults = CompletionLanguages.defaultExtensions(id)
        private val type = checkNotNull(language.associatedFileType)
        val extensions by lazy {
            defaults +
                FileTypeManager.getInstance()
                    .getAssociations(type)
                    .filterIsInstance<ExtensionFileNameMatcher>()
                    .map { it.extension }
                    .sorted()
        }
    }

    private val entries =
        Language.getRegisteredLanguages()
            .filter { it.associatedFileType != null && it.id.isNotBlank() }
            .map(::Entry)
            .sortedBy { it.name.lowercase() }
    private val excluded = sortedSetOf<String>()
    private val others = JBCheckBox(message("settings.completion.languages.others"))
    private val search =
        SearchTextField(false).apply {
            // Align the field's border with the table, including space for the search and clear
            // icons.
            putClientProperty(DslComponentProperty.VISUAL_PADDINGS, UnscaledGaps.EMPTY)
            textEditor.emptyText.text = message("settings.completion.filter")
            textEditor.accessibleContext.accessibleName = message("settings.completion.filter")
        }
    private var rows = emptyList<Entry>()
    private val model =
        object : AbstractTableModel() {
            private val headers =
                listOf(
                    message("settings.completion.languages.enabled"),
                    message("settings.completion.languages.language"),
                    message("settings.completion.languages.extensions"),
                )

            override fun getColumnCount() = headers.size

            override fun getColumnName(column: Int) = headers[column]

            override fun getColumnClass(column: Int) =
                if (column == 0) Boolean::class.javaObjectType else String::class.java

            override fun getRowCount() = rows.size

            override fun isCellEditable(row: Int, column: Int) = column == 0

            override fun getValueAt(row: Int, column: Int): Any {
                val language = rows[row]
                return when (column) {
                    0 -> language.id !in excluded
                    1 -> language.name
                    else -> extensions(language).joinToString { "*.$it" }
                }
            }

            override fun setValueAt(value: Any?, row: Int, column: Int) {
                if (column != 0 || value !is Boolean) return
                val id = rows[row].id
                if (value) excluded.remove(id) else excluded.add(id)
                fireTableCellUpdated(row, column)
            }
        }
    private val table =
        JBTable(model).apply {
            accessibleContext.accessibleName = message("settings.completion.languages")
            tableHeader.reorderingAllowed = false
            autoCreateRowSorter = true
            setShowGrid(false)
            fillsViewportHeight = true
            rowHeight = maxOf(rowHeight, JBUI.scale(24))
            preferredScrollableViewportSize = Dimension(JBUI.scale(350), rowHeight * 7)
            columnModel.getColumn(0).apply {
                cellRenderer = BooleanTableCellRenderer()
                cellEditor = JBTable.createBooleanEditor()
                minWidth = JBUI.scale(75)
                preferredWidth = JBUI.scale(85)
                maxWidth = JBUI.scale(110)
            }
            columnModel.getColumn(1).preferredWidth = JBUI.scale(170)
            columnModel.getColumn(2).preferredWidth = JBUI.scale(220)
            JBTable.setupCheckboxShortcut(this, 0)
        }

    private lateinit var bulkActions: Row
    val component = panel {
        row { cell(search).align(AlignX.FILL).resizableColumn() }
        row { cell(JBScrollPane(table)).align(AlignX.FILL).resizableColumn() }
        bulkActions = row {
            link(message("settings.completion.all")) { selectVisible(true) }
            link(message("settings.completion.none")) { selectVisible(false) }
        }
        row { comment(message("settings.completion.languages.dialect"), MAX_LINE_LENGTH_WORD_WRAP) }
        row { cell(others) }
        row {
            comment(message("settings.completion.languages.others.help"), MAX_LINE_LENGTH_WORD_WRAP)
        }
    }

    init {
        others.addItemListener { filter() }
        search.addDocumentListener(
            object : DocumentAdapter() {
                override fun textChanged(e: DocumentEvent) = filter()
            },
        )
        filter()
    }

    val allOtherLanguages
        get() = others.isSelected

    val disabledLanguages
        get() = excluded.joinToString(",")

    fun reset(settings: InlinePreferences) {
        table.cellEditor?.cancelCellEditing()
        excluded.clear()
        excluded.addAll(settings.disabledLanguages.split(',').filter(String::isNotBlank))
        others.isSelected = settings.allOtherLanguages
        search.text = ""
        filter()
    }

    private fun extensions(entry: Entry) =
        if (allOtherLanguages) entry.extensions else entry.defaults

    private fun filter() {
        table.cellEditor?.stopCellEditing()
        val query = search.text.trim()
        val extension = query.removePrefix("*").removePrefix(".")
        rows = entries.filter { entry ->
            (allOtherLanguages || entry.defaults.isNotEmpty()) &&
                (entry.name.contains(query, true) ||
                    entry.id.contains(query, true) ||
                    extensions(entry).any { it.equals(extension, true) })
        }
        table.emptyText.text =
            message(
                if (allOtherLanguages) "settings.completion.languages.empty"
                else "settings.completion.languages.empty.others",
            )
        bulkActions.enabled(rows.isNotEmpty())
        model.fireTableDataChanged()
    }

    private fun selectVisible(selected: Boolean) {
        table.cellEditor?.stopCellEditing()
        rows.forEach { if (selected) excluded.remove(it.id) else excluded.add(it.id) }
        model.fireTableDataChanged()
    }
}

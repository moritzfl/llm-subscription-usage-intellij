package de.moritzf.quota.idea.settings

import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.popup.ListSeparator
import com.intellij.ui.GroupedComboBoxRenderer
import com.intellij.ui.SimpleListCellRenderer
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.MAX_LINE_LENGTH_WORD_WRAP
import com.intellij.ui.dsl.builder.Panel
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.shared.DocumentModels
import java.awt.Component
import javax.swing.JButton
import javax.swing.JList

/** The adjacent row label identifies the test visually; keep the full action name for readers. */
internal open class ModelTestButton(title: String, hint: String) :
    JButton(message("modelTest.action.test")) {
    init {
        getAccessibleContext().accessibleName = title
        toolTipText = hint
    }
}

/** Present a readable choice without changing the model IDs used for tests and persistence. */
internal fun ComboBox<String>.renderModels(
    group: ((String) -> ListSeparator?)? = null,
    tooltip: ((String) -> String)? = null,
    name: (String) -> String = { it },
) {
    fun label(id: String) =
        if (id == DocumentModels.OFF) message("settings.model.off") else name(id)

    // Narrow account panes elide long model IDs. Model discovery can replace the whole list.
    fun updateTooltip() {
        val id = selectedItem as? String
        toolTipText =
            when {
                id == null -> null
                tooltip != null -> tooltip(id)
                id == DocumentModels.OFF -> null
                else -> message("settings.model.selected", name(id))
            }
    }
    addActionListener { updateTooltip() }
    addPropertyChangeListener("model") { updateTooltip() }
    updateTooltip()

    val plain = SimpleListCellRenderer.create<String>("") { label(it) }
    if (group == null) {
        renderer = plain
        return
    }
    // GroupedComboBoxRenderer reads headings from IntelliJ's popup model.
    setSwingPopup(false)
    renderer =
        object : GroupedComboBoxRenderer<String?>(this) {
            override fun getText(item: String?): String = item?.let(::label).orEmpty()

            override fun separatorFor(value: String?): ListSeparator? = value?.let(group)

            // A closed picker has no popup list to render its group headings against.
            override fun getListCellRendererComponent(
                list: JList<out String?>?,
                value: String?,
                index: Int,
                isSelected: Boolean,
                cellHasFocus: Boolean,
            ): Component =
                if (index < 0 && list != null)
                    plain.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus)
                else
                    super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus)
        }
}

/** Keep help below the whole row so it isn't squeezed between the label and the test button. */
internal fun Panel.documentModelRow(
    combo: ComboBox<String>,
    test: DocumentTestButton,
    warning: ExplainerWarningIcon?,
    nativePdf: Boolean = false,
) {
    row(message("settings.model.document.label")) {
        cell(combo).align(AlignX.FILL).resizableColumn()
        if (warning != null) cell(warning)
        cell(test)
    }
    row {
        comment(
            if (nativePdf) message("settings.model.document.nativePdf.help")
            else message("settings.model.document.help"),
            MAX_LINE_LENGTH_WORD_WRAP,
        )
    }
}

internal fun Panel.visionModelRow(picker: VisionModelCombo, test: VisionTestButton) {
    row(message("settings.model.vision.label")) {
        cell(picker.combo).align(AlignX.FILL).resizableColumn()
        cell(test)
    }
    row { comment(message("settings.model.vision.help"), MAX_LINE_LENGTH_WORD_WRAP) }
}

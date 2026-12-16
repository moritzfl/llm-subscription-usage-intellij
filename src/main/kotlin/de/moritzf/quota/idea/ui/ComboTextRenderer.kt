package de.moritzf.quota.idea.ui

import com.intellij.ui.SimpleListCellRenderer
import javax.swing.JList

internal class ComboTextRenderer<T : Any>(private val label: (T) -> String) :
    SimpleListCellRenderer<T>() {
    override fun customize(
        list: JList<out T>,
        value: T?,
        index: Int,
        selected: Boolean,
        hasFocus: Boolean,
    ) {
        text = value?.let(label).orEmpty()
    }
}

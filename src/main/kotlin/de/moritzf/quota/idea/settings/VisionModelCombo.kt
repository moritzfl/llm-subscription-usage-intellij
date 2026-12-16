package de.moritzf.quota.idea.settings

import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.popup.ListSeparator
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.shared.DocumentModels
import javax.swing.DefaultComboBoxModel

/**
 * Settings combo for one account's vision model. "-" (the first entry) keeps vision off; every
 * provider starts there because image analysis is opt-in.
 */
internal class VisionModelCombo(groupUnverified: Boolean = false) {
    val combo =
        ComboBox<String>().apply { prototypeDisplayValue = "mistral-ocr-latest" }.shrinkable()
    private var groupHeaders: Map<String, ListSeparator> = emptyMap()
    private var unverifiedModels: Set<String> = emptySet()

    init {
        combo.renderModels(
            group = if (groupUnverified) ({ id -> groupHeaders[id] }) else null,
            tooltip = ::tooltip,
        )
    }

    fun selected(): String? = combo.selectedItem as? String

    fun storedValue(): String? = DocumentModels.storedSelection(selected(), DocumentModels.OFF)

    fun differs(saved: String?): Boolean =
        DocumentModels.differs(selected(), saved, DocumentModels.OFF)

    fun show(saved: String?, choices: List<String>, unverified: List<String> = emptyList()) {
        val declared = choices.filter { it != DocumentModels.OFF }.distinct()
        unverifiedModels = unverified.filter { it != DocumentModels.OFF && it !in declared }.toSet()
        groupHeaders = buildMap {
            declared.firstOrNull()?.let {
                put(it, ListSeparator(message("settings.model.vision.group.declared")))
            }
            unverifiedModels.firstOrNull()?.let {
                put(it, ListSeparator(message("settings.model.vision.group.unverified")))
            }
        }
        val models = DocumentModels.withOff(declared + unverifiedModels)
        if ((0 until combo.itemCount).map(combo::getItemAt) != models) {
            combo.model = DefaultComboBoxModel(models.toTypedArray())
        }
        val selected = saved?.trim()?.takeIf { it in models } ?: DocumentModels.OFF
        if (combo.selectedItem != selected) combo.selectedItem = selected
        // Discovery may verify image support without changing the selected model.
        combo.toolTipText = tooltip(selected)
    }

    private fun tooltip(id: String): String {
        return if (id == DocumentModels.OFF) {
            message("settings.model.vision.off.tooltip")
        } else if (id in unverifiedModels) {
            message("settings.model.vision.unverified.tooltip", id)
        } else {
            message("settings.model.vision.selected.tooltip", id)
        }
    }
}

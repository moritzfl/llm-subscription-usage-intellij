package de.moritzf.quota.idea.settings

import com.intellij.openapi.ui.ComboBox
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.shared.DocumentModels
import java.awt.event.ItemEvent
import javax.swing.DefaultComboBoxModel

/**
 * Settings combo for one account's document model. Vision rows keep the explainer on a warning
 * icon.
 */
internal class DocumentModelCombo(
    private val defaultModel: String,
    vision: Boolean,
) {
    val combo =
        ComboBox<String>().apply { prototypeDisplayValue = "mistral-ocr-latest" }.shrinkable()
    val warning = ExplainerWarningIcon()
    private val visionWarning = vision

    init {
        combo.renderModels()
        combo.addItemListener { event ->
            if (event.stateChange == ItemEvent.SELECTED) updateWarning()
        }
    }

    fun selected(): String? = combo.selectedItem as? String

    fun storedValue(): String? = DocumentModels.storedSelection(selected(), defaultModel)

    fun differs(saved: String?): Boolean = DocumentModels.differs(selected(), saved, defaultModel)

    fun show(saved: String?, choices: List<String>) {
        val models = DocumentModels.withOff(choices.ifEmpty { listOf(defaultModel) })
        if ((0 until combo.itemCount).map(combo::getItemAt) != models) {
            combo.model = DefaultComboBoxModel(models.toTypedArray())
        }
        val selected =
            saved?.trim()?.takeIf { it in models }
                ?: defaultModel.takeIf { it in models }
                ?: models.first()
        if (combo.selectedItem != selected) combo.selectedItem = selected
        updateWarning()
    }

    private fun updateWarning() {
        val off = selected() == DocumentModels.OFF
        warning.setExplainer(
            message("settings.model.document.warning.title"),
            if (visionWarning && !off) message("settings.model.document.warning") else null,
        )
    }
}

package de.moritzf.quota.idea.settings

import de.moritzf.quota.idea.common.QuotaBundle.message
import javax.swing.JList
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class VisionModelComboTest {
    @Test
    fun closedPickerShowsOffOrTheSelectedModelWhileKeepingTheOriginalId() =
        SwingUtilities.invokeAndWait {
            for (grouped in listOf(false, true)) {
                val picker = VisionModelCombo(groupUnverified = grouped)
                picker.show(null, listOf("vision-model"))
                fun displayName() =
                    picker.combo.renderer
                        .getListCellRendererComponent(
                            JList<String>(),
                            picker.selected(),
                            -1,
                            false,
                            false,
                        )
                        .accessibleContext
                        .accessibleName
                assertEquals(message("settings.model.off"), displayName())
                assertEquals("-", picker.selected())
                picker.combo.selectedItem = "vision-model"
                assertEquals("vision-model", displayName())
                // Discovery can leave a picker unselected until the catalog arrives.
                picker.combo.selectedIndex = -1
                assertEquals("", displayName().orEmpty())
            }
        }

    @Test
    fun unverifiedModelsRemainSelectableAfterDeclaredVisionModels() {
        SwingUtilities.invokeAndWait {
            val picker = VisionModelCombo(groupUnverified = true)
            picker.show(
                "working-but-undeclared",
                listOf("declared"),
                listOf("declared", "working-but-undeclared"),
            )
            assertEquals(
                listOf("-", "declared", "working-but-undeclared"),
                (0 until picker.combo.itemCount).map(picker.combo::getItemAt),
            )
            assertEquals("working-but-undeclared", picker.selected())
            assertEquals(
                message("settings.model.vision.unverified.tooltip", "working-but-undeclared"),
                picker.combo.toolTipText,
            )
            assertFalse(picker.combo.isSwingPopup)

            picker.show("working-but-undeclared", listOf("declared", "working-but-undeclared"))
            assertEquals(
                message("settings.model.vision.selected.tooltip", "working-but-undeclared"),
                picker.combo.toolTipText,
            )
            assertEquals("working-but-undeclared", picker.selected())
        }
    }

    @Test
    fun noDeclaredVisionModelsStillAllowsOptInToUnverifiedModels() {
        SwingUtilities.invokeAndWait {
            val picker = VisionModelCombo(groupUnverified = true)
            picker.show(null, emptyList(), listOf("unverified"))
            assertEquals("-", picker.selected())
            assertEquals(
                listOf("-", "unverified"),
                (0 until picker.combo.itemCount).map(picker.combo::getItemAt),
            )
            picker.combo.selectedItem = "unverified"
            assertEquals("unverified", picker.storedValue())
        }
    }
}

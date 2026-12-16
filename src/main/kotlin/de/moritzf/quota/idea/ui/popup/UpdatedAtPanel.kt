package de.moritzf.quota.idea.ui.popup

import com.intellij.util.ui.JBUI
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.ui.indicator.scaleIconToQuotaStatusSize
import java.awt.Dimension
import java.awt.FlowLayout
import javax.swing.Icon
import javax.swing.JPanel
import javax.swing.UIManager

internal data class UpdatedAtItem(val icons: List<UpdatedAtIcon>, val text: String)

internal data class UpdatedAtIcon(val label: String, val icon: Icon, val account: String? = null)

internal fun groupUpdatedAtItems(items: List<UpdatedAtItem>): List<UpdatedAtItem> =
    items
        .groupBy { it.text }
        .map { (text, group) ->
            UpdatedAtItem(icons = group.flatMap { it.icons }, text = text)
        }

/** Wrap whole timestamp groups. Repeat the time when one group alone would exceed the popup. */
internal class UpdatedAtPanel : PopupFlowPanel(4, 1) {
    private val gap = JBUI.scale(3)

    fun updateItems(items: List<UpdatedAtItem>) {
        removeAll()
        isVisible = items.isNotEmpty()
        if (!isVisible) return
        add(createMutedLabel(message("quota.popup.updated")))
        val maxWidth =
            availableWidth - UIManager.getInt("ScrollBar.width") - 2 * (layout as FlowLayout).hgap
        items.forEach { item ->
            fun newGroup() =
                JPanel(FlowLayout(FlowLayout.LEADING, gap, 0)).apply {
                    isOpaque = false
                    add(createMutedLabel(item.text))
                }
            var group = newGroup()
            val maxNameWidth = maxWidth - group.preferredSize.width - gap
            item.icons.forEach { provider ->
                val label =
                    TruncatingPopupLabel(provider.account.orEmpty()).apply {
                        icon = scaleIconToQuotaStatusSize(provider.icon, this)
                        val name =
                            provider.account?.let { "${provider.label} ($it)" } ?: provider.label
                        detailTooltip = name
                        accessibleContext.accessibleName = name
                        if (preferredSize.width > maxNameWidth)
                            preferredSize =
                                Dimension(
                                    maxNameWidth.coerceAtLeast(icon.iconWidth),
                                    preferredSize.height,
                                )
                    }
                if (
                    group.componentCount > 1 &&
                        group.preferredSize.width + gap + label.preferredSize.width > maxWidth
                ) {
                    add(group)
                    group = newGroup()
                }
                group.add(label, group.componentCount - 1)
            }
            add(group)
        }
        revalidate()
        repaint()
    }
}

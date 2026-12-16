package de.moritzf.quota.idea.settings

import com.intellij.ui.JBColor
import com.intellij.ui.RoundedLineBorder
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBRadioButton
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.ui.indicator.ProviderUiRegistry
import de.moritzf.quota.idea.ui.indicator.QuotaIcons
import de.moritzf.quota.idea.ui.indicator.QuotaIndicatorLocation
import de.moritzf.quota.idea.ui.indicator.QuotaPercentageBar
import de.moritzf.quota.idea.ui.indicator.scaledCakeIcon
import java.awt.BorderLayout
import java.awt.Cursor
import java.awt.Dimension
import java.awt.GridBagLayout
import java.awt.GridLayout
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.BorderFactory
import javax.swing.ButtonGroup
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.SwingConstants
import javax.swing.SwingUtilities

/** Real widget sizes, with sample data so comparing styles never requires a login. */
internal class IndicatorStyleChoices(select: (QuotaDisplayMode) -> Unit) : JPanel() {
    private val grid = GridLayout(1, 1, JBUI.scale(10), JBUI.scale(8))
    private val bar = QuotaPercentageBar()
    private val cake = JBLabel()
    private val group = ButtonGroup()
    private val cards =
        QuotaDisplayMode.entries.associateWith { mode ->
            val preview =
                when (mode) {
                    QuotaDisplayMode.ICON_ONLY -> JBLabel(QuotaIcons.STATUS)
                    QuotaDisplayMode.PERCENTAGE_BAR -> bar
                    QuotaDisplayMode.CAKE_DIAGRAM -> cake
                }
            StyleCard(mode, preview).apply {
                group.add(button)
                button.addActionListener { select(mode) }
            }
        }

    init {
        isOpaque = false
        layout = grid
        cards.values.forEach(::add)
    }

    fun preview(type: QuotaProviderType?, percent: Int) {
        val icon = type?.let { ProviderUiRegistry.forType(it).icon } ?: QuotaIcons.STATUS
        bar.update(
            icon,
            message("settings.indicator.bar.sample", percent),
            percent,
            periodElapsedFraction = 0.55,
        )
        cake.icon = scaledCakeIcon(percent, cake)
    }

    fun showSelection(location: QuotaIndicatorLocation, mode: QuotaDisplayMode, apiOnly: Boolean) {
        val supported = QuotaDisplayMode.supportedFor(location)
        cards.forEach { (style, card) ->
            val description =
                when {
                    apiOnly && style == QuotaDisplayMode.ICON_ONLY ->
                        message("settings.indicator.icon.connections")
                    apiOnly -> message("settings.indicator.requiresQuota")
                    style !in supported -> message("settings.indicator.bar.statusOnly")
                    style == QuotaDisplayMode.ICON_ONLY -> message("settings.indicator.icon.help")
                    style == QuotaDisplayMode.PERCENTAGE_BAR ->
                        message("settings.indicator.bar.help")
                    else -> message("settings.indicator.cake.help")
                }
            card.configure(!apiOnly && style in supported, description)
        }
        cards.getValue(if (apiOnly) QuotaDisplayMode.ICON_ONLY else mode).button.isSelected = true
    }

    private fun cardWidth() = cards.values.maxOf { it.columnWidth }

    override fun getMinimumSize() = Dimension(cardWidth(), super.getMinimumSize().height)

    override fun doLayout() {
        // Stack all three together and put each sample beside its label if they still fit.
        val columnWidth = cardWidth()
        val stack = width < columnWidth * cards.size + grid.hgap * (cards.size - 1)
        grid.rows = if (stack) 0 else 1
        cards.values.forEach { it.arrangeHorizontally(stack && width >= columnWidth * 2) }
        super.doLayout()
    }
}

private class StyleCard(mode: QuotaDisplayMode, preview: JComponent) : JPanel() {
    private val grid = GridLayout(2, 1, JBUI.scale(8), JBUI.scale(4))
    val button = JBRadioButton(mode.toString())
    private val caption =
        JBLabel().apply {
            horizontalAlignment = SwingConstants.CENTER
            foreground = UIUtil.getContextHelpForeground()
        }

    init {
        isOpaque = false
        layout = grid
        button.isOpaque = false
        button.horizontalAlignment = SwingConstants.CENTER
        add(
            JPanel(GridBagLayout()).apply {
                isOpaque = false
                add(preview)
            },
        )
        add(
            JPanel(BorderLayout(0, JBUI.scale(3))).apply {
                isOpaque = false
                add(button, BorderLayout.NORTH)
                add(caption, BorderLayout.SOUTH)
            },
        )
        button.addItemListener { updateBorder() }
        updateBorder()
        addMouseListener(
            object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent) {
                    if (!button.isEnabled || !SwingUtilities.isLeftMouseButton(e)) return
                    button.requestFocusInWindow()
                    button.doClick(0)
                }
            },
        )
    }

    val columnWidth: Int
        get() = components.maxOf { it.preferredSize.width } + insets.left + insets.right

    fun configure(enabled: Boolean, description: String) {
        button.isEnabled = enabled
        button.accessibleContext.accessibleDescription = description
        caption.text = description
        cursor = if (enabled) Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) else null
    }

    fun arrangeHorizontally(horizontal: Boolean) {
        grid.rows = if (horizontal) 1 else 2
    }

    private fun updateBorder() {
        val color =
            if (button.isSelected) JBUI.CurrentTheme.TabbedPane.ENABLED_SELECTED_COLOR
            else JBColor.border()
        val thickness = if (button.isSelected) 2 else 1
        border =
            BorderFactory.createCompoundBorder(
                RoundedLineBorder(color, JBUI.scale(10), JBUI.scale(thickness)),
                JBUI.Borders.empty(12 - thickness),
            )
    }
}

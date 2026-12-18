package de.moritzf.quota.idea.settings

import com.intellij.ui.JBColor
import com.intellij.ui.RoundedLineBorder
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBRadioButton
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import com.intellij.util.ui.accessibility.ScreenReader
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.common.QuotaProviderRegistry
import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.ui.indicator.CompactQuotaIcon
import de.moritzf.quota.idea.ui.indicator.ProviderUiRegistry
import de.moritzf.quota.idea.ui.indicator.QuotaIcons
import de.moritzf.quota.idea.ui.indicator.QuotaIndicatorLocation
import de.moritzf.quota.idea.ui.indicator.QuotaPercentageBar
import de.moritzf.quota.idea.ui.indicator.displayQuotaPercent
import de.moritzf.quota.idea.ui.indicator.scaledCakeIcon
import java.awt.BorderLayout
import java.awt.Cursor
import java.awt.Dimension
import java.awt.GridBagLayout
import java.awt.GridLayout
import java.awt.event.HierarchyListener
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.BorderFactory
import javax.swing.ButtonGroup
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.SwingConstants
import javax.swing.SwingUtilities
import javax.swing.Timer

/** Real widget sizes, with sample data so comparing styles never requires a login. */
internal class IndicatorStyleChoices(
    private val animation: Timer = Timer(150, null),
    select: (QuotaDisplayMode) -> Unit,
) : JPanel() {
    private val grid = GridLayout(1, 1, JBUI.scale(10), JBUI.scale(8))
    private val bar = QuotaPercentageBar()
    private val cake = JBLabel()
    // Pick once per settings dialog. A change of tab, style or usage must not shuffle the badge.
    private val sampleProvider = QuotaProviderRegistry.defaultProviderOrder().random()
    private val singleBar = JBLabel()
    private val compactSamples =
        listOf(QuotaIcons.OPENAI to 30, QuotaIcons.CLAUDE to 75, QuotaIcons.GITHUB to 95)
    private val multipleBars = compactPreview()
    private val compact = JPanel(GridBagLayout()).apply { isOpaque = false }
    private var percent = 40
    private var showRemaining = false
    private var monochromeQuota = false
    private var sourceType: QuotaProviderType? = null
    private val visibility = HierarchyListener { updateAnimation() }
    private val group = ButtonGroup()
    private val cards =
        QuotaDisplayMode.entries.associateWith { mode ->
            val preview =
                when (mode) {
                    QuotaDisplayMode.ICON_ONLY -> JBLabel(QuotaIcons.STATUS)
                    QuotaDisplayMode.PERCENTAGE_BAR -> bar
                    QuotaDisplayMode.COMPACT_BARS -> compact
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
        updatePreview()
        animation.initialDelay = 1000
        animation.addActionListener {
            percent = if (percent == 100) 0 else percent + 1
            updatePreview()
            // Hold the full and empty states long enough to compare the two previews.
            if (percent == 100 || percent == 0) animation.restart()
        }
        addHierarchyListener(visibility)
    }

    fun dispose() {
        removeHierarchyListener(visibility)
        animation.stop()
    }

    fun showSource(type: QuotaProviderType?) {
        sourceType = type
        val badge = ProviderUiRegistry.forType(type ?: sampleProvider).icon
        bar.setProviderIcon(badge)
        singleBar.icon = CompactQuotaIcon(badge, singleBar, 75, showRemaining, monochromeQuota)
    }

    fun showRemainingQuota(show: Boolean) {
        showRemaining = show
        showSource(sourceType)
        updatePreview()
    }

    fun showMonochromeQuota(show: Boolean) {
        monochromeQuota = show
        showSource(sourceType)
        updatePreview()
    }

    private fun compactPreview() =
        JPanel(GridLayout(1, 0, JBUI.scale(8), 0)).apply {
            isOpaque = false
            compactSamples.forEach { add(JBLabel()) }
        }

    private fun updateAnimation() {
        if (isShowing && isEnabled && !ScreenReader.isActive()) animation.start()
        else animation.stop()
    }

    private fun updatePreview() {
        val displayedPercent = displayQuotaPercent(percent, showRemaining)
        bar.updateUsage(
            message("settings.indicator.bar.sample", displayedPercent),
            percent,
            periodElapsedFraction = 0.55,
            showRemaining = showRemaining,
            monochrome = monochromeQuota,
        )
        cake.icon = scaledCakeIcon(displayedPercent, cake, percent, monochromeQuota)
        multipleBars.components.filterIsInstance<JBLabel>().forEachIndexed { index, label ->
            val (badge, usedPercent) = compactSamples[index]
            label.icon = CompactQuotaIcon(badge, label, usedPercent, showRemaining, monochromeQuota)
        }
    }

    fun showSelection(location: QuotaIndicatorLocation, mode: QuotaDisplayMode, apiOnly: Boolean) {
        isEnabled = !apiOnly
        updateAnimation()
        val supported = QuotaDisplayMode.supportedFor(location)
        val preview =
            if (location == QuotaIndicatorLocation.MAIN_TOOLBAR) singleBar else multipleBars
        if (preview.parent !== compact) {
            compact.removeAll()
            compact.add(preview)
            compact.revalidate()
            compact.repaint()
        }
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
                    style == QuotaDisplayMode.COMPACT_BARS &&
                        location == QuotaIndicatorLocation.MAIN_TOOLBAR ->
                        message("settings.indicator.compact.toolbar")
                    style == QuotaDisplayMode.COMPACT_BARS ->
                        message("settings.indicator.compact.help")
                    else -> message("settings.indicator.cake.help")
                }
            card.configure(!apiOnly && style in supported, description)
        }
        cards.getValue(if (apiOnly) QuotaDisplayMode.ICON_ONLY else mode).button.isSelected = true
    }

    private fun cardWidth() = cards.values.maxOf { it.columnWidth }

    override fun getMinimumSize() = Dimension(cardWidth(), super.getMinimumSize().height)

    override fun doLayout() {
        val columnWidth = cardWidth()
        grid.rows =
            when {
                width >= columnWidth * cards.size + grid.hgap * (cards.size - 1) -> 1
                width >= columnWidth * 2 + grid.hgap -> 2
                else -> cards.size
            }
        // In a 2×2 grid, keep both bars on the first row and both icons on the second.
        setComponentZOrder(cards.getValue(QuotaDisplayMode.ICON_ONLY), if (grid.rows == 2) 2 else 0)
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

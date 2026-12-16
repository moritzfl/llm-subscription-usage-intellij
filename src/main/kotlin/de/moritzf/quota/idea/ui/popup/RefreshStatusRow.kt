package de.moritzf.quota.idea.ui.popup

import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.ui.QuotaUiUtil
import de.moritzf.quota.idea.ui.indicator.scaleIconToQuotaStatusSize
import java.awt.Dimension
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.event.MouseEvent
import javax.swing.Icon
import javax.swing.JPanel
import javax.swing.SwingConstants
import javax.swing.UIManager
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

internal data class RefreshItem(
    val id: String,
    val name: String,
    val icon: Icon,
    val lastSuccess: Instant?,
    val error: String?,
    val refreshing: Boolean = false,
) {
    val failed: Boolean
        get() = !refreshing && !error.isNullOrBlank()

    fun details(): String {
        val status =
            when {
                refreshing -> message("quota.refresh.running")
                failed -> error?.lineSequence()?.first()?.take(180)
                else -> null
            }
        val updated =
            lastSuccess?.let {
                val absolute = QuotaUiUtil.formatAbsoluteInstant(it)
                val relative = QuotaUiUtil.formatInstant(it)
                val time = if (relative == absolute) absolute else "$relative ($absolute)"
                message("quota.refresh.last", time)
            } ?: message("quota.refresh.never")
        return listOfNotNull(status, updated).joinToString("\n")
    }
}

/** A single row in popup order. Only the space under an icon changes during a refresh. */
internal class RefreshStatusRow(private val refreshDuration: (String) -> Duration?) : JPanel(null) {
    private val caption = createMutedLabel(message("quota.refresh.title"))
    private val slots = mutableListOf<RefreshSlot>()
    private var items = emptyList<RefreshItem>()

    init {
        isOpaque = false
        add(caption)
    }

    override fun getPreferredSize() =
        Dimension(
            JBUI.scale(POPUP_WIDTH - 2 * POPUP_SIDE_INSET),
            maxOf(caption.preferredSize.height, JBUI.scale(16)) + JBUI.scale(MARKER_HEIGHT),
        )

    // Suppress a yellow flash for quick replies and local rate-limit checks.
    fun updateItems(readings: List<RefreshItem>) {
        val updated = readings.map { item ->
            val pending = (refreshDuration(item.id) ?: Duration.ZERO) >= 300.milliseconds
            if (item.refreshing == pending) item else item.copy(refreshing = pending)
        }
        isVisible = updated.isNotEmpty()
        if (items == updated) return
        items = updated
        if (width > 0) doLayout()
    }

    fun updateProgress() = updateItems(items)

    override fun doLayout() {
        val captionWidth = caption.preferredSize.width
        caption.setBounds(0, 0, captionWidth, height - JBUI.scale(MARKER_HEIGHT))
        val start = captionWidth + JBUI.scale(4)
        // A scrollbar appearing during loading must not move accounts into or out of overflow.
        val right = minOf(width, preferredSize.width - UIManager.getInt("ScrollBar.width"))
        val space = (right - start).coerceAtLeast(0)
        val step = JBUI.scale(22)
        val overflow = items.size * step > space
        val count =
            if (!overflow) items.size
            else {
                val more = message("quota.refresh.more", items.size)
                val reserve = getFontMetrics(font).stringWidth(more) + JBUI.scale(6)
                ((space - reserve) / step).coerceAtLeast(0)
            }
        val needed = count + if (overflow) 1 else 0
        while (slots.size > needed) remove(slots.removeLast())
        while (slots.size < needed) slots.add(RefreshSlot().also { add(it) })
        slots.forEachIndexed { index, slot ->
            val x = start + step * index
            val more = index == count
            slot.setBounds(x, 0, if (more) (right - x).coerceAtLeast(0) else step, height)
            slot.showItems(items.subList(index, if (more) items.size else index + 1))
        }
    }

    private class RefreshSlot : JBLabel() {
        private var entries = emptyList<RefreshItem>()

        init {
            horizontalAlignment = SwingConstants.CENTER
            border = JBUI.Borders.emptyBottom(MARKER_HEIGHT)
        }

        fun showItems(items: List<RefreshItem>) {
            if (entries == items) return
            val single = items.singleOrNull()
            if (entries.singleOrNull()?.icon !== single?.icon) {
                icon = single?.let { scaleIconToQuotaStatusSize(it.icon, this) }
            }
            text = if (single == null) message("quota.refresh.more", items.size) else ""
            entries = items
            getAccessibleContext().accessibleName =
                single?.name ?: message("quota.refresh.moreAccounts", items.size)
            getAccessibleContext().accessibleDescription =
                single?.details() ?: items.joinToString("; ") { "${it.name}: ${it.details()}" }
            toolTipText = getToolTipText(null)
            repaint()
        }

        // Compute relative times on hover, even when the popup has stayed open for minutes.
        override fun getToolTipText(event: MouseEvent?): String {
            val separator = if (entries.size == 1) "<br>" else " — "
            return entries.joinToString("<br>", "<html>", "</html>") {
                "<b>${QuotaUiUtil.escapeHtml(it.name)}</b>$separator" +
                    QuotaUiUtil.escapeHtml(it.details()).replace("\n", "<br>")
            }
        }

        override fun paintComponent(g: Graphics) {
            super.paintComponent(g)
            // Overflow keeps the most important state visible. Shapes also distinguish the colors.
            val failed = entries.any { it.failed }
            if (!failed && entries.none { it.refreshing }) return
            val markerWidth = JBUI.scale(if (failed) 5 else 12)
            val markerHeight = JBUI.scale(if (failed) 5 else 3)
            val graphics = g.create() as Graphics2D
            try {
                graphics.setRenderingHint(
                    RenderingHints.KEY_ANTIALIASING,
                    RenderingHints.VALUE_ANTIALIAS_ON,
                )
                graphics.color = if (failed) FAILED else REFRESHING
                graphics.fillRoundRect(
                    (width - markerWidth) / 2,
                    height - markerHeight,
                    markerWidth,
                    markerHeight,
                    markerHeight,
                    markerHeight,
                )
            } finally {
                graphics.dispose()
            }
        }
    }

    private companion object {
        const val MARKER_HEIGHT = 6
        val REFRESHING = JBColor(0xC58B00, 0xF2C55C)
        val FAILED = JBColor(0xD33D3D, 0xF77575)
    }
}

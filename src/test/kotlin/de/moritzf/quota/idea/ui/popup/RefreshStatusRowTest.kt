package de.moritzf.quota.idea.ui.popup

import com.intellij.ui.components.JBLabel
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.ui.QuotaUiUtil
import de.moritzf.quota.idea.ui.indicator.QuotaIcons
import de.moritzf.quota.idea.ui.onFormEdt
import de.moritzf.quota.idea.ui.writeUiSnapshot
import java.awt.image.BufferedImage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class RefreshStatusRowTest {
    @Test
    fun quickRepliesDoNotFlashAndSlowOrFailedRequestsOnlyChangeTheMarker() = onFormEdt {
        var elapsed: Duration? = null
        val row = RefreshStatusRow { elapsed }
        row.size = row.preferredSize
        val now = Clock.System.now()
        val account = RefreshItem("work", "Codex (A & B)", QuotaIcons.OPENAI, now - 7.minutes, null)
        row.updateItems(listOf(account))
        val slot = row.slots().single()
        val bounds = slot.bounds
        val fresh = pixels(slot)
        val tooltip = slot.getToolTipText(null)
        assertTrue("A &amp; B" in tooltip && "7 minutes ago" in tooltip)
        assertTrue(QuotaUiUtil.formatAbsoluteInstant(now - 7.minutes) in tooltip)

        elapsed = 50.milliseconds
        row.updateProgress()
        assertEquals(fresh, pixels(slot))
        elapsed = 1.seconds
        row.updateProgress()
        val running = pixels(slot)
        assertNotEquals(fresh, running)
        assertTrue(message("quota.refresh.running") in slot.accessibleContext.accessibleDescription)

        elapsed = null
        row.updateItems(listOf(account.copy(error = "Server <offline>")))
        val failed = pixels(slot)
        assertNotEquals(fresh, failed)
        assertNotEquals(running, failed)
        assertTrue("Server &lt;offline&gt;" in slot.getToolTipText(null))
        assertTrue("7 minutes ago" in slot.getToolTipText(null))
        assertEquals(fresh.take(fresh.size / 2), failed.take(fresh.size / 2))
        row.updateItems(listOf(account.copy(lastSuccess = now)))
        assertSame(slot, row.slots().single())
        assertEquals(bounds, slot.bounds)
        assertEquals(fresh, pixels(slot))
        assertTrue("just now" in slot.getToolTipText(null))
        assertFalse("offline" in slot.getToolTipText(null))
    }

    @Test
    fun overflowPreservesEveryAccountAndShowsFailuresBeforePendingRequests() = onFormEdt {
        val accounts =
            (1..18).map {
                RefreshItem("$it", "Account [$it]", QuotaIcons.CLAUDE, Clock.System.now(), null)
            }
        val row = RefreshStatusRow { if (it == "17") 2.seconds else null }
        row.size = row.preferredSize
        row.updateItems(accounts)
        val slots = row.slots()
        val more = slots.last()
        val pending = pixels(more)
        assertEquals("+${accounts.size - slots.size + 1}", more.text)
        assertTrue(message("quota.refresh.running") in more.getToolTipText(null))
        row.updateItems(accounts.dropLast(1) + accounts.last().copy(error = "Offline"))
        row.writeUiSnapshot("refresh-overflow")
        assertSame(more, row.slots().last())
        assertNotEquals(pending, pixels(more))
        assertTrue("Offline" in more.getToolTipText(null))
        val names = slots.joinToString { it.getToolTipText(null) }
        accounts.forEach { assertTrue(it.name in names) }
        assertEquals(1, slots.map { it.y }.distinct().size)
        assertTrue(slots.zipWithNext().all { (left, right) -> left.x + left.width <= right.x })
        assertTrue(more.x + more.width <= row.width && more.width >= more.preferredSize.width)
    }

    private fun RefreshStatusRow.slots() =
        components.filterIsInstance<JBLabel>().filter { it.icon != null || it.text.startsWith("+") }

    private fun pixels(slot: JBLabel): List<Int> {
        val image = BufferedImage(slot.width, slot.height, BufferedImage.TYPE_INT_ARGB)
        val graphics = image.createGraphics()
        try {
            slot.printAll(graphics)
        } finally {
            graphics.dispose()
        }
        return image.getRGB(0, 0, slot.width, slot.height, null, 0, slot.width).toList()
    }
}

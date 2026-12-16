package de.moritzf.quota.idea.ui

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Duration
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.time.Clock
import kotlin.time.Instant

/** UI formatting helpers for timestamps and relative quota time values. */
object QuotaUiUtil {
    private val absoluteFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("MMM d, uuuu HH:mm", Locale.ENGLISH)

    @JvmStatic
    fun formatReset(resetsAt: Instant?): String? {
        if (resetsAt == null) {
            return null
        }

        val duration =
            Duration.ofMillis(
                resetsAt.toEpochMilliseconds() - Clock.System.now().toEpochMilliseconds(),
            )
        val remaining = formatDuration(duration)
        if (remaining != null) {
            return "Resets $remaining"
        }

        val at = formatAbsoluteInstant(resetsAt)
        return "Resets at $at"
    }

    @JvmStatic
    fun formatExpiry(expiresAt: Instant?): String? {
        if (expiresAt == null) {
            return null
        }

        val duration =
            Duration.ofMillis(
                expiresAt.toEpochMilliseconds() - Clock.System.now().toEpochMilliseconds(),
            )
        val remaining = formatDuration(duration)
        if (remaining != null) {
            return "Expires $remaining"
        }

        val at = formatAbsoluteInstant(expiresAt)
        return "Expires at $at"
    }

    @JvmStatic
    fun formatResetCompact(resetsAt: Instant?): String? {
        if (resetsAt == null) {
            return null
        }

        return formatCompactDuration(
            Duration.ofMillis(
                resetsAt.toEpochMilliseconds() - Clock.System.now().toEpochMilliseconds(),
            ),
        )
    }

    @JvmStatic
    fun formatInstant(instant: Instant?): String? {
        if (instant == null) {
            return null
        }

        val ago =
            formatAgo(
                Duration.ofMillis(
                    Clock.System.now().toEpochMilliseconds() - instant.toEpochMilliseconds(),
                ),
            )
        return ago ?: formatAbsoluteInstant(instant)
    }

    @JvmStatic
    fun formatResetInSeconds(resetInSec: Long): String? {
        if (resetInSec <= 0) {
            return null
        }

        val duration = Duration.ofSeconds(resetInSec)
        val remaining = formatDuration(duration)
        if (remaining != null) {
            return "Resets $remaining"
        }
        return null
    }

    private fun formatDuration(duration: Duration): String? {
        val compact = formatCompactDuration(duration) ?: return null
        return "in $compact"
    }

    /**
     * Formats a duration into a compact string like "4d 3h 12m" (without "in" prefix). Returns null
     * for negative durations.
     */
    @JvmStatic
    fun formatCompactDuration(duration: Duration): String? {
        if (duration.isNegative) {
            return null
        }

        val minutes = duration.toMinutes()
        if (minutes < 1) {
            return "<1m"
        }

        val days = minutes / (60 * 24)
        val hours = (minutes % (60 * 24)) / 60
        val mins = minutes % 60
        val builder = StringBuilder()
        if (days > 0) {
            builder.append(days).append('d')
        }
        if (hours > 0) {
            if (builder.isNotEmpty()) {
                builder.append(' ')
            }
            builder.append(hours).append('h')
        }
        if (mins > 0 && days == 0L) {
            if (builder.isNotEmpty()) {
                builder.append(' ')
            }
            builder.append(mins).append('m')
        }
        return builder.toString()
    }

    private fun formatAgo(duration: Duration): String? {
        if (duration.isNegative) {
            return null
        }

        val minutes = duration.toMinutes()
        if (minutes < 1) {
            return "just now"
        }

        val days = minutes / (60 * 24)
        if (days > 0) {
            return if (days == 1L) "1 day ago" else "$days days ago"
        }

        val hours = minutes / 60
        if (hours > 0) {
            return if (hours == 1L) "1 hour ago" else "$hours hours ago"
        }

        return if (minutes == 1L) "1 minute ago" else "$minutes minutes ago"
    }

    /** OpenCode balances are micro cents; 1 dollar is 10^8 of them. */
    @JvmStatic
    fun formatOpenCodeBalance(balance: Long): String =
        formatMoney(BigDecimal.valueOf(balance).movePointLeft(8))

    /**
     * A money amount with two decimals and the sign before the currency symbol: "\$12.35",
     * "-\$0.01", "€1.25", "¥5.00"; currencies without a symbol follow the amount ("5.00 CHF").
     */
    @JvmStatic
    fun formatMoney(amount: Double, currency: String? = "USD"): String =
        formatMoney(BigDecimal.valueOf(amount), currency)

    private fun formatMoney(amount: BigDecimal, currency: String? = "USD"): String {
        val code = currency?.trim()?.uppercase().orEmpty().ifEmpty { "USD" }
        val rounded = amount.setScale(2, RoundingMode.HALF_UP)
        val digits = rounded.abs().toPlainString()
        val sign = if (rounded.signum() < 0) "-" else ""
        return when (code) {
            "USD" -> "$sign\$$digits"
            "EUR" -> "$sign€$digits"
            "GBP" -> "$sign£$digits"
            "CNY" -> "$sign¥$digits"
            else -> "$sign$digits $code"
        }
    }

    /** 1234 -> "1.2k", 46100000 -> "46.1M"; small values stay as-is. */
    @JvmStatic
    fun formatCompactCount(value: Long): String {
        val abs = kotlin.math.abs(value)
        return when {
            abs >= 1_000_000_000L -> trimFraction(value / 1_000_000_000.0) + "B"
            abs >= 1_000_000L -> trimFraction(value / 1_000_000.0) + "M"
            abs >= 1_000L -> trimFraction(value / 1_000.0) + "k"
            else -> value.toString()
        }
    }

    private fun trimFraction(value: Double): String {
        val rounded = kotlin.math.round(value * 10.0) / 10.0
        return if (rounded == rounded.toLong().toDouble()) rounded.toLong().toString()
        else rounded.toString()
    }

    @JvmStatic
    fun escapeHtml(text: String): String {
        return buildString(text.length) {
            text.forEach { char ->
                when (char) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    '"' -> append("&quot;")
                    '\'' -> append("&#39;")
                    else -> append(char)
                }
            }
        }
    }

    internal fun formatAbsoluteInstant(instant: Instant): String {
        val zonedInstant =
            java.time.Instant.ofEpochMilli(instant.toEpochMilliseconds())
                .atZone(ZoneId.systemDefault())
        return absoluteFormatter.format(zonedInstant)
    }
}

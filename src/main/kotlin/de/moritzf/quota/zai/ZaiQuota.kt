package de.moritzf.quota.zai

import de.moritzf.quota.shared.ProviderQuota
import java.time.Duration
import kotlin.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/** Represents Z.ai GLM Coding subscription usage quota data. */
@Serializable
data class ZaiQuota(
    val plan: String = "",
    val sessionUsage: ZaiUsageWindow? = null,
    val weeklyUsage: ZaiUsageWindow? = null,
    val webSearchUsage: ZaiCountUsageWindow? = null,
    override var fetchedAt: Instant? = null,
    @Transient override var rawJson: String? = null,
) : ProviderQuota {
    override fun hasUsageState(): Boolean {
        return sessionUsage != null || weeklyUsage != null || webSearchUsage != null
    }

    override fun usageFraction(): Double? {
        val windows =
            listOfNotNull(
                sessionUsage?.takeIf { it.reported }?.usagePercent,
                weeklyUsage?.takeIf { it.reported }?.usagePercent,
                webSearchUsage?.takeIf { it.reported }?.usagePercent,
            )
        return windows.maxOrNull()?.let { it / 100.0 }
    }

    override fun activityWindows(): Map<String, Double> = buildMap {
        sessionUsage?.takeIf { it.reported }?.usagePercent?.let { put("session", it / 100.0) }
        weeklyUsage?.takeIf { it.reported }?.usagePercent?.let { put("weekly", it / 100.0) }
        webSearchUsage
            ?.takeIf { it.reported }
            ?.usagePercent
            ?.let {
                put("webSearch", it / 100.0)
            }
    }
}

@Serializable
data class ZaiUsageWindow(
    val usagePercent: Double = 0.0,
    val resetsAt: Instant? = null,
    val periodDurationMs: Long? = null,
    /** False when neither an explicit percentage nor usable counters were supplied. */
    val reported: Boolean = true,
) {
    @Transient val periodDuration: Duration? = periodDurationMs?.let(Duration::ofMillis)
}

@Serializable
data class ZaiCountUsageWindow(
    val used: Long = 0,
    val limit: Long = 0,
    val usagePercent: Double = 0.0,
    val resetsAt: Instant? = null,
    val periodDurationMs: Long? = null,
    /** Calls per MCP tool, such as `search-prime` or `web-reader`. */
    val tools: Map<String, Long> = emptyMap(),
    /** False when neither an explicit percentage nor usable counters were supplied. */
    val reported: Boolean = true,
) {
    @Transient val periodDuration: Duration? = periodDurationMs?.let(Duration::ofMillis)
}

package de.moritzf.quota.jetbrains

import de.moritzf.quota.shared.JsonSupport
import de.moritzf.quota.shared.ProviderQuota
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

@Serializable
data class JetBrainsCreditPool(
    val used: Double?,
    val limit: Double?,
    val remaining: Double?,
) {
    fun usageFraction(): Double? =
        if (limit != null && limit > 0 && used != null) (used / limit).coerceIn(0.0, 1.0) else null
}

@Serializable
data class JetBrainsQuota(
    val source: String,
    val accessName: String? = null,
    val period: JetBrainsCreditPool? = null,
    val topUp: JetBrainsCreditPool? = null,
    val resetsAt: Instant? = null,
    val periodMillis: Long? = null,
    val warnings: List<String> = emptyList(),
    override var fetchedAt: Instant? = null,
    override var rawJson: String? = null,
) : ProviderQuota {
    override fun hasUsageState(): Boolean = period != null || topUp != null

    override fun usageFraction(): Double? = period?.usageFraction()

    override fun activityWindows(): Map<String, Double> =
        period?.usageFraction()?.let { mapOf("period" to it) } ?: emptyMap()
}

class JetBrainsQuotaException(
    message: String,
    val statusCode: Int = 0,
    val rawBody: String? = null,
    cause: Throwable? = null,
    val rejectedCredential: Credential? = null,
) : Exception(message, cause) {
    enum class Credential {
        ID_TOKEN,
        REFRESH_TOKEN,
    }
}

/** The CLI already expresses amounts in AI credits, including fields named `*Dollars`. */
internal fun parseJetBrainsCliQuota(raw: String): JetBrainsQuota {
    val root = parseObject(raw)
    val tariffValue = root.field("tariffQuota", "tariff_quota").takeUnless { it is JsonNull }
    val topUpValue = root.field("topUpQuota", "top_up_quota").takeUnless { it is JsonNull }
    val tariff = (tariffValue as? JsonObject)?.creditPool(1.0)
    val topUp = (topUpValue as? JsonObject)?.creditPool(1.0)
    // Legacy totals are not necessarily the monthly pool when a separate top-up exists.
    val legacy =
        if (tariffValue == null && topUpValue == null) {
            val used = root.field("usedDollars", "used_dollars").creditAmount()
            val limit = root.field("maxDollars", "max_dollars").creditAmount()
            if (used != null && limit != null)
                JetBrainsCreditPool(used, limit, (limit - used).coerceAtLeast(0.0))
            else null
        } else null
    val period = tariff ?: legacy
    if (period == null && topUp == null)
        throw JetBrainsQuotaException(
            "JetBrains Air returned no readable credit balance.",
            200,
            raw,
        )
    return JetBrainsQuota(
        source = "cli",
        accessName = root.text("licenseName", "license_name"),
        period = period,
        topUp = topUp,
        resetsAt = root.field("refillNext", "refill_next").epochInstant(),
        fetchedAt = Clock.System.now(),
        rawJson = raw,
    )
}

/** The quota API reports 100,000 internal units per AI credit. */
internal fun parseJetBrainsNativeQuota(
    quotaJson: String,
    refillJson: String?,
    accessName: String?,
    rawResponse: String,
): JetBrainsQuota {
    val root = parseObject(quotaJson)
    val current = root["current"] as? JsonObject
    val tariff = (current?.get("tariffQuota") as? JsonObject)?.creditPool(100_000.0)
    val topUp = (current?.get("topUpQuota") as? JsonObject)?.creditPool(100_000.0)
    val total =
        if (
            current != null &&
                tariff == null &&
                current["topUpQuota"].let { it == null || it is JsonNull }
        )
            current.creditPool(100_000.0)
        else null
    val period = tariff ?: total
    if (period == null && topUp == null)
        throw JetBrainsQuotaException(
            "JetBrains AI returned no readable credit balance.",
            200,
            rawResponse,
        )
    val refill =
        refillJson
            ?.let { runCatching { JsonSupport.json.parseToJsonElement(it) }.getOrNull() }
            ?.let { it as? JsonObject }
            ?.get("current") as? JsonObject
    val periodMillis =
        (((refill?.get("tariff") as? JsonObject)?.get("period") as? JsonObject)?.get("millis")
                as? JsonPrimitive)
            ?.longOrNull
            ?.takeIf { it > 0 }
    return JetBrainsQuota(
        source = "login",
        accessName = accessName,
        period = period,
        topUp = topUp,
        resetsAt = refill?.get("next").epochInstant(),
        periodMillis = periodMillis,
        fetchedAt = Clock.System.now(),
        rawJson = rawResponse,
    )
}

private fun parseObject(raw: String): JsonObject =
    runCatching { JsonSupport.json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
        ?: throw JetBrainsQuotaException("JetBrains returned invalid quota JSON.", 200, raw)

private fun JsonObject.creditPool(scale: Double): JetBrainsCreditPool? {
    val used = this["current"].creditAmount()?.div(scale)
    val limit = this["maximum"].creditAmount()?.div(scale)
    val remaining =
        this["available"].creditAmount()?.div(scale)
            ?: if (used != null && limit != null) (limit - used).coerceAtLeast(0.0) else null
    if (used == null && limit == null && remaining == null) return null
    return JetBrainsCreditPool(used, limit, remaining)
}

private fun JsonElement?.creditAmount(): Double? {
    val amount = if (this is JsonObject) this["amount"] else this
    return (amount as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() && it >= 0.0 }
}

private fun JsonElement?.epochInstant(): Instant? =
    (this as? JsonPrimitive)
        ?.longOrNull
        ?.takeIf { it > 0 }
        ?.let {
            runCatching { Instant.fromEpochMilliseconds(it) }.getOrNull()
        }

private fun JsonObject.field(camel: String, snake: String): JsonElement? =
    this[camel] ?: this[snake]

private fun JsonObject.text(camel: String, snake: String): String? =
    (field(camel, snake) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

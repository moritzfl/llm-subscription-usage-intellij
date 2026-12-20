package de.moritzf.quota.minimax

import de.moritzf.quota.shared.JsonSupport
import de.moritzf.quota.shared.LenientDoubleOrNullSerializer
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import kotlin.math.abs
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

open class MiniMaxQuotaClient(
    private val httpClient: HttpClient = HttpClient.newHttpClient(),
    private val endpointsByRegion: (MiniMaxRegion) -> List<URI> = Companion::endpointsFor,
) {
    open fun fetchQuota(apiKey: String, region: MiniMaxRegion): MiniMaxQuota {
        require(apiKey.isNotBlank()) { "apiKey must not be null or blank" }

        var lastException: MiniMaxQuotaException? = null
        for (endpoint in endpointsByRegion(region)) {
            try {
                val body = getJson(apiKey, endpoint)
                val quota = parseQuota(body, region)
                quota.fetchedAt = Clock.System.now()
                quota.rawJson = body
                return quota
            } catch (exception: MiniMaxQuotaException) {
                lastException = exception
                if (
                    exception.isRejectedKey() ||
                        exception.statusCode == 429 ||
                        exception.cause is InterruptedException
                )
                    throw exception
            }
        }
        throw lastException ?: MiniMaxQuotaException("Request failed. Check your connection.")
    }

    private fun getJson(apiKey: String, endpoint: URI): String {
        val request =
            HttpRequest.newBuilder()
                .uri(endpoint)
                .timeout(Duration.ofSeconds(30))
                .header("Authorization", "Bearer $apiKey")
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .GET()
                .build()

        val response =
            try {
                httpClient.send(request, HttpResponse.BodyHandlers.ofString())
            } catch (exception: IOException) {
                throw MiniMaxQuotaException(
                    "Request failed. Check your connection.",
                    0,
                    null,
                    exception,
                )
            } catch (exception: InterruptedException) {
                Thread.currentThread().interrupt()
                throw MiniMaxQuotaException(
                    "Request failed. Check your connection.",
                    0,
                    null,
                    exception,
                )
            }

        val status = response.statusCode()
        val body = response.body()
        if (status == 401 || status == 403) {
            throw MiniMaxQuotaException(
                "Session expired. Check your MiniMax subscription key.",
                status,
                body,
            )
        }
        if (status !in 200..299) {
            throw MiniMaxQuotaException(
                "Request failed (HTTP $status). Try again later.",
                status,
                body,
            )
        }
        return body
    }

    companion object {
        private const val STATUS_EXHAUSTED = 2
        private const val STATUS_UNLIMITED = 3
        private const val STATUS_RATE_LIMITED = 1002
        private const val STATUS_NO_ACTIVE_PLAN = 2062
        private const val MILLIS_EPOCH_THRESHOLD = 10_000_000_000L

        // Prefer the full response (counts, boosts and video), then the documented M Plan
        // percentages.
        private val GLOBAL_ENDPOINTS =
            listOf(
                MiniMaxRegion.GLOBAL.apiHost.resolve("v1/token_plan/remains"),
                MiniMaxRegion.GLOBAL.apiHost.resolve("backend/account/token_plan/remains_percent"),
                URI.create("https://www.minimax.io/v1/token_plan/remains"),
                URI.create("https://api.minimax.io/v1/api/openplatform/coding_plan/remains"),
                URI.create("https://api.minimax.io/v1/coding_plan/remains"),
                URI.create("https://www.minimax.io/v1/api/openplatform/coding_plan/remains"),
            )
        private val CN_ENDPOINTS =
            listOf(
                MiniMaxRegion.CN.apiHost.resolve("v1/token_plan/remains"),
                MiniMaxRegion.CN.apiHost.resolve("backend/account/token_plan/remains_percent"),
                URI.create("https://api.minimaxi.com/v1/token_plan/remains"),
                URI.create("https://api.minimaxi.com/v1/api/openplatform/coding_plan/remains"),
                URI.create("https://api.minimaxi.com/v1/coding_plan/remains"),
            )

        internal fun endpointsFor(region: MiniMaxRegion): List<URI> {
            return if (region == MiniMaxRegion.CN) CN_ENDPOINTS else GLOBAL_ENDPOINTS
        }

        fun parseQuota(body: String, region: MiniMaxRegion): MiniMaxQuota {
            val dto =
                try {
                    JsonSupport.json.decodeFromString<MiniMaxResponseDto>(body)
                } catch (exception: Exception) {
                    throw MiniMaxQuotaException("Could not parse usage data.", 200, body, exception)
                }

            val statusCode = dto.baseResp?.statusCode ?: 0
            val statusMessage = dto.baseResp?.statusMsg.orEmpty()
            // 2062 on a usage read can mean either a rate limit or a Credits-only account.
            if (
                statusCode == STATUS_RATE_LIMITED ||
                    statusCode == STATUS_NO_ACTIVE_PLAN &&
                        statusMessage.contains("rate limit", ignoreCase = true)
            ) {
                throw MiniMaxQuotaException(
                    "MiniMax rate-limited the usage request. Try again later.",
                    429,
                    body,
                )
            }
            if (statusCode == STATUS_NO_ACTIVE_PLAN) {
                return MiniMaxQuota(region = region, planActive = false)
            }
            if (statusCode != 0) {
                // 1004 is a missing or rejected key and 2049 an invalid one, both with HTTP 200.
                if (
                    statusCode in MiniMaxQuotaException.KEY_REJECTIONS ||
                        statusMessage.contains("auth", ignoreCase = true)
                ) {
                    throw MiniMaxQuotaException(
                        "Session expired. Check your MiniMax subscription key.",
                        401,
                        body,
                    )
                }
                throw MiniMaxQuotaException(
                    "MiniMax API error: ${statusMessage.ifBlank { statusCode.toString() }}",
                    statusCode,
                    body,
                )
            }

            val remains = dto.modelRemains.orEmpty()
            val item =
                remains.firstOrNull { it.modelName.equals("general", ignoreCase = true) }
                    ?: remains.firstOrNull { !it.isVideo() }
                    ?: remains.firstOrNull()
                    ?: throw MiniMaxQuotaException("Could not parse usage data.", 200, body)
            val countdownIsMillis = countdownUsesMillis(item)
            val video = remains.firstOrNull { it !== item && it.isVideo() && it.inPlan() }

            return MiniMaxQuota(
                plan = normalizePlan(inferPlan(item, region), region),
                region = region,
                weeklyUnlimited = item.currentWeeklyStatus == STATUS_UNLIMITED && item.inPlan(),
                weeklyBoost =
                    (item.weeklyBoostPermille ?: item.weeklyBoostPermill)
                        ?.takeIf { it > 0 && it != 1000.0 }
                        ?.let { it / 1000.0 },
                videoUsage = video?.intervalWindow(countdownUsesMillis(video), required = true),
                videoWeeklyUsage = video?.weeklyWindow(countdownUsesMillis(video)),
                sessionUsage = item.intervalWindow(countdownIsMillis, required = true),
                weeklyUsage = item.weeklyWindow(countdownIsMillis),
            )
        }

        private fun MiniMaxRemainDto.isVideo(): Boolean =
            modelName.equals("video", ignoreCase = true)

        /** A lane outside the plan reports zero totals and unlimited status in both windows. */
        private fun MiniMaxRemainDto.inPlan(): Boolean =
            !(currentIntervalStatus == STATUS_UNLIMITED &&
                currentWeeklyStatus == STATUS_UNLIMITED &&
                (currentIntervalTotalCount ?: 0L) == 0L &&
                (currentWeeklyTotalCount ?: 0L) == 0L)

        private fun MiniMaxRemainDto.intervalWindow(
            countdownIsMillis: Boolean,
            required: Boolean,
        ): MiniMaxUsageWindow? =
            parseWindow(
                total = currentIntervalTotalCount,
                explicitUsed = currentIntervalUsedCount,
                usageCount = currentIntervalUsageCount,
                remainingCount = currentIntervalRemainingCount,
                remainsCount = currentIntervalRemainsCount,
                remainingPercent = currentIntervalRemainingPercent,
                usedPercent = currentIntervalUsedPercent.percent(),
                status = currentIntervalStatus,
                startTime = startTime,
                endTime = endTime,
                remainsTime = remainsTime,
                countdownIsMillis = countdownIsMillis,
                required = required,
            )

        private fun MiniMaxRemainDto.weeklyWindow(countdownIsMillis: Boolean): MiniMaxUsageWindow? =
            parseWindow(
                total = currentWeeklyTotalCount,
                explicitUsed = currentWeeklyUsedCount,
                usageCount = currentWeeklyUsageCount,
                remainingCount = currentWeeklyRemainingCount,
                remainsCount = currentWeeklyRemainsCount,
                remainingPercent = currentWeeklyRemainingPercent,
                usedPercent = currentWeeklyUsedPercent.percent(),
                status = currentWeeklyStatus,
                startTime = weeklyStartTime,
                endTime = weeklyEndTime,
                remainsTime = weeklyRemainsTime,
                countdownIsMillis = countdownIsMillis,
                required = false,
            )

        private fun JsonElement?.percent(): Double? =
            (this as? JsonPrimitive)
                ?.contentOrNull
                ?.trim()
                ?.removeSuffix("%")
                ?.trim()
                ?.toDoubleOrNull()
                ?.takeIf { it in 0.0..100.0 }

        private fun parseWindow(
            total: Long?,
            explicitUsed: Long?,
            usageCount: Long?,
            remainingCount: Long?,
            remainsCount: Long?,
            remainingPercent: Double?,
            usedPercent: Double?,
            status: Int?,
            startTime: Long?,
            endTime: Long?,
            remainsTime: Long?,
            countdownIsMillis: Boolean,
            required: Boolean,
        ): MiniMaxUsageWindow? {
            if (status == STATUS_UNLIMITED) return null
            val hasSignal =
                usedPercent != null ||
                    remainingPercent != null ||
                    status != null ||
                    startTime != null ||
                    endTime != null ||
                    remainsTime != null ||
                    (total ?: 0L) > 0L ||
                    explicitUsed != null ||
                    usageCount != null ||
                    remainingCount != null ||
                    remainsCount != null
            if (!required && !hasSignal) return null

            val resetsAt =
                endTime?.let(::epochSecondsOrMillis)
                    ?: remainsTime?.let { countdownInstant(it, countdownIsMillis) }
            val startMs = startTime?.let { epochSecondsOrMillis(it).toEpochMilliseconds() }
            val endMs = endTime?.let { epochSecondsOrMillis(it).toEpochMilliseconds() }
            val periodDurationMs =
                if (startMs != null && endMs != null && endMs > startMs) endMs - startMs else null

            val remaining = remainingCount ?: remainsCount
            val usedFromCounts =
                when {
                    explicitUsed != null -> explicitUsed
                    remaining != null && (total ?: 0L) > 0L ->
                        (total!! - remaining).coerceAtLeast(0)
                    usageCount != null && total != null ->
                        resolveUsedCount(
                            usageCount,
                            total,
                            remainingPercent ?: usedPercent?.let { 100.0 - it },
                        )
                    else -> null
                }
            val percentFromCounts =
                if (total != null && total > 0 && usedFromCounts != null) {
                    usedFromCounts.toDouble() / total.toDouble() * 100.0
                } else {
                    null
                }
            val percentFromRemaining = remainingPercent?.let { (100.0 - it).coerceAtLeast(0.0) }
            val reported =
                status == STATUS_EXHAUSTED ||
                    usedPercent != null ||
                    percentFromRemaining != null ||
                    percentFromCounts != null
            val usagePercent =
                when {
                    status == STATUS_EXHAUSTED -> 100.0
                    percentFromRemaining != null -> percentFromRemaining
                    usedPercent != null -> usedPercent
                    percentFromCounts != null -> percentFromCounts
                    else -> 0.0
                }

            return MiniMaxUsageWindow(
                used = usedFromCounts ?: 0,
                limit = if (usedFromCounts != null) total ?: 0 else 0,
                usagePercent = usagePercent,
                reported = reported,
                resetsAt = resetsAt,
                periodDurationMs = periodDurationMs,
            )
        }

        private fun resolveUsedCount(
            reportedCount: Long,
            total: Long,
            remainingPercent: Double?,
        ): Long? {
            if (total <= 0 || reportedCount !in 0..total) return null
            // MiniMax's CLI resolves old remaining counts and new consumed counts against
            // the authoritative remaining percentage, allowing one point for rounding.
            if (remainingPercent == null) return total - reportedCount
            val asRemaining = reportedCount.toDouble() / total * 100.0
            val asUsed = (total - reportedCount).toDouble() / total * 100.0
            val remainingDistance = abs(asRemaining - remainingPercent)
            val usedDistance = abs(asUsed - remainingPercent)
            if (minOf(remainingDistance, usedDistance) > 1.0) return null
            return if (usedDistance < remainingDistance) reportedCount else total - reportedCount
        }

        private fun countdownUsesMillis(item: MiniMaxRemainDto): Boolean {
            return timesAreMillis(item.startTime, item.endTime) ||
                timesAreMillis(item.weeklyStartTime, item.weeklyEndTime) ||
                looksLikeMillisCountdown(item.remainsTime) ||
                looksLikeMillisCountdown(item.weeklyRemainsTime)
        }

        private fun timesAreMillis(startTime: Long?, endTime: Long?): Boolean {
            val sample = endTime ?: startTime ?: return false
            return sample >= MILLIS_EPOCH_THRESHOLD
        }

        private fun looksLikeMillisCountdown(value: Long?): Boolean {
            return value != null && value > 604_800L
        }

        private fun countdownInstant(value: Long, millisTimes: Boolean): Instant {
            val duration = if (millisTimes) value.milliseconds else value.seconds
            return Clock.System.now().plus(duration)
        }

        private fun epochSecondsOrMillis(value: Long): Instant {
            val millis = if (value < MILLIS_EPOCH_THRESHOLD) value * 1000 else value
            return Instant.fromEpochMilliseconds(millis)
        }

        private fun normalizePlan(plan: String, region: MiniMaxRegion): String {
            val base = plan.trim().ifBlank { "MiniMax Token Plan" }
            val suffix = " (${region})"
            return if (base.endsWith(suffix)) base else base + suffix
        }

        private fun inferPlan(item: MiniMaxRemainDto, region: MiniMaxRegion): String {
            val titled = item.currentSubscribeTitle ?: item.planName ?: item.plan
            if (!titled.isNullOrBlank()) return titled.trim()
            val weekly =
                item.currentWeeklyRemainingPercent != null ||
                    item.currentWeeklyStatus != null ||
                    item.weeklyEndTime != null ||
                    item.weeklyRemainsTime != null ||
                    (item.currentWeeklyTotalCount ?: 0L) > 0L
            if (weekly || item.currentIntervalRemainingPercent != null) {
                return "MiniMax Token Plan"
            }
            val total = item.currentIntervalTotalCount ?: 0
            return when (region) {
                MiniMaxRegion.GLOBAL ->
                    when (total) {
                        100L,
                        1500L -> "MiniMax Coding Lite"
                        300L,
                        4500L -> "MiniMax Coding Pro"
                        1000L,
                        15000L -> "MiniMax Coding Max"
                        2000L,
                        30000L -> "MiniMax Coding Ultra"
                        else -> "MiniMax Coding Plan"
                    }
                MiniMaxRegion.CN ->
                    when (total) {
                        600L -> "MiniMax Coding Lite"
                        1500L -> "MiniMax Coding Pro"
                        4500L -> "MiniMax Coding Max"
                        else -> "MiniMax Coding Plan"
                    }
            }
        }
    }
}

@Serializable
private data class MiniMaxResponseDto(
    @SerialName("base_resp") val baseResp: MiniMaxBaseRespDto? = null,
    @SerialName("model_remains") val modelRemains: List<MiniMaxRemainDto>? = null,
)

@Serializable
private data class MiniMaxBaseRespDto(
    @SerialName("status_code") val statusCode: Int? = null,
    @SerialName("status_msg") val statusMsg: String? = null,
)

@Serializable
private data class MiniMaxRemainDto(
    @SerialName("model_name") val modelName: String? = null,
    @SerialName("current_interval_total_count") val currentIntervalTotalCount: Long? = null,
    @SerialName("current_interval_usage_count") val currentIntervalUsageCount: Long? = null,
    @SerialName("current_interval_used_count") val currentIntervalUsedCount: Long? = null,
    @SerialName("current_interval_remaining_count") val currentIntervalRemainingCount: Long? = null,
    @SerialName("current_interval_remains_count") val currentIntervalRemainsCount: Long? = null,
    @Serializable(with = LenientDoubleOrNullSerializer::class)
    @SerialName("current_interval_remaining_percent")
    val currentIntervalRemainingPercent: Double? = null,
    @SerialName("current_interval_used_percent")
    val currentIntervalUsedPercent: JsonElement? = null,
    @SerialName("current_interval_status") val currentIntervalStatus: Int? = null,
    @SerialName("start_time") val startTime: Long? = null,
    @SerialName("end_time") val endTime: Long? = null,
    @SerialName("remains_time") val remainsTime: Long? = null,
    @SerialName("current_weekly_total_count") val currentWeeklyTotalCount: Long? = null,
    @SerialName("current_weekly_usage_count") val currentWeeklyUsageCount: Long? = null,
    @SerialName("current_weekly_used_count") val currentWeeklyUsedCount: Long? = null,
    @SerialName("current_weekly_remaining_count") val currentWeeklyRemainingCount: Long? = null,
    @SerialName("current_weekly_remains_count") val currentWeeklyRemainsCount: Long? = null,
    @Serializable(with = LenientDoubleOrNullSerializer::class)
    @SerialName("current_weekly_remaining_percent")
    val currentWeeklyRemainingPercent: Double? = null,
    @SerialName("current_weekly_used_percent") val currentWeeklyUsedPercent: JsonElement? = null,
    @SerialName("current_weekly_status") val currentWeeklyStatus: Int? = null,
    @SerialName("weekly_start_time") val weeklyStartTime: Long? = null,
    @SerialName("weekly_end_time") val weeklyEndTime: Long? = null,
    @SerialName("weekly_remains_time") val weeklyRemainsTime: Long? = null,
    @SerialName("current_subscribe_title") val currentSubscribeTitle: String? = null,
    @Serializable(with = LenientDoubleOrNullSerializer::class)
    @SerialName("weekly_boost_permille")
    val weeklyBoostPermille: Double? = null,
    @Serializable(with = LenientDoubleOrNullSerializer::class)
    @SerialName("weekly_boost_permill")
    val weeklyBoostPermill: Double? = null,
    @SerialName("plan_name") val planName: String? = null,
    val plan: String? = null,
)

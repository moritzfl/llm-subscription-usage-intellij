package de.moritzf.proxy.fim

import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap

class CompletionsGuard(private val clock: () -> Long = { System.currentTimeMillis() }) {
    private val requestTimes = ConcurrentHashMap<String, ArrayDeque<Long>>()
    private val circuitOpenUntil = ConcurrentHashMap<String, Long>()
    private val quotaErrors = ConcurrentHashMap<String, Int>()

    fun tryStart(key: String, config: CompletionsConfig): GuardDecision {
        if (!config.enabled) return GuardDecision.Skip("disabled")
        if (config.modelLocalId.isBlank()) return GuardDecision.Skip("no-model")
        val now = clock()
        val openUntil = circuitOpenUntil[key]
        if (openUntil != null && now < openUntil) {
            return GuardDecision.Skip("circuit-open")
        }
        val window = requestTimes.getOrPut(key) { ArrayDeque() }
        synchronized(window) {
            val last = window.peekLast()
            if (last != null && now - last < config.minIntervalMillis) {
                return GuardDecision.Skip("min-interval")
            }
            while (window.isNotEmpty() && now - window.peekFirst() >= 60_000L) {
                window.removeFirst()
            }
            if (window.size >= config.maxRequestsPerMinute) {
                return GuardDecision.Skip("rpm")
            }
            window.addLast(now)
        }
        return GuardDecision.Allow
    }

    fun noteQuotaError(key: String) {
        val count = quotaErrors.merge(key, 1) { previous, _ -> previous + 1 } ?: 1
        if (count >= CIRCUIT_ERROR_THRESHOLD) {
            circuitOpenUntil[key] = clock() + CIRCUIT_OPEN_MILLIS
            quotaErrors[key] = 0
        }
    }

    fun noteSuccess(key: String) {
        quotaErrors.remove(key)
    }

    companion object {
        const val CIRCUIT_ERROR_THRESHOLD = 3
        const val CIRCUIT_OPEN_MILLIS = 5 * 60_000L

        fun budget(context: FimContext, maxChars: Int): FimContext {
            if (maxChars <= 0)
                return context.copy(extraFiles = emptyList(), prefix = "", suffix = "")
            var remaining = maxChars
            val extra = ArrayList<FimFileSlice>()
            for (slice in context.extraFiles) {
                val size = slice.path.length + slice.content.length
                if (size > remaining) continue
                extra += slice
                remaining -= size
            }
            val suffixKeep = minOf(context.suffix.length, remaining / 3)
            val suffix = context.suffix.take(suffixKeep)
            remaining -= suffix.length
            val prefix =
                if (context.prefix.length <= remaining) {
                    context.prefix
                } else {
                    context.prefix.takeLast(remaining)
                }
            return context.copy(prefix = prefix, suffix = suffix, extraFiles = extra)
        }
    }
}

sealed class GuardDecision {
    data object Allow : GuardDecision()

    data class Skip(val reason: String) : GuardDecision()
}

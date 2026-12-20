package de.moritzf.proxy.fim

data class CompletionsConfig(
    val enabled: Boolean = false,
    val modelLocalId: String = "",
    val maxOutputTokens: Int = DEFAULT_MAX_OUTPUT_TOKENS,
    val maxRequestsPerMinute: Int = DEFAULT_MAX_REQUESTS_PER_MINUTE,
    val minIntervalMillis: Long = DEFAULT_MIN_INTERVAL_MILLIS,
    val timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
    val priorityTier: Boolean = false,
    val maxPromptChars: Int = DEFAULT_MAX_PROMPT_CHARS,
) {
    companion object {
        const val DEFAULT_MAX_OUTPUT_TOKENS = 512
        const val MIN_OUTPUT_TOKENS = 16
        const val MAX_OUTPUT_TOKENS = 4096
        const val DEFAULT_MAX_REQUESTS_PER_MINUTE = 20
        const val MIN_REQUESTS_PER_MINUTE = 1
        const val MAX_REQUESTS_PER_MINUTE = 120
        const val DEFAULT_MIN_INTERVAL_MILLIS = 500L
        const val DEFAULT_TIMEOUT_SECONDS = 10
        const val DEFAULT_TIMEOUT_MILLIS = DEFAULT_TIMEOUT_SECONDS * 1000L
        const val DEFAULT_MAX_PROMPT_CHARS = 12_288
        const val SERVICE_TIER_PRIORITY = "priority"

        fun clampMaxOutputTokens(value: Int): Int =
            value.coerceIn(MIN_OUTPUT_TOKENS, MAX_OUTPUT_TOKENS)

        fun clampMaxRequestsPerMinute(value: Int): Int =
            value.coerceIn(MIN_REQUESTS_PER_MINUTE, MAX_REQUESTS_PER_MINUTE)
    }
}

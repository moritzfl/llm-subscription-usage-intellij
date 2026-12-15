package de.moritzf.proxy.model

import java.util.Locale

/** Model catalog and constraints for Codex with a ChatGPT account, not the public OpenAI API. */
internal object ChatGptSubscriptionModels {
    private const val GPT_6_3_ASTRA = "gpt-6.3-astra"
    const val DEFAULT_MODEL = GPT_6_3_ASTRA

    // Visible base IDs in Codex's bundled models-manager/models.json, in picker priority order.
    // Reserve is a ChatGPT quota fallback, not an entry in the bundled catalog.
    val advertised =
        listOf(
            DEFAULT_MODEL,
            "gpt-6.2-sol",
            "gpt-6.2-astra",
            "gpt-6.1-terra",
            "gpt-6.1-sol",
            "gpt-6-astra",
            "gpt-6-sol",
            "gpt-6-luna",
            "gpt-5.6-sol",
            "gpt-5.6-terra",
            "gpt-5.6-luna",
            "gpt-reserve",
            "gpt-5.5",
        )

    // These slugs are not advertised and fail locally instead of being forwarded.
    private val UNSUPPORTED_PREFIXES =
        listOf(
            "gpt-5.4",
            "gpt-5.2",
            "gpt-5.3-codex",
            "gpt-5.5-pro",
        )

    private val GPT_6_2_EFFORTS = listOf("low", "medium", "high", "xhigh", "max", "ultra")
    private val GPT_6_3_ASTRA_EFFORTS = GPT_6_2_EFFORTS + "persistent"

    fun supportsAudioInput(model: String?): Boolean = baseName(model) == GPT_6_3_ASTRA

    // Use the bundled picker defaults, not the larger opt-in window or public API limits.
    fun maxInputTokens(model: String): Int =
        when (baseName(model)) {
            "gpt-6.2-sol",
            "gpt-6.1-sol",
            "gpt-6.1-terra" -> 500_000
            else -> 272_000
        }

    /** Codex picker levels. Other models keep their existing compatibility rules. */
    fun reasoningEfforts(model: String): List<String>? =
        when (baseName(model)) {
            GPT_6_3_ASTRA -> GPT_6_3_ASTRA_EFFORTS
            "gpt-6.2-sol",
            "gpt-6.2-astra" -> GPT_6_2_EFFORTS
            else -> null
        }

    // Codex 0.177.3 ModelInfo::resolve_reasoning_effort uses Astra's multi_agent_reasoning_effort
    // for Ultra and the wire value "disabled" for Persistent.
    fun upstreamEffort(model: String, effort: String): String {
        if (baseName(model) != GPT_6_3_ASTRA) return effort
        return when (effort) {
            "ultra" -> "xhigh"
            "persistent" -> "disabled"
            else -> effort
        }
    }

    fun isUnsupported(model: String?): Boolean {
        val name = baseName(model)
        if (name.isEmpty()) return false
        return UNSUPPORTED_PREFIXES.any { prefix -> name == prefix || name.startsWith("$prefix-") }
    }

    fun unsupportedMessage(model: String?): String {
        val name = baseName(model).ifEmpty { "model" }
        return "The '$name' model is not supported when using Codex with a ChatGPT account."
    }

    private fun baseName(model: String?): String {
        return model?.trim()?.lowercase(Locale.ROOT)?.substringBefore(" (")?.trim().orEmpty()
    }
}

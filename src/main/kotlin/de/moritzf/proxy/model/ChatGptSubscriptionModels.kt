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

    private val LOW_TO_ULTRA = listOf("low", "medium", "high", "xhigh", "max", "ultra")

    fun supportsAudioInput(model: String?): Boolean = baseName(model) == GPT_6_3_ASTRA

    // Use the bundled picker defaults, not the larger opt-in window or public API limits.
    fun maxInputTokens(model: String): Int =
        when (baseName(model)) {
            "gpt-6.2-sol",
            "gpt-6.1-sol",
            "gpt-6.1-terra" -> 500_000
            else -> 272_000
        }

    /** Persistent needs a client-managed turn, so it is only accepted on explicit requests. */
    fun reasoningEfforts(model: String): List<String>? =
        when (baseName(model)) {
            GPT_6_3_ASTRA,
            "gpt-6.2-sol",
            "gpt-6.2-astra" -> LOW_TO_ULTRA
            else -> null
        }

    // Codex 0.177.3 resolves Ultra to multi_agent_reasoning_effort, falling back to max.
    // The backend rejects literal "ultra" and "persistent". "disabled" still uses reasoning
    // tokens on Astra 6.3, so it must never be selected for "none" or by effort rounding.
    fun explicitModeEffort(model: String, effort: String): String? {
        val name = baseName(model)
        if (effort == "persistent" || effort == "disabled") {
            return if (name == GPT_6_3_ASTRA) "disabled" else null
        }
        if (effort != "ultra") return null
        return when (name) {
            GPT_6_3_ASTRA,
            "gpt-6.2-astra",
            "gpt-6.2-sol",
            "gpt-6.1-sol",
            "gpt-6.1-terra",
            "gpt-6-astra" -> "xhigh"
            "gpt-6-sol",
            "gpt-5.6-sol",
            "gpt-5.6-terra" -> "max"
            else -> null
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

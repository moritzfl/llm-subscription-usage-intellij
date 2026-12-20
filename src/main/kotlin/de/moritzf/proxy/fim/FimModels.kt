package de.moritzf.proxy.fim

import de.moritzf.proxy.model.KnownReasoningLevels
import de.moritzf.proxy.model.ReasoningEffort
import de.moritzf.proxy.subscription.SubscriptionModelCatalog
import de.moritzf.proxy.subscription.SubscriptionProxyModel
import de.moritzf.proxy.subscription.SubscriptionProxyRoute

object FimModels {
    fun resolve(catalog: SubscriptionModelCatalog, selectedId: String): SubscriptionProxyModel? =
        catalog.resolve(selectedId, SubscriptionProxyRoute.CHAT_COMPLETIONS)
            ?: catalog.resolve(selectedId, SubscriptionProxyRoute.RESPONSES)
            ?: catalog.resolve(selectedId, SubscriptionProxyRoute.COMPLETIONS)
            ?: catalog.resolve(selectedId, SubscriptionProxyRoute.FIM_COMPLETIONS)

    fun isEligible(model: SubscriptionProxyModel): Boolean {
        return model.supportedRoutes.any { route ->
            route == SubscriptionProxyRoute.CHAT_COMPLETIONS ||
                route == SubscriptionProxyRoute.RESPONSES ||
                route == SubscriptionProxyRoute.COMPLETIONS ||
                route == SubscriptionProxyRoute.FIM_COMPLETIONS
        }
    }

    fun isNativeFimId(model: SubscriptionProxyModel): Boolean {
        return SubscriptionProxyRoute.COMPLETIONS in model.supportedRoutes ||
            SubscriptionProxyRoute.FIM_COMPLETIONS in model.supportedRoutes
    }

    fun isNativeFimId(id: String): Boolean {
        val n = id.trim().lowercase()
        if (n.isEmpty()) return false
        if (NON_FIM_MARKERS.any { it in n }) return false
        return "fim" in n || "codestral" in n
    }

    fun supportsPriorityTier(model: SubscriptionProxyModel): Boolean {
        return supportsPriorityTier(model.localId, model.providerId)
    }

    fun supportsPriorityTier(localId: String, providerId: String = ""): Boolean {
        val provider = providerId.trim().lowercase()
        if (provider == "supergrok" || provider == "openai") return true
        val id = localId.trim().lowercase()
        return id.startsWith("sg-") || id.startsWith("oa-")
    }

    fun fimReasoningEffort(model: SubscriptionProxyModel): String? {
        return fimReasoningEffort(
            model.localId,
            model.upstreamId,
            model.providerId,
            model.reasoningEfforts,
        )
    }

    /**
     * Inline completions must not spend the token budget on thinking, so each model gets the least
     * reasoning it accepts. The ChatGPT Codex backend has its own floor: `none` only where it was
     * probed, `low` everywhere else.
     */
    fun fimReasoningEffort(
        localId: String,
        upstreamId: String = "",
        providerId: String = "",
        levels: List<String>? = null,
    ): String? {
        val blob = "$localId $upstreamId".lowercase()
        if ("non-reasoning" in blob || "nonreasoning" in blob) return null
        // DeepSeek V4 thinks by default and spends the FIM token cap before any insert.
        // Ollama accepts reasoning_effort=none and returns the insert with no reasoning.
        if ((providerId == "ollama" || localId.startsWith("ol-")) && isDeepSeekReasoning(blob))
            return "none"
        if (isCodexBackend(localId, providerId)) {
            // ChatGPT Codex backend accepts none on gpt-6-sol and gpt-6-luna (0 reasoning tokens).
            // gpt-6-astra rejects none. models.json still lists low as the picker floor.
            return if (acceptsNoReasoning(blob)) "none" else "low"
        }
        // SuperGrok's floor was probed as low; other providers take the model's own minimum.
        if (supportsPriorityTier(localId, providerId)) return "low"
        val known =
            levels
                ?: (upstreamId.ifBlank { localId }).let { KnownReasoningLevels.forModel(it) }
                ?: return null
        return ReasoningEffort.lowest(known)
    }

    private fun isCodexBackend(localId: String, providerId: String): Boolean =
        providerId.trim().lowercase() == "openai" || localId.trim().lowercase().startsWith("oa-")

    private fun isDeepSeekReasoning(blob: String): Boolean {
        return blob.contains("deepseek-v4") || blob.contains("deepseek-flash")
    }

    private fun acceptsNoReasoning(blob: String): Boolean {
        return blob.split(Regex("\\s+")).any { id ->
            val bare = id.substringAfterLast('/').substringBefore('(').trim().removePrefix("oa-")
            bare == "gpt-6.1-sol" ||
                bare.startsWith("gpt-6.1-sol-") ||
                bare == "gpt-6-sol" ||
                bare.startsWith("gpt-6-sol-") ||
                bare == "gpt-6-luna" ||
                bare.startsWith("gpt-6-luna-")
        }
    }

    private val NON_FIM_MARKERS =
        listOf(
            "embed",
            "ocr",
            "moderation",
            "tts",
            "transcribe",
            "voxtral",
            "imagine",
        )
}

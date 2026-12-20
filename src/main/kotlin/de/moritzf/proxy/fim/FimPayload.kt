package de.moritzf.proxy.fim

import de.moritzf.proxy.util.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** Provider wire format shared by the external endpoint, editor and model preview. */
internal object FimPayload {
    const val DEFAULT_TEMPERATURE = 0.1
    const val MAX_TEMPERATURE = 0.2

    fun nativeBody(
        modelId: String,
        request: CompletionsRequest,
        fim: FimContext,
        maxTokens: Int,
    ): JsonObject = buildJsonObject {
        put("model", modelId)
        put("prompt", fim.prefix)
        put("stream", request.stream)
        put("max_tokens", maxTokens)
        if (fim.suffix.isNotEmpty()) put("suffix", fim.suffix)
        request.temperature?.let { put("temperature", it.coerceIn(0.0, MAX_TEMPERATURE)) }
        put("stop", stops(request, fim))
    }

    fun chatBody(
        modelId: String,
        request: CompletionsRequest,
        fim: FimContext,
        maxTokens: Int,
        temperature: Double = DEFAULT_TEMPERATURE,
        priorityTier: Boolean = false,
        reasoningEffort: String? = null,
    ): JsonObject = buildJsonObject {
        put("model", modelId)
        put("stream", request.stream)
        put("temperature", temperature)
        put("max_tokens", maxTokens)
        if (!reasoningEffort.isNullOrBlank()) put("reasoning_effort", reasoningEffort)
        if (!fim.isCommitMessage) put("prompt_cache_key", ChatFimPromptBuilder.PROMPT_CACHE_KEY)
        if (priorityTier) put("service_tier", CompletionsConfig.SERVICE_TIER_PRIORITY)
        put(
            "messages",
            buildJsonArray {
                add(
                    buildJsonObject {
                        put("role", "system")
                        put("content", ChatFimPromptBuilder.systemPrompt(fim))
                    },
                )
                add(
                    buildJsonObject {
                        put("role", "user")
                        put("content", ChatFimPromptBuilder.userPrompt(fim))
                    },
                )
            },
        )
        put("stop", stops(request, fim))
    }

    private fun stops(request: CompletionsRequest, fim: FimContext) =
        JsonArray(
            CompletionSanitizer.effectiveStops(fim.prefix, request.stop, fim.languageHint)
                .map(::JsonPrimitive),
        )

    /** Strict OpenAI-compatible servers may reject extra cache parameters and >4 stop strings. */
    fun compatible(body: JsonObject): JsonObject {
        val params = body.toMutableMap()
        params.remove("prompt_cache_key")
        (params["stop"] as? JsonArray)?.let { params["stop"] = JsonArray(it.take(4)) }
        return JsonObject(params)
    }

    fun chatMessageContent(raw: String) = choiceContent(raw, "message").orEmpty()

    fun chatDeltaContent(data: String) = choiceContent(data, "delta")

    private fun choiceContent(raw: String, field: String): String? {
        val root =
            try {
                Json.INSTANCE.parseToJsonElement(raw) as? JsonObject
            } catch (_: IllegalArgumentException) {
                null
            } ?: return null
        val choice = (root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return null
        val content = (choice[field] as? JsonObject)?.get("content") ?: choice["text"]
        return (content as? JsonPrimitive)?.contentOrNull
    }
}

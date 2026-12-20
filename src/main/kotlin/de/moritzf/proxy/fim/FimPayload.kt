package de.moritzf.proxy.fim

import de.moritzf.proxy.util.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** Provider wire format shared by the editor and model preview. */
internal object FimPayload {
    fun nativeBody(
        modelId: String,
        fim: FimContext,
        maxTokens: Int,
        stream: Boolean,
        stops: List<String> = emptyList(),
    ): JsonObject = buildJsonObject {
        put("model", modelId)
        put("prompt", fim.prefix)
        put("stream", stream)
        put("max_tokens", maxTokens)
        if (fim.suffix.isNotEmpty()) put("suffix", fim.suffix)
        put("stop", effectiveStops(stops, fim))
    }

    fun chatBody(
        modelId: String,
        fim: FimContext,
        maxTokens: Int,
        stream: Boolean,
        stops: List<String> = emptyList(),
        priorityTier: Boolean = false,
        reasoningEffort: String? = null,
    ): JsonObject = buildJsonObject {
        put("model", modelId)
        put("stream", stream)
        put("temperature", 0.1)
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
        put("stop", effectiveStops(stops, fim))
    }

    private fun effectiveStops(stops: List<String>, fim: FimContext) =
        JsonArray(
            CompletionSanitizer.effectiveStops(fim.prefix, stops, fim.languageHint)
                .map(::JsonPrimitive),
        )

    fun stopSequences(body: JsonObject): List<String> =
        when (val stop = body["stop"]) {
            is JsonPrimitive -> listOfNotNull(stop.contentOrNull?.takeIf { it.isNotEmpty() })
            is JsonArray ->
                stop.mapNotNull {
                    (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotEmpty)
                }
            else -> emptyList()
        }

    /** Strict OpenAI-compatible servers may reject extra cache parameters and >4 stop strings. */
    fun compatible(body: JsonObject): JsonObject {
        val params = body.toMutableMap()
        params.remove("prompt_cache_key")
        (params["stop"] as? JsonArray)?.let { params["stop"] = JsonArray(it.take(4)) }
        return JsonObject(params)
    }

    fun chatMessageContent(raw: String) = choiceContent(raw, "message").orEmpty()

    fun chatDeltaContent(data: String) = choiceContent(data, "delta")

    fun textCompletionJson(
        id: String,
        created: Long,
        model: String,
        text: String,
        finishReason: String = "stop",
    ): JsonObject = buildJsonObject {
        put("id", id)
        put("object", "text_completion")
        put("created", created)
        put("model", model)
        put(
            "choices",
            buildJsonArray {
                add(
                    buildJsonObject {
                        put("text", text)
                        put("index", 0)
                        put("finish_reason", finishReason)
                    },
                )
            },
        )
        put(
            "usage",
            buildJsonObject {
                put("prompt_tokens", 0)
                put("completion_tokens", 0)
                put("total_tokens", 0)
            },
        )
    }

    fun textCompletionChunk(
        id: String,
        created: Long,
        model: String,
        text: String,
        finishReason: String?,
    ): JsonObject = buildJsonObject {
        put("id", id)
        put("object", "text_completion")
        put("created", created)
        put("model", model)
        put(
            "choices",
            buildJsonArray {
                add(
                    buildJsonObject {
                        put("index", 0)
                        put("text", text)
                        if (finishReason == null) put("finish_reason", JsonNull)
                        else put("finish_reason", finishReason)
                    },
                )
            },
        )
    }

    private fun choiceContent(raw: String, field: String): String? {
        val root =
            try {
                Json.INSTANCE.parseToJsonElement(raw) as? JsonObject
            } catch (_: IllegalArgumentException) {
                null
            } ?: return null
        val choice = (root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
        val content =
            (choice?.get(field) as? JsonObject)?.get("content")
                ?: choice?.get("text")
                ?: (choice?.get("message") as? JsonObject)?.get("content")
        // Direct native calls may return OpenAI text, a chat-shaped message, or Ollama's response.
        return (content as? JsonPrimitive)?.contentOrNull
            ?: (root["response"] as? JsonPrimitive)?.contentOrNull
    }
}

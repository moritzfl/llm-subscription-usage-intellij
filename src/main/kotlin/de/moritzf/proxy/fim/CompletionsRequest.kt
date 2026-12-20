package de.moritzf.proxy.fim

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

data class CompletionsRequest(
    val model: String,
    val prompt: String,
    val suffix: String? = null,
    val stream: Boolean = false,
    val maxTokens: Int? = null,
    val temperature: Double? = null,
    val stop: List<String> = emptyList(),
    val echo: Boolean = false,
) {
    companion object {
        fun parse(body: JsonObject): CompletionsRequest {
            fun value(key: String) = body[key] as? JsonPrimitive
            fun text(key: String) = value(key)?.takeIf { it.isString }?.content
            fun positive(key: String) = value(key)?.intOrNull?.takeIf { it > 0 }
            val maxTokens = positive("max_tokens") ?: positive("max_completion_tokens")
            return CompletionsRequest(
                model = text("model").orEmpty().trim(),
                prompt = promptText(body),
                suffix = text("suffix"),
                stream = value("stream")?.content == "true",
                maxTokens = maxTokens,
                temperature = value("temperature")?.doubleOrNull,
                stop = stopSequences(body),
                echo = value("echo")?.content == "true",
            )
        }

        private fun promptText(body: JsonObject): String {
            val prompt = body["prompt"] ?: return ""
            if (prompt is JsonPrimitive) return prompt.contentOrNull.orEmpty()
            if (prompt is JsonArray) {
                return prompt.joinToString("") { element ->
                    (element as? JsonPrimitive)?.contentOrNull.orEmpty()
                }
            }
            return ""
        }

        internal fun stopSequences(body: JsonObject): List<String> {
            val stop = body["stop"] ?: return emptyList()
            if (stop is JsonPrimitive) {
                return stop.contentOrNull?.takeIf { it.isNotEmpty() }?.let { listOf(it) }.orEmpty()
            }
            if (stop is JsonArray) {
                return stop.mapNotNull { element ->
                    (element as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }
                }
            }
            return emptyList()
        }
    }
}

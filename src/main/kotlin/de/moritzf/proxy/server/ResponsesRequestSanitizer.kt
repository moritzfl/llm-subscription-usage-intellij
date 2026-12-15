package de.moritzf.proxy.server

import de.moritzf.proxy.media.OpenAiMedia
import de.moritzf.proxy.model.ChatGptSubscriptionModels
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** Codex uses a flat audio_url or file_id instead of the SDK's nested input_audio. */
internal fun codexAudioPart(part: JsonElement): JsonElement {
    if (part !is JsonObject || part.stringPath("type") != "input_audio") return part
    val audio = part["input_audio"] as? JsonObject ?: return part
    val data = audio.stringPathOrNull("data") ?: return part
    val format = audio.stringPath("format")
    if (format != "wav" && format != "mp3") return part
    val url = "data:${OpenAiMedia.speechContentType(format)};base64,$data"
    return JsonObject(part - "input_audio" + ("audio_url" to JsonPrimitive(url)))
}

class ResponsesRequestSanitizer {
    fun sanitize(body: MutableJsonObject, defaultStore: Boolean): MutableJsonObject {
        val sanitized = body.deepCopy()
        val store =
            if (sanitized.get("store") != null) {
                (sanitized.get("store") as? JsonPrimitive)?.booleanOrNull ?: false
            } else {
                defaultStore
            }
        val supportsAudio =
            ChatGptSubscriptionModels.supportsAudioInput(sanitized.get("model").textOrNull)
        if (store && !supportsAudio) {
            return sanitized
        }
        val input = sanitized.get("input")
        if (input !is JsonArray) {
            return sanitized
        }
        val validCallIds = if (store) emptySet() else collectCallIds(input)
        val sanitizedInput = createArrayNode()
        for (original in input) {
            val item = if (supportsAudio) normalizeAudio(original) else original
            if (store || item !is JsonObject) {
                sanitizedInput.add(item)
                continue
            }
            val type = item.stringPath("type", "")
            if (type == "item_reference") {
                continue
            }
            val copy = MutableJsonObject(item)
            copy.remove("id")
            if (
                isToolOutput(type) &&
                    !validCallIds.contains(copy.get("call_id").textOrNull.orEmpty())
            ) {
                sanitizedInput.add(toAssistantMessage(copy))
            } else {
                sanitizedInput.add(copy)
            }
        }
        sanitized.set("input", sanitizedInput)
        return sanitized
    }

    private fun normalizeAudio(item: JsonElement): JsonElement {
        if (item !is JsonObject) return item
        val content = item["content"] as? JsonArray ?: return item
        if (content.none { it.stringPath("type") == "input_audio" }) return item
        return JsonObject(item + ("content" to JsonArray(content.map(::codexAudioPart))))
    }

    private fun collectCallIds(input: JsonArray): Set<String> {
        val callIds = mutableSetOf<String>()
        for (item in input) {
            val itemObject = item as? JsonObject ?: continue
            val type = itemObject.stringPath("type", "")
            if (isToolCall(type)) {
                val callId = itemObject.stringPath("call_id", "")
                if (callId.isNotBlank()) {
                    callIds += callId
                }
            }
        }
        return callIds
    }

    private fun toAssistantMessage(outputItem: MutableJsonObject): MutableJsonObject {
        val callId = outputItem.get("call_id").textOrNull.orEmpty()
        var output = extractOutputText(outputItem)
        val truncated = output.length > MAX_CONVERTED_OUTPUT_CHARS
        if (truncated) {
            output = output.substring(0, MAX_CONVERTED_OUTPUT_CHARS)
        }
        val message = createObjectNode()
        message.put("type", "message")
        message.put("role", "assistant")
        val suffix = if (truncated) "\n[truncated]" else ""
        message.put("content", "[Previous read result; call_id=$callId]: $output$suffix")
        return message
    }

    private fun extractOutputText(outputItem: MutableJsonObject): String {
        val output = outputItem.get("output")
        if (output != null && output !is JsonNull) {
            return nodeToText(output)
        }
        val content = outputItem.get("content")
        if (content != null && content !is JsonNull) {
            return nodeToText(content)
        }
        return buildString {
            appendField(this, outputItem, "stdout")
            appendField(this, outputItem, "stderr")
        }
    }

    private fun appendField(target: StringBuilder, node: MutableJsonObject, fieldName: String) {
        val value = (node.get(fieldName) as? JsonPrimitive)?.content.orEmpty()
        if (value.isEmpty()) {
            return
        }
        if (target.isNotEmpty()) {
            target.append('\n')
        }
        target.append(value)
    }

    private fun nodeToText(node: JsonElement): String {
        if (node.isTextual()) {
            return node.text
        }
        return try {
            JsonHelper.encodeToString(node)
        } catch (_: Exception) {
            node.text
        }
    }

    companion object {
        private const val MAX_CONVERTED_OUTPUT_CHARS = 16 * 1024

        private fun isToolCall(type: String): Boolean {
            return type == "function_call" ||
                type == "custom_tool_call" ||
                type == "local_shell_call"
        }

        private fun isToolOutput(type: String): Boolean {
            return type == "function_call_output" ||
                type == "custom_tool_call_output" ||
                type == "local_shell_call_output"
        }
    }
}

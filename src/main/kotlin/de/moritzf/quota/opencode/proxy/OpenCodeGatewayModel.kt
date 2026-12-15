package de.moritzf.quota.opencode.proxy

import de.moritzf.quota.shared.JsonSupport
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * Public inference lists can fall back to IDs only: https://opencode.ai/docs/console/api/models/
 */
@Serializable
internal data class OpenCodeGatewayModel(
    val id: String,
    val type: String? = null,
    @SerialName("recommended_api") val recommendedApi: String? = null,
    val api: JsonObject? = null,
    val modalities: Modalities? = null,
    val capabilities: Capabilities? = null,
    val limit: ConsoleLimit? = null,
) {
    @Serializable data class Modalities(val input: List<String>? = null)

    @Serializable
    data class Capabilities(val tools: Tools? = null, val reasoning: Reasoning? = null)

    @Serializable data class Tools(val supported: Boolean? = null)

    @Serializable
    data class Reasoning(
        val supported: Boolean? = null,
        val toggle: Boolean? = null,
        val effort: List<String>? = null,
    )

    fun efforts(messages: Boolean): List<String>? {
        val reasoning = capabilities?.reasoning ?: return null
        if (reasoning.supported == false) return emptyList()
        val levels = reasoning.effort ?: return null
        // On Messages the bridge can also turn off Qwen/MiniMax with a separate thinking switch.
        return if (
            messages &&
                reasoning.toggle == true &&
                (id.startsWith("qwen") || id.startsWith("minimax"))
        )
            (listOf("none") + levels).distinct()
        else levels
    }

    companion object {
        fun parse(body: String): Map<String, OpenCodeGatewayModel> {
            val data = (JsonSupport.json.parseToJsonElement(body) as? JsonObject)?.get("data")
            return JsonSupport.decodeListItemsLeniently(data, serializer())
                .filter { it.id.isNotBlank() }
                .associateBy { it.id }
        }
    }
}

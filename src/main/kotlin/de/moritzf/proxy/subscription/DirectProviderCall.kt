package de.moritzf.proxy.subscription

import de.moritzf.proxy.server.BufferedProxyCall
import de.moritzf.proxy.server.JsonHelper
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

internal data class ProviderResponse(val status: Int, val body: String, val streamed: Boolean)

/** Reuse the provider's auth, routing and response adapters without starting an HTTP server. */
internal suspend fun SubscriptionProxyProvider.callDirect(
    request: SubscriptionProxyRequest,
    onEvent: ((String) -> Unit)?,
): ProviderResponse {
    val response = BufferedProxyCall(request.route.normalizedPath, onEvent)
    try {
        handle(response, request)
    } finally {
        // JDK HttpClient can wrap interruption of a streaming read in an IOException.
        currentCoroutineContext().ensureActive()
    }
    val status = response.responseStatus()
    val body = response.body
    val streamed = response.contentType?.contains("text/event-stream", true) == true
    val json =
        response.contentType?.substringBefore(';')?.trim()?.let {
            it.equals("application/json", true) || it.endsWith("+json", true)
        } == true && JsonHelper.parseToJsonElementOrNull(body) is JsonObject
    val nativeStream =
        status in 200..299 &&
            !streamed &&
            json &&
            body.isNotBlank() &&
            (request.route == SubscriptionProxyRoute.COMPLETIONS ||
                request.route == SubscriptionProxyRoute.FIM_COMPLETIONS) &&
            (request.body["stream"] as? JsonPrimitive)?.booleanOrNull == true
    if (nativeStream) {
        // Native upstreams can answer a streaming editor request with one JSON document. Adapt
        // only this in-process call; the local server exposes no native FIM routes.
        if (onEvent == null) {
            return ProviderResponse(status, "data: $body\n\ndata: [DONE]\n\n", true)
        }
        onEvent(body)
        onEvent("[DONE]")
        return ProviderResponse(status, "", true)
    }
    return ProviderResponse(status, body, streamed)
}

package de.moritzf.proxy.subscription

import de.moritzf.proxy.server.BufferedProxyCall
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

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
    return ProviderResponse(
        response.responseStatus(),
        response.body,
        response.contentType?.contains("text/event-stream", true) == true,
    )
}

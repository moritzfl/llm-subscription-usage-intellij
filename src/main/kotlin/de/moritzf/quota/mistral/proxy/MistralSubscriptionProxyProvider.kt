package de.moritzf.quota.mistral.proxy

import de.moritzf.proxy.fim.FimModels
import de.moritzf.proxy.media.OpenAiMedia
import de.moritzf.proxy.subscription.OpenAiCompatibleApiKeySubscriptionProxyProvider
import de.moritzf.proxy.subscription.SubscriptionProxyProvider
import de.moritzf.proxy.subscription.SubscriptionProxyRequest
import de.moritzf.proxy.subscription.SubscriptionProxyRoute
import java.net.URI
import java.net.http.HttpClient
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class MistralSubscriptionProxyProvider(
    apiKeyProvider: () -> String?,
    httpClient: HttpClient = HttpClient.newHttpClient(),
    upstreamBaseUri: URI = DEFAULT_UPSTREAM_BASE_URI,
    fullRequestLogging: Boolean = false,
    requestLogDir: String = DEFAULT_REQUEST_LOG_DIR,
) : SubscriptionProxyProvider {
    private val delegate =
        OpenAiCompatibleApiKeySubscriptionProxyProvider(
            id = ID,
            displayName = DISPLAY_NAME,
            litellmProvider = LITELLM_PROVIDER,
            baseUri = upstreamBaseUri,
            apiKeyProvider = apiKeyProvider,
            localIdPrefix = PREFIX,
            nativeCompletionsRoute = SubscriptionProxyRoute.FIM_COMPLETIONS,
            includeModel = OpenAiMedia::isChatDiscoveryId,
            extraRoutesForModel = { id ->
                if (FimModels.isNativeFimId(id)) setOf(SubscriptionProxyRoute.FIM_COMPLETIONS)
                else emptySet()
            },
            // reasoning_effort reaches only models whose catalog entry reports reasoning; see
            // MistralThinking for the levels and the chunked answers those models return.
            modelTransformer = { model ->
                model.copy(
                    reasoningEfforts =
                        MistralThinking.reasoningEfforts(model.id, model.supportsReasoning),
                )
            },
            requestBodyTransformer = { request, body ->
                when (request.route) {
                    SubscriptionProxyRoute.COMPLETIONS,
                    SubscriptionProxyRoute.FIM_COMPLETIONS ->
                        buildJsonObject {
                            body.forEach { (key, value) -> if (key != "stream") put(key, value) }
                            put("stream", false)
                        }
                    SubscriptionProxyRoute.CHAT_COMPLETIONS ->
                        MistralThinking.requestBody(
                            body,
                            request.model.reasoningEfforts?.isNotEmpty() == true,
                        )
                    else -> body
                }
            },
            jsonResponseTransformer = { request, raw ->
                if (request.route == SubscriptionProxyRoute.CHAT_COMPLETIONS)
                    MistralThinking.chatResponse(raw)
                else raw
            },
            sseDataTransformer = { request, data ->
                if (request.route == SubscriptionProxyRoute.CHAT_COMPLETIONS) {
                    MistralThinking.chatStreamData(data)
                } else {
                    data
                }
            },
            httpClient = httpClient,
            fullRequestLogging = fullRequestLogging,
            requestLogDir = requestLogDir,
        )

    override val id: String = ID
    override val displayName: String = DISPLAY_NAME

    override fun isConfigured(): Boolean = delegate.isConfigured()

    override fun models() = delegate.models()

    override fun fallbackModel(localId: String, route: SubscriptionProxyRoute) =
        delegate.fallbackModel(localId, route)

    override suspend fun handle(
        ctx: de.moritzf.proxy.server.ProxyCall,
        request: SubscriptionProxyRequest,
    ) {
        delegate.handle(ctx, request)
    }

    companion object {
        const val ID = "mistral"
        const val PREFIX = "mi-"
        private const val DISPLAY_NAME = "Mistral"
        private const val LITELLM_PROVIDER = "mistral"
        val DEFAULT_UPSTREAM_BASE_URI: URI = URI.create("https://api.mistral.ai/v1")
        private val DEFAULT_REQUEST_LOG_DIR =
            System.getProperty("java.io.tmpdir") +
                "/openai-usage-quota-intellij/subscription-proxy-mistral-requests"
    }
}

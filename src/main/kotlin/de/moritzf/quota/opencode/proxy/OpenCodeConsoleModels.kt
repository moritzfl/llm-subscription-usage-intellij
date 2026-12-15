package de.moritzf.quota.opencode.proxy

import de.moritzf.proxy.subscription.SubscriptionProxyModel
import de.moritzf.proxy.subscription.SubscriptionProxyRoute
import de.moritzf.quota.shared.JsonSupport
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicReference
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** Only the Console fields needed to route models; credentials come from the active OAuth login. */
@Serializable internal data class OpenCodeConsoleConfig(val providers: Map<String, ConsoleProvider>)

@Serializable
internal data class ConsoleProvider(
    @SerialName("package") val packageName: String? = null,
    val settings: ConsoleSettings? = null,
    val headers: Map<String, String> = emptyMap(),
    val body: JsonObject = JsonObject(emptyMap()),
    val models: Map<String, ConsoleModel> = emptyMap(),
)

@Serializable internal data class ConsoleSettings(val baseURL: String? = null)

@Serializable
internal data class ConsoleModel(
    val modelID: String? = null,
    val type: String? = null,
    @SerialName("package") val packageName: String? = null,
    val settings: ConsoleSettings? = null,
    val headers: Map<String, String> = emptyMap(),
    val body: JsonObject = JsonObject(emptyMap()),
    val disabled: Boolean = false,
    val capabilities: ConsoleCapabilities? = null,
    val limit: ConsoleLimit? = null,
)

@Serializable
internal data class ConsoleCapabilities(
    val tools: Boolean? = null,
    val input: List<String> = emptyList(),
)

@Serializable
internal data class ConsoleLimit(
    val context: Int? = null,
    val input: Int? = null,
    val output: Int? = null,
)

internal enum class OpenCodePool {
    GO,
    ZEN,
}

internal data class OpenCodePools(
    val go: Map<String, OpenCodeGatewayModel> = emptyMap(),
    val zen: Map<String, OpenCodeGatewayModel> = emptyMap(),
) {
    operator fun get(pool: OpenCodePool) = if (pool == OpenCodePool.GO) go else zen
}

internal data class OpenCodeConsoleModel(
    val model: SubscriptionProxyModel,
    val nativeRoute: SubscriptionProxyRoute,
    val baseUri: URI,
    val headers: Map<String, String>,
    val body: JsonObject,
    val google: Boolean = false,
) {
    val targetUri: URI
        get() = URI.create(baseUri.toString().trimEnd('/') + nativeRoute.normalizedPath)

    companion object {
        fun documentModelIds(models: List<OpenCodeConsoleModel>): List<String> =
            de.moritzf.quota.shared.DocumentModelChoices.pdfOrAll(
                // Native document/vision paths post OpenAI/Anthropic payloads directly; Gemini is
                // proxy-only.
                models.filterNot { it.google }.map { it.model.upstreamId },
                models
                    .filter { !it.google && it.model.supportsPdfInput == true }
                    .map { it.model.upstreamId }
                    .toSet(),
                models
                    .filter { !it.google && it.model.supportsPdfInput != null }
                    .map { it.model.upstreamId }
                    .toSet(),
            )

        /** Only models the console lists with image input; unknown stays out, vision is opt-in. */
        fun visionModelIds(models: List<OpenCodeConsoleModel>): List<String> =
            models
                .filterNot { it.google }
                .filter { it.model.supportsVision == true }
                .map { it.model.upstreamId }

        const val GO_MODELS_URL = "https://opencode.ai/inference/go/v1/models"
        const val ZEN_MODELS_URL = "https://opencode.ai/inference/v1/models"

        /** Keep the last usable catalogs while a gateway request fails or times out. */
        private val lastPools = AtomicReference<OpenCodePools?>(null)

        private val GOOGLE_PACKAGES =
            setOf(
                "aisdk:@ai-sdk/google",
                "@opencode/ai/providers/google",
            )

        fun parse(
            body: String,
            pools: OpenCodePools = OpenCodePools(),
        ): List<OpenCodeConsoleModel> {
            val providers = JsonSupport.json.decodeFromString<OpenCodeConsoleConfig>(body).providers
            // Console Zen is provider "opencode" (/inference/…). Go is "opencode-go"
            // (/inference/go/…).
            // Do not invent the other pool's URL when that provider is already in the config.
            val configured =
                providers.mapNotNull { (id, provider) -> poolForProvider(id, provider) }.toSet()
            val disabled = disabledModels(providers)
            val parsed = providers.flatMap { (providerId, provider) ->
                provider.models.mapNotNull { (id, model) ->
                    runCatching { toModel(providerId, provider, id, model, pools) }.getOrNull()
                }
            }
            // The Console config is an overlay: it carries only overrides and disabled
            // entries. The gateway /models lists are the actual pool catalogs.
            val present = parsed.map { it.model.localId }.toSet()
            val presentUpstream =
                parsed
                    .mapNotNull { model ->
                        poolOfLocalId(model.model.localId)?.let { it to model.model.upstreamId }
                    }
                    .groupBy({ it.first }, { it.second })
                    .mapValues { (_, ids) -> ids.toSet() }
            val synthesized = configured.flatMap { pool ->
                val provider =
                    providers.entries
                        .firstOrNull { (id, value) -> poolForProvider(id, value) == pool }
                        ?.value ?: ConsoleProvider()
                val upstreamIds = presentUpstream[pool].orEmpty()
                val disabledIds = disabled[pool].orEmpty()
                pools[pool].mapNotNull { (id, gateway) ->
                    val localId = localId(pool, id)
                    // Never re-create an override that was skipped (disabled, non-chat, or
                    // invalid).
                    if (
                        localId in present ||
                            id in disabledIds ||
                            id in upstreamIds ||
                            id in provider.models
                    )
                        return@mapNotNull null
                    synthesized(pool, gateway, provider)
                }
            }
            return withPoolTwins(parsed + synthesized, pools, configured)
        }

        fun fetchPools(httpClient: HttpClient = HttpClient.newHttpClient()): OpenCodePools {
            val go = fetchCatalog(httpClient, GO_MODELS_URL)
            val zen = fetchCatalog(httpClient, ZEN_MODELS_URL)
            val previous = lastPools.get()
            val merged =
                OpenCodePools(
                    go = go.ifEmpty { previous?.go.orEmpty() },
                    zen = zen.ifEmpty { previous?.zen.orEmpty() },
                )
            if (merged.go.isNotEmpty() || merged.zen.isNotEmpty()) lastPools.set(merged)
            return merged
        }

        internal fun poolOf(uri: URI): OpenCodePool? {
            val path = uri.path.trimEnd('/')
            return when {
                isGoPath(path) -> OpenCodePool.GO
                isZenPath(path) -> OpenCodePool.ZEN
                else -> null
            }
        }

        private fun providerPool(providerId: String): OpenCodePool? =
            when (providerId) {
                "opencode-go" -> OpenCodePool.GO
                "opencode" -> OpenCodePool.ZEN
                else -> null
            }

        /** Disabled entries may use an alias key; collect both the catalog id and upstream id. */
        private fun disabledModels(
            providers: Map<String, ConsoleProvider>,
        ): Map<OpenCodePool, Set<String>> {
            val disabled = mutableMapOf<OpenCodePool, MutableSet<String>>()
            providers.forEach { (providerId, provider) ->
                val pool = poolForProvider(providerId, provider) ?: return@forEach
                provider.models.forEach { (id, model) ->
                    if (!model.disabled) return@forEach
                    val ids = disabled.getOrPut(pool) { mutableSetOf() }
                    ids += id
                    model.modelID?.let(ids::add)
                }
            }
            return disabled
        }

        private fun poolForProvider(
            providerId: String,
            provider: ConsoleProvider,
        ): OpenCodePool? =
            providerPool(providerId)
                ?: provider.settings?.baseURL?.let {
                    runCatching { poolOf(URI.create(it)) }.getOrNull()
                }

        private fun poolFor(providerId: String, uri: URI): OpenCodePool? =
            poolOf(uri) ?: providerPool(providerId)

        /** Protocol the gateway speaks for a model, independent of our local proxy route. */
        private data class WireRoute(
            val route: SubscriptionProxyRoute,
            val google: Boolean = false,
        )

        /** The Console still serves `/zen/…` base URLs next to `/inference/…`; both name a pool. */
        private val POOL_ROOTS = listOf("/inference", "/zen")

        private fun isGoPath(path: String): Boolean = POOL_ROOTS.any {
            path.contains("$it/go/") || path.endsWith("$it/go")
        }

        private fun isZenPath(path: String): Boolean =
            !isGoPath(path) && POOL_ROOTS.any { path.contains("$it/") || path.endsWith(it) }

        internal fun localId(pool: OpenCodePool?, modelId: String): String =
            when (pool) {
                OpenCodePool.GO -> "oc-go-$modelId"
                OpenCodePool.ZEN -> "oc-zen-$modelId"
                null -> "oc-$modelId"
            }

        private fun poolOfLocalId(localId: String): OpenCodePool? =
            when {
                localId.startsWith(OpenCodeZenSubscriptionProxyProvider.GO_PREFIX) ->
                    OpenCodePool.GO
                localId.startsWith(OpenCodeZenSubscriptionProxyProvider.ZEN_PREFIX) ->
                    OpenCodePool.ZEN
                else -> null
            }

        internal fun rewritePoolBase(uri: URI, target: OpenCodePool): URI? {
            val raw = uri.toString().trimEnd('/')
            val path = uri.path.trimEnd('/')
            val root =
                POOL_ROOTS.firstOrNull { raw.contains("$it/") || raw.endsWith(it) } ?: return null
            val rewritten =
                when (target) {
                    OpenCodePool.GO ->
                        if (isGoPath(path) || !raw.contains("$root/")) return null
                        else raw.replaceFirst("$root/", "$root/go/")
                    OpenCodePool.ZEN ->
                        when {
                            raw.contains("$root/go/") -> raw.replaceFirst("$root/go/", "$root/")
                            raw.endsWith("$root/go") -> raw.removeSuffix("/go")
                            else -> return null
                        }
                }
            return runCatching { URI.create(rewritten) }.getOrNull()
        }

        private fun toModel(
            providerId: String,
            provider: ConsoleProvider,
            id: String,
            model: ConsoleModel,
            pools: OpenCodePools,
        ): OpenCodeConsoleModel? {
            if (model.disabled || (model.type != null && model.type != "chat")) return null
            val packageName = model.packageName ?: provider.packageName
            val upstreamId = model.modelID ?: id
            val explicitBase = model.settings?.baseURL ?: provider.settings?.baseURL
            val pool =
                explicitBase?.let {
                    runCatching { poolFor(providerId, URI.create(it)) }.getOrNull()
                } ?: providerPool(providerId) ?: return null
            val gateway = pools[pool][upstreamId] ?: pools[pool][id]
            val wireRoute = wireRoute(packageName, upstreamId, pool, gateway) ?: return null
            val uri = explicitBase?.let(::inferenceUri) ?: defaultBase(pool, wireRoute)
            return entry(id, upstreamId, model, provider, wireRoute, uri, pool, gateway)
        }

        /**
         * The Console config is sparse: it lists overrides and disabled models, while the gateways
         * serve the full pool catalog. Build the missing entries from the gateway list.
         */
        private fun synthesized(
            pool: OpenCodePool,
            gateway: OpenCodeGatewayModel,
            provider: ConsoleProvider,
            id: String = gateway.id,
            upstreamId: String = gateway.id,
            twinBase: URI? = null,
        ): OpenCodeConsoleModel? {
            val wireRoute = wireRoute(null, upstreamId, pool, gateway) ?: return null
            val base = defaultBase(pool, wireRoute)
            return entry(
                id,
                upstreamId,
                ConsoleModel(),
                provider,
                wireRoute,
                twinBase?.resolve(base.path) ?: base,
                pool,
                gateway,
            )
        }

        private fun inferenceUri(value: String): URI {
            val uri = URI.create(value)
            require(
                uri.scheme in setOf("https", "http") &&
                    uri.host != null &&
                    uri.userInfo == null &&
                    uri.query == null &&
                    uri.fragment == null,
            ) {
                "Invalid OpenCode inference URL"
            }
            return uri
        }

        /** Console overrides win. Infer a protocol from the ID only for sparse catalogs. */
        private fun wireRoute(
            packageName: String?,
            modelId: String,
            pool: OpenCodePool,
            gateway: OpenCodeGatewayModel?,
        ): WireRoute? {
            if (gateway?.type != null && gateway.type != "chat") return null
            when (packageName) {
                "@opencode/ai/providers/google/interactions" ->
                    if ("generate-content" !in gateway?.api.orEmpty()) return null
                in GOOGLE_PACKAGES ->
                    return WireRoute(SubscriptionProxyRoute.CHAT_COMPLETIONS, true)
                "aisdk:@ai-sdk/openai-compatible",
                "@opencode/ai/providers/mistral",
                "@opencode/ai/providers/openai-compatible" ->
                    return WireRoute(SubscriptionProxyRoute.CHAT_COMPLETIONS)
                "aisdk:@ai-sdk/openai",
                "@opencode/ai/providers/openai",
                "@opencode/ai/providers/openai/responses",
                "@opencode/ai/providers/openai-compatible/responses",
                "@opencode/ai/providers/openai-compatible-responses" ->
                    return WireRoute(SubscriptionProxyRoute.RESPONSES)
                "aisdk:@ai-sdk/anthropic",
                "@opencode/ai/providers/anthropic",
                "@opencode/ai/providers/anthropic-compatible" ->
                    return WireRoute(SubscriptionProxyRoute.ANTHROPIC_MESSAGES)
                null -> Unit
                else -> return null
            }
            val protocols = listOfNotNull(gateway?.recommendedApi) + gateway?.api.orEmpty().keys
            if (protocols.isNotEmpty()) {
                // Gemini recommends Interactions but also lists generateContent. Only use
                // protocols we implement, and construct URLs on the trusted pool origin.
                return protocols.firstNotNullOfOrNull {
                    when (it) {
                        "chat-completions" -> WireRoute(SubscriptionProxyRoute.CHAT_COMPLETIONS)
                        "responses" -> WireRoute(SubscriptionProxyRoute.RESPONSES)
                        "messages" -> WireRoute(SubscriptionProxyRoute.ANTHROPIC_MESSAGES)
                        "generate-content" ->
                            WireRoute(SubscriptionProxyRoute.CHAT_COMPLETIONS, true)
                        else -> null
                    }
                }
            }
            return when {
                modelId.startsWith("gpt-") -> WireRoute(SubscriptionProxyRoute.RESPONSES)
                modelId.startsWith("claude-") ->
                    WireRoute(SubscriptionProxyRoute.ANTHROPIC_MESSAGES)
                modelId.startsWith("grok-") -> WireRoute(SubscriptionProxyRoute.RESPONSES)
                modelId.startsWith("muse-") || modelId.startsWith("subq-savant-") ->
                    WireRoute(SubscriptionProxyRoute.RESPONSES)
                // Console serves qwen3.8-max as Chat Completions, Go as Anthropic Messages.
                modelId == "qwen3.8-max" ->
                    WireRoute(
                        if (pool == OpenCodePool.GO) SubscriptionProxyRoute.ANTHROPIC_MESSAGES
                        else SubscriptionProxyRoute.CHAT_COMPLETIONS,
                    )
                modelId.startsWith("qwen") -> WireRoute(SubscriptionProxyRoute.ANTHROPIC_MESSAGES)
                // Go serves M3 via Messages, M3.1 Flash and M4 via Chat Completions.
                pool == OpenCodePool.GO && modelId == "minimax-m3" ->
                    WireRoute(SubscriptionProxyRoute.ANTHROPIC_MESSAGES)
                modelId.startsWith("gemini-") ->
                    WireRoute(SubscriptionProxyRoute.CHAT_COMPLETIONS, true)
                else -> WireRoute(SubscriptionProxyRoute.CHAT_COMPLETIONS)
            }
        }

        private fun defaultBase(pool: OpenCodePool, wireRoute: WireRoute): URI {
            val root =
                if (pool == OpenCodePool.GO) "https://opencode.ai/inference/go"
                else "https://opencode.ai/inference"
            val path =
                when {
                    wireRoute.google -> "google/v1beta"
                    wireRoute.route == SubscriptionProxyRoute.ANTHROPIC_MESSAGES -> "anthropic/v1"
                    else -> "openai/v1"
                }
            return URI.create("$root/$path")
        }

        private fun entry(
            id: String,
            upstreamId: String,
            model: ConsoleModel,
            provider: ConsoleProvider,
            wireRoute: WireRoute,
            uri: URI,
            pool: OpenCodePool,
            gateway: OpenCodeGatewayModel?,
        ): OpenCodeConsoleModel {
            val nativeRoute = wireRoute.route
            val google = wireRoute.google
            val tools = model.capabilities?.tools ?: gateway?.capabilities?.tools?.supported ?: true
            val input =
                model.capabilities?.input?.takeIf { it.isNotEmpty() } ?: gateway?.modalities?.input
            val efforts =
                gateway?.efforts(nativeRoute == SubscriptionProxyRoute.ANTHROPIC_MESSAGES)
                    ?: if (!google && nativeRoute == SubscriptionProxyRoute.CHAT_COMPLETIONS)
                        chatReasoningEfforts(upstreamId)
                    else null
            return OpenCodeConsoleModel(
                model =
                    SubscriptionProxyModel(
                        localId = localId(pool, id),
                        upstreamId = upstreamId,
                        providerId = OpenCodeZenSubscriptionProxyProvider.ID,
                        providerName = poolLabel(pool),
                        litellmProvider = "opencode",
                        supportedRoutes =
                            buildSet {
                                add(SubscriptionProxyRoute.CHAT_COMPLETIONS)
                                if (!google) add(nativeRoute)
                            },
                        supportsFunctionCalling = tools,
                        supportsToolChoice = tools,
                        supportsVision =
                            input?.any { it == "image" || it.startsWith("image/") } == true,
                        supportsPdfInput = input?.any { it == "pdf" || it == "application/pdf" },
                        maxInputTokens =
                            model.limit?.input
                                ?: model.limit?.context
                                ?: gateway?.limit?.input
                                ?: gateway?.limit?.context,
                        maxOutputTokens = model.limit?.output ?: gateway?.limit?.output,
                        reasoningEfforts = efforts,
                    ),
                nativeRoute = nativeRoute,
                baseUri = uri,
                headers = provider.headers + model.headers,
                body = JsonObject(provider.body + model.body),
                google = google,
            )
        }

        private fun withPoolTwins(
            models: List<OpenCodeConsoleModel>,
            pools: OpenCodePools,
            configured: Set<OpenCodePool>,
        ): List<OpenCodeConsoleModel> {
            val present = models.map { it.model.localId }.toMutableSet()
            val twins = models.mapNotNull { model ->
                val pool = poolOf(model.baseUri) ?: return@mapNotNull null
                val other = if (pool == OpenCodePool.ZEN) OpenCodePool.GO else OpenCodePool.ZEN
                if (other in configured) return@mapNotNull null
                val catalogId = catalogId(model)
                val gateway =
                    pools[other][model.model.upstreamId]
                        ?: pools[other][catalogId]
                        ?: return@mapNotNull null
                val rewritten = rewritePoolBase(model.baseUri, other) ?: return@mapNotNull null
                val id = localId(other, catalogId)
                if (!present.add(id)) return@mapNotNull null
                // The same ID can speak a different protocol on Go and Zen.
                if (gateway.type != null || gateway.recommendedApi != null || gateway.api != null) {
                    return@mapNotNull synthesized(
                        other,
                        gateway,
                        ConsoleProvider(headers = model.headers, body = model.body),
                        catalogId,
                        model.model.upstreamId,
                        rewritten,
                    )
                }
                model.copy(
                    model = model.model.copy(localId = id, providerName = poolLabel(other)),
                    baseUri = rewritten,
                )
            }
            return models + twins
        }

        private fun catalogId(model: OpenCodeConsoleModel): String {
            val local = model.model.localId
            return when {
                local.startsWith("oc-go-") -> local.removePrefix("oc-go-")
                local.startsWith("oc-zen-") -> local.removePrefix("oc-zen-")
                local.startsWith("oc-") -> local.removePrefix("oc-")
                else -> model.model.upstreamId
            }
        }

        /**
         * Probed on OpenCode Go (2026-10-23): GLM-5.3 is thinking-only and rejects
         * `reasoning_effort: none` with HTTP 400; DeepSeek and Kimi accept every value, so they
         * stay unknown and forward as sent.
         */
        private fun chatReasoningEfforts(upstreamId: String): List<String>? =
            if (upstreamId.lowercase().startsWith("glm-")) {
                listOf("low", "medium", "high", "xhigh", "max")
            } else {
                null
            }

        private fun poolLabel(pool: OpenCodePool?): String =
            when (pool) {
                OpenCodePool.GO -> "OpenCode Go"
                OpenCodePool.ZEN -> "OpenCode Zen"
                null -> "OpenCode"
            }

        private fun fetchCatalog(
            httpClient: HttpClient,
            url: String,
        ): Map<String, OpenCodeGatewayModel> {
            return try {
                val request =
                    HttpRequest.newBuilder(URI.create(url))
                        .timeout(Duration.ofSeconds(8))
                        .header("Accept", "application/json")
                        .GET()
                        .build()
                val response = httpClient.send(request, HttpResponse.BodyHandlers.ofString())
                if (response.statusCode() !in 200..299) return emptyMap()
                OpenCodeGatewayModel.parse(response.body())
            } catch (cancelled: InterruptedException) {
                Thread.currentThread().interrupt()
                throw cancelled
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyMap()
            }
        }
    }
}

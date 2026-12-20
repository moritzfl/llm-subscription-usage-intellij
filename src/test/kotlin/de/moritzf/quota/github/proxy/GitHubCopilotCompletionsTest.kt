package de.moritzf.quota.github.proxy

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import de.moritzf.proxy.fim.FimContext
import de.moritzf.proxy.fim.FimModels
import de.moritzf.proxy.fim.FimPayload
import de.moritzf.proxy.fim.FimSchema
import de.moritzf.proxy.server.JsonHelper
import de.moritzf.proxy.subscription.SubscriptionProxyRequest
import de.moritzf.proxy.subscription.SubscriptionProxyRoute
import de.moritzf.proxy.subscription.callDirect
import de.moritzf.quota.github.GitHubQuotaException
import de.moritzf.quota.idea.completion.completeInEditor
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class GitHubCopilotCompletionsTest {
    @Test
    fun cancelledEditorRequestReleasesTheCallerAndKeepsTheSessionUsable() = runBlocking {
        for (stream in listOf(false, true)) {
            Upstream().use { upstream ->
                val entered = CountDownLatch(1)
                val release = CountDownLatch(1)
                val requests = AtomicInteger()
                upstream.completionWriter = { exchange ->
                    if (requests.incrementAndGet() == 1) {
                        entered.countDown()
                        release.await(10, TimeUnit.SECONDS)
                    }
                    val body =
                        "data: {\"choices\":[{\"text\":\"latest\",\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n"
                            .toByteArray()
                    exchange.responseHeaders.set("Content-Type", "text/event-stream")
                    exchange.sendResponseHeaders(200, body.size.toLong())
                    exchange.responseBody.use { it.write(body) }
                }
                val provider = upstream.provider()
                val previous = async(Dispatchers.IO) { completion(provider, stream) }
                try {
                    assertTrue(entered.await(5, TimeUnit.SECONDS))
                    withTimeout(2_000) { previous.cancelAndJoin() }
                    assertTrue(previous.isCancelled)
                    val latest = withTimeout(5_000) { completion(provider, stream) }
                    assertEquals(200, latest.status, latest.body)
                    assertTrue("latest" in latest.body)
                    assertEquals(1, upstream.exchanges.get())
                } finally {
                    release.countDown()
                }
            }
        }
    }

    @Test
    fun finishReasonFlushesPartialStopWithoutWaitingForDone() {
        for (stream in listOf(false, true)) {
            assertFinishesBeforeUpstreamClose(
                stream,
                "data: {\"choices\":[{\"text\":\"answer <FI\",\"finish_reason\":\"length\"}]}\n\n",
                listOf("<FIFTH>"),
                "answer <FI",
            )
        }
    }

    @Test
    fun doneEventFinishesWithoutWaitingForUpstreamConnectionToClose() {
        for (stream in listOf(false, true)) {
            assertFinishesBeforeUpstreamClose(
                stream,
                "data: {\"choices\":[{\"text\":\"answer\\n\"}]}\n\ndata: [DONE]\n\n",
                emptyList(),
                "answer\n",
            )
        }
    }

    @Test
    fun localStopFinishesWithoutWaitingForUpstreamGenerationToFinish() {
        for (stream in listOf(false, true)) {
            assertFinishesBeforeUpstreamClose(
                stream,
                "data: {\"choices\":[{\"text\":\"answer <FI\"}]}\n\ndata: {\"choices\":[{\"text\":\"FTH>discarded\"}]}\n\n",
                listOf("<ONE>", "<TWO>", "<THREE>", "<FOUR>", "<FIFTH>"),
                "answer ",
            )
        }
    }

    private fun assertFinishesBeforeUpstreamClose(
        stream: Boolean,
        events: String,
        stops: List<String>,
        expected: String,
    ) {
        Upstream().use { upstream ->
            val sent = CountDownLatch(1)
            val release = CountDownLatch(1)
            upstream.completionWriter = { exchange ->
                exchange.responseHeaders.set("Content-Type", "text/event-stream")
                exchange.sendResponseHeaders(200, 0)
                exchange.responseBody.use { output ->
                    output.write(events.toByteArray())
                    output.flush()
                    sent.countDown()
                    release.await(10, TimeUnit.SECONDS)
                }
            }
            runBlocking {
                val future =
                    async(Dispatchers.IO) { completion(upstream.provider(), stream, stops) }
                try {
                    assertTrue(sent.await(5, TimeUnit.SECONDS))
                    val response = withTimeout(2_000) { future.await() }
                    assertEquals(200, response.status, response.body)
                    assertEquals(stream, response.streamed)
                    val text =
                        if (stream)
                            response.body
                                .lineSequence()
                                .filter { it.startsWith("data: {") }
                                .joinToString("") {
                                    FimPayload.chatDeltaContent(it.substringAfter("data: "))
                                        .orEmpty()
                                }
                        else FimPayload.chatMessageContent(response.body)
                    assertEquals(expected, text)
                    if (stream) assertTrue(response.body.endsWith("data: [DONE]\n\n"))
                } finally {
                    release.countDown()
                }
            }
        }
    }

    @Test
    fun discoversNativeModelsHiddenFromChatPickerWithoutAdvertisingChatOrTools() {
        Upstream().use { upstream ->
            val models = upstream.provider().models()
            assertEquals(
                listOf("gh-gpt-41-copilot", "gh-future-completion"),
                models.map { it.localId },
            )
            models.forEach {
                assertEquals(setOf(SubscriptionProxyRoute.COMPLETIONS), it.supportedRoutes)
                assertEquals(false, it.supportsFunctionCalling)
                assertEquals(false, it.supportsToolChoice)
                assertTrue(FimModels.isNativeFimId(it))
                assertTrue(FimModels.isEligible(it))
            }
            assertTrue(parseGitHubListedModels(MODELS).isEmpty())
            assertEquals(0, upstream.exchanges.get())
        }
    }

    @Test
    fun nativeFimUsesSessionEndpointAndPreservesPrefixSuffixAndWhitespaceForBothResponseModes() {
        Upstream().use { upstream ->
            val provider = upstream.provider()
            for (stream in listOf(false, true)) {
                val text =
                    provider.completeInEditor(
                        "gh-gpt-41-copilot",
                        "function add(a, b) { return ",
                        "; }",
                        stream,
                    )
                assertEquals("a + b", text)
                val sent = parse(upstream.lastCompletionBody)
                assertEquals(
                    "function add(a, b) { return ",
                    sent["prompt"]!!.jsonPrimitive.content,
                )
                assertEquals("; }", sent["suffix"]!!.jsonPrimitive.content)
                assertEquals("true", sent["stream"]!!.jsonPrimitive.content)
                assertEquals("1", sent["n"]!!.jsonPrimitive.content)
                assertTrue(sent["stop"]!!.jsonArray.size <= 4)
                assertFalse("messages" in sent)
                assertFalse("model" in sent)
                assertEquals("Bearer session-1", upstream.lastCompletionAuthorization)
                assertEquals("copilot-ghost", upstream.lastCompletionIntent)
                assertEquals("vscode-chat", upstream.lastCompletionIntegration)
            }
            assertEquals(1, upstream.exchanges.get())
            assertEquals("token github-token", upstream.lastExchangeAuthorization)
            assertEquals("vscode-chat", upstream.lastExchangeIntegration)
        }
    }

    @Test
    fun retriesRejectedSessionOnceAndCachesReplacement() {
        Upstream().use { upstream ->
            upstream.rejectFirstCompletion = true
            val provider = upstream.provider()
            runBlocking {
                assertEquals(200, completion(provider).status)
                assertEquals(2, upstream.exchanges.get())
                assertEquals(2, upstream.completions.get())
                assertEquals("Bearer session-2", upstream.lastCompletionAuthorization)
                assertEquals(200, completion(provider).status)
                assertEquals(2, upstream.exchanges.get())
            }
        }
    }

    @Test
    fun rejectsLegacyLoginWithActionableErrorWithoutSendingRawOAuthToCompletions() {
        Upstream().use { upstream ->
            upstream.exchangeStatus = 403
            runBlocking {
                val response = completion(upstream.provider())
                assertEquals(401, response.status)
                assertTrue(response.body.contains("Log out and log in"), response.body)
                assertFalse(response.body.contains("secret-from-upstream"))
                assertEquals(0, upstream.completions.get())
            }
        }
    }

    @Test
    fun forwardsCompletionRateLimitWithoutRefreshingSession() {
        Upstream().use { upstream ->
            upstream.completionStatus = 429
            runBlocking {
                assertEquals(429, completion(upstream.provider()).status)
                assertEquals(1, upstream.exchanges.get())
                assertEquals(1, upstream.completions.get())
            }
        }
    }

    @Test
    fun truncatedOrNonStreamingUpstreamDoesNotBecomeSuccessfulEmptyCompletion() {
        Upstream().use { upstream ->
            runBlocking {
                val provider = upstream.provider()
                upstream.completionBody = "data: {\"choices\":[{\"text\":\"partial\"}]}\n\n"
                assertFailsWith<IllegalStateException> { completion(provider) }
                upstream.completionContentType = "application/json"
                upstream.completionBody = """{"error":{"message":"failed"}}"""
                assertEquals(502, completion(provider).status)
            }
        }
    }

    @Test
    fun enforcesStopsBeyondUpstreamLimitAcrossChunkBoundaries() {
        Upstream().use { upstream ->
            upstream.completionBody =
                "data: {\"choices\":[{\"text\":\"answer <FI\"}]}\n\ndata: {\"choices\":[{\"text\":\"FTH>leak\",\"finish_reason\":\"length\"}]}\n\ndata: [DONE]\n\n"
            runBlocking {
                val provider = upstream.provider()
                for (stream in listOf(false, true)) {
                    val response =
                        completion(
                            provider,
                            stream,
                            listOf("<ONE>", "<TWO>", "<THREE>", "<FOUR>", "<FIFTH>"),
                        )
                    assertEquals(200, response.status, response.body)
                    assertFalse(response.body.contains("leak"), response.body)
                    assertFalse(response.body.contains("<FI"), response.body)
                    assertTrue(response.body.contains("answer "), response.body)
                    assertTrue(
                        response.body.contains("\"finish_reason\":\"stop\""),
                        response.body,
                    )
                    assertEquals(
                        listOf("<ONE>", "<TWO>", "<THREE>", "<FOUR>"),
                        parse(upstream.lastCompletionBody)["stop"]!!.jsonArray.map {
                            it.jsonPrimitive.content
                        },
                    )
                }
            }
        }
    }

    @Test
    fun sessionRefreshHonorsServerRefreshIntervalExpiryAndChangedLogin() {
        Upstream().use { upstream ->
            val clock = MutableClock()
            upstream.expiresAt = clock.instant().epochSecond + 300
            upstream.refreshIn = 30
            var githubToken: String? = "first"
            val sessions =
                GitHubCopilotSessionClient(
                    { githubToken },
                    HttpClient.newHttpClient(),
                    upstream.uri("/token"),
                    clock,
                )
            assertEquals("session-1", sessions.session().token)
            assertEquals("session-1", sessions.session().token)
            clock.now = clock.now.plusSeconds(31)
            assertEquals("session-2", sessions.session().token)
            githubToken = "second"
            assertEquals("session-3", sessions.session().token)
            assertEquals("token second", upstream.lastExchangeAuthorization)
            githubToken = null
            assertEquals(
                401,
                assertFailsWith<GitHubQuotaException> { sessions.session() }.statusCode,
            )
            githubToken = "second"
            assertEquals("session-4", sessions.session().token)

            upstream.refreshIn = 3600
            clock.now = clock.now.plusSeconds(31)
            assertEquals("session-5", sessions.session().token)
            clock.now = Instant.ofEpochSecond(upstream.expiresAt - 59)
            assertEquals("session-6", sessions.session().token)
            assertEquals(6, upstream.exchanges.get())
        }
    }

    @Test
    fun concurrentRefreshesForSameRejectedTokenUseOneExchange() {
        Upstream().use { upstream ->
            val sessions =
                GitHubCopilotSessionClient(
                    { "github-token" },
                    HttpClient.newHttpClient(),
                    upstream.uri("/token"),
                )
            val stale = sessions.session().token
            Executors.newFixedThreadPool(6).use { executor ->
                val ready = CountDownLatch(6)
                val start = CountDownLatch(1)
                val futures =
                    (1..6).map {
                        executor.submit<String> {
                            ready.countDown()
                            check(start.await(5, TimeUnit.SECONDS))
                            sessions.session(stale).token
                        }
                    }
                try {
                    assertTrue(ready.await(5, TimeUnit.SECONDS))
                } finally {
                    start.countDown()
                }
                assertEquals(
                    setOf("session-2"),
                    futures.map { it.get(5, TimeUnit.SECONDS) }.toSet(),
                )
                assertEquals(2, upstream.exchanges.get())
            }
        }
    }

    @Test
    fun invalidTokenResponseNeverLeaksItsBody() {
        Upstream().use { upstream ->
            upstream.tokenBody = """{"token":"secret-from-upstream","expires_at":"broken"}"""
            val sessions =
                GitHubCopilotSessionClient(
                    { "github-token" },
                    HttpClient.newHttpClient(),
                    upstream.uri("/token"),
                )
            val error = assertFailsWith<GitHubQuotaException> { sessions.session() }
            assertEquals(502, error.statusCode)
            assertEquals(null, error.rawBody)
            assertEquals(null, error.cause)
            assertFalse(error.message.orEmpty().contains("secret-from-upstream"))
        }
    }

    private suspend fun completion(
        provider: GitHubCopilotSubscriptionProxyProvider,
        stream: Boolean = false,
        stops: List<String> = emptyList(),
    ) =
        provider.callDirect(
            SubscriptionProxyRequest(
                SubscriptionProxyRoute.COMPLETIONS,
                "test",
                provider.models().first { it.localId == "gh-gpt-41-copilot" },
                FimPayload.nativeBody(
                    "gh-gpt-41-copilot",
                    FimContext(FimSchema.UNKNOWN_CHAT, "return ", ";"),
                    32,
                    stream,
                    stops,
                ),
            ),
            onEvent = null,
        )

    private class MutableClock : Clock() {
        var now: Instant = Instant.parse("2026-10-13T12:00:00Z")

        override fun instant() = now

        override fun getZone(): ZoneId = ZoneOffset.UTC

        override fun withZone(zone: ZoneId): Clock = this
    }

    private class Upstream : AutoCloseable {
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        private val executor = Executors.newCachedThreadPool()
        val exchanges = AtomicInteger()
        val completions = AtomicInteger()
        var expiresAt = Instant.now().epochSecond + 3600
        var refreshIn = 1800
        var exchangeStatus = 200
        var completionStatus = 200
        var rejectFirstCompletion = false
        var tokenBody: String? = null
        var completionBody: String? = null
        var completionContentType = "text/event-stream"
        var completionWriter: ((HttpExchange) -> Unit)? = null
        var lastExchangeAuthorization: String? = null
        var lastExchangeIntegration: String? = null
        var lastCompletionAuthorization: String? = null
        var lastCompletionIntegration: String? = null
        var lastCompletionIntent: String? = null
        var lastCompletionBody = ""

        init {
            server.executor = executor
            server.createContext("/") { exchange ->
                var status = 200
                var contentType = "application/json"
                val body =
                    when (exchange.requestURI.path) {
                        "/models" -> MODELS
                        "/token" -> {
                            val count = exchanges.incrementAndGet()
                            lastExchangeAuthorization =
                                exchange.requestHeaders.getFirst("Authorization")
                            lastExchangeIntegration =
                                exchange.requestHeaders.getFirst("Copilot-Integration-Id")
                            status = exchangeStatus
                            tokenBody
                                ?: if (status == 200)
                                    """{"token":"session-$count","expires_at":$expiresAt,"refresh_in":$refreshIn,"endpoints":{"proxy":"${uri("/completion-proxy")}"}}"""
                                else "secret-from-upstream"
                        }
                        "/completion-proxy/v1/engines/gpt-41-copilot/completions" -> {
                            val count = completions.incrementAndGet()
                            lastCompletionAuthorization =
                                exchange.requestHeaders.getFirst("Authorization")
                            lastCompletionIntegration =
                                exchange.requestHeaders.getFirst("Copilot-Integration-Id")
                            lastCompletionIntent = exchange.requestHeaders.getFirst("OpenAI-Intent")
                            lastCompletionBody =
                                exchange.requestBody.bufferedReader().use { it.readText() }
                            completionWriter?.let { writer ->
                                writer(exchange)
                                return@createContext
                            }
                            status =
                                when {
                                    (parse(lastCompletionBody)["stop"] as? JsonArray)?.size?.let {
                                        it > 4
                                    } == true -> 400
                                    rejectFirstCompletion && count == 1 -> 401
                                    else -> completionStatus
                                }
                            if (status != 200) """{"error":{"message":"upstream failure"}}"""
                            else {
                                contentType = completionContentType
                                completionBody
                                    ?: ": keepalive\n\ndata: {\"choices\":[{\"text\":\"a\",\"index\":0}]}\n\ndata: {\"choices\":[{\"text\":\" \",\"index\":0}]}\n\ndata: {\"choices\":[{\"text\":\"+ b\",\"index\":0,\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n"
                            }
                        }
                        else -> {
                            status = 404
                            "unknown path"
                        }
                    }
                val bytes = body.toByteArray()
                exchange.responseHeaders.set("Content-Type", contentType)
                exchange.sendResponseHeaders(status, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            server.start()
        }

        fun uri(path: String) = URI("http://127.0.0.1:${server.address.port}$path")

        fun provider() =
            GitHubCopilotSubscriptionProxyProvider(
                accessTokenProvider = { "github-token" },
                upstreamBaseUri = uri(""),
                sessionTokenEndpoint = uri("/token"),
            )

        override fun close() {
            server.stop(0)
            executor.shutdownNow()
        }
    }

    companion object {
        private fun parse(body: String): JsonObject =
            JsonHelper.JSON.parseToJsonElement(body).jsonObject

        private val MODELS =
            """{"data":[
            {"id":"gpt-41-copilot","model_picker_enabled":false,"capabilities":{"type":"completion","supports":{"streaming":true}}},
            {"id":"future-completion","model_picker_enabled":true,"capabilities":{"type":"completion"}},
            {"id":"disabled-completion","capabilities":{"type":"completion"},"policy":{"state":"disabled"}},
            {"id":"hidden-chat","model_picker_enabled":false,"capabilities":{"type":"chat"}}
        ]}"""
    }
}

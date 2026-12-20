package de.moritzf.proxy.subscription

import com.sun.net.httpserver.HttpServer
import de.moritzf.proxy.logging.RequestLogger
import de.moritzf.proxy.server.ProxyCall
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class DirectProviderCallTest {
    @Test
    fun adaptsJsonOnlyForRequestedDirectCompletionStreams() = runBlocking {
        val raw = """{"choices":[{"text":"a + b"}]}"""
        var responseBody = raw
        var responseType: ContentType = ContentType.Application.Json
        val provider =
            object : SubscriptionProxyProvider {
                override val id = "test"
                override val displayName = "Test"

                override fun isConfigured() = true

                override fun models() = emptyList<SubscriptionProxyModel>()

                override suspend fun handle(ctx: ProxyCall, request: SubscriptionProxyRequest) {
                    ctx.respondText(responseBody, responseType, HttpStatusCode.OK)
                }
            }
        val model =
            SubscriptionProxyModel(
                "model",
                "model",
                provider.id,
                provider.displayName,
                "test",
                setOf(SubscriptionProxyRoute.COMPLETIONS),
            )
        fun request(route: SubscriptionProxyRoute, stream: Boolean) =
            SubscriptionProxyRequest(
                route,
                "request",
                model.copy(supportedRoutes = setOf(route)),
                buildJsonObject { put("stream", stream) },
            )

        val events = mutableListOf<String>()
        val callback =
            provider.callDirect(request(SubscriptionProxyRoute.COMPLETIONS, true)) {
                events += it
            }
        assertTrue(callback.streamed)
        assertEquals("", callback.body)
        assertEquals(listOf(raw, "[DONE]"), events)

        val buffered =
            provider.callDirect(request(SubscriptionProxyRoute.FIM_COMPLETIONS, true), null)
        assertTrue(buffered.streamed)
        assertEquals("data: $raw\n\ndata: [DONE]\n\n", buffered.body)

        val json = provider.callDirect(request(SubscriptionProxyRoute.COMPLETIONS, false), null)
        assertFalse(json.streamed)
        assertEquals(raw, json.body)

        val chat = provider.callDirect(request(SubscriptionProxyRoute.CHAT_COMPLETIONS, true), null)
        assertFalse(chat.streamed)
        assertEquals(raw, chat.body)

        responseBody = "upstream diagnostic"
        responseType = ContentType.Text.Plain
        val plainEvents = mutableListOf<String>()
        val plain =
            provider.callDirect(request(SubscriptionProxyRoute.COMPLETIONS, true)) {
                plainEvents += it
            }
        assertFalse(plain.streamed)
        assertEquals(responseBody, plain.body)
        assertTrue(plainEvents.isEmpty())
        val plainBuffered =
            provider.callDirect(request(SubscriptionProxyRoute.COMPLETIONS, true), null)
        assertFalse(plainBuffered.streamed)
        assertEquals(responseBody, plainBuffered.body)
    }

    @Test
    fun preservesNonJsonWhenUpstreamHeaderIsMissingOrMalformed() = runBlocking {
        for (header in listOf(null, "not a content type")) {
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.createContext("/completions") { exchange ->
                val body = "upstream diagnostic".toByteArray()
                if (header != null) exchange.responseHeaders.set("Content-Type", header)
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            server.start()
            try {
                val provider =
                    PassThroughSubscriptionProxyProvider(
                        id = "test",
                        displayName = "Test",
                        litellmProvider = "test",
                        baseUri = URI("http://127.0.0.1:${server.address.port}"),
                        accessTokenProvider = { "token" },
                        modelMappingsProvider = {
                            listOf(
                                PassThroughSubscriptionProxyProvider.ModelMapping(
                                    "model",
                                    "model",
                                    setOf(SubscriptionProxyRoute.COMPLETIONS),
                                ),
                            )
                        },
                        requestLogger =
                            RequestLogger(
                                false,
                                Files.createTempDirectory("direct-provider-call-test"),
                            ),
                    )
                val request =
                    SubscriptionProxyRequest(
                        SubscriptionProxyRoute.COMPLETIONS,
                        "request",
                        provider.models().single(),
                        buildJsonObject { put("stream", true) },
                    )
                val events = mutableListOf<String>()
                val callback = provider.callDirect(request) { events += it }
                assertFalse(callback.streamed)
                assertEquals("upstream diagnostic", callback.body)
                assertTrue(events.isEmpty())

                val buffered = provider.callDirect(request, null)
                assertFalse(buffered.streamed)
                assertEquals("upstream diagnostic", buffered.body)
            } finally {
                server.stop(0)
            }
        }
    }
}

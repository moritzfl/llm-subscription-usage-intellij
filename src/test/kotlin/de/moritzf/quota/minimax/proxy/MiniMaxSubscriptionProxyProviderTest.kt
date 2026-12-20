package de.moritzf.quota.minimax.proxy

import com.sun.net.httpserver.HttpServer
import de.moritzf.proxy.media.OpenAiMedia
import de.moritzf.proxy.server.JsonHelper
import de.moritzf.proxy.subscription.SubscriptionProxyServer
import de.moritzf.quota.minimax.MiniMaxRegion
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class MiniMaxSubscriptionProxyProviderTest {
    @Test
    fun usesTheMPlanApiHostForEachRegion() {
        assertEquals(
            URI.create("https://api.minimax.io/v1"),
            MiniMaxSubscriptionProxyProvider.baseUriFor(MiniMaxRegion.GLOBAL),
        )
        assertEquals(
            URI.create("https://api.minimax.cn/v1"),
            MiniMaxSubscriptionProxyProvider.baseUriFor(MiniMaxRegion.CN),
        )
    }

    @Test
    fun advertisesMiniMaxModelsWithMmPrefixAndRewritesUpstreamModel() {
        TestUpstream().use { upstream ->
            val proxy = newProxy(upstream.baseUri)
            try {
                proxy.server.start()

                val modelsResponse = get(proxy.port, "/v1/models")
                assertEquals(200, modelsResponse.statusCode())
                val ids =
                    JsonHelper.JSON.parseToJsonElement(modelsResponse.body())
                        .jsonObject["data"]!!
                        .jsonArray
                        .map { it.jsonObject["id"]!!.jsonPrimitive.content }
                assertEquals(
                    listOf(
                        "mm-MiniMax-M2.1",
                        "mm-MiniMax-M3",
                        "mm-MiniMax-M4",
                        "mm-DeepSeek-Flash",
                    ),
                    ids.filter { it !in OpenAiMedia.advertisedMediaIds(setOf("minimax")) },
                )
                assertTrue("mm-image-01" in ids)
                assertTrue("mm-MiniMax-H3-Image" in ids)
                assertTrue("mm-MiniMax-H3-Image-Highspeed" in ids)
                assertEquals(
                    "/v1/models",
                    assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS)).path,
                )

                val chatResponse =
                    post(
                        proxy.port,
                        "/v1/chat/completions",
                        "{\"model\":\"mm-MiniMax-M2.1\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}",
                    )

                assertEquals(200, chatResponse.statusCode())
                val chatRequest = assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                assertEquals("/v1/chat/completions", chatRequest.path)
                assertEquals("Bearer minimax-key", chatRequest.firstHeader("Authorization"))
                assertTrue(
                    chatRequest.body.contains("\"model\":\"MiniMax-M2.1\""),
                    chatRequest.body,
                )
            } finally {
                proxy.server.stop(gracePeriodMillis = 0)
            }
        }
    }

    @Test
    fun usesLowInsteadOfOffForM4ButPreservesOffForDeepSeek() {
        TestUpstream().use { upstream ->
            val proxy = newProxy(upstream.baseUri)
            try {
                proxy.server.start()
                val info =
                    JsonHelper.JSON.parseToJsonElement(get(proxy.port, "/v1/model/info").body())
                        .jsonObject["data"]!!
                        .jsonArray
                        .associate {
                            it.jsonObject["id"]!!.jsonPrimitive.content to
                                it.jsonObject["model_info"]!!.jsonObject
                        }
                val m4 = info.getValue("mm-MiniMax-M4")
                val flash = info.getValue("mm-DeepSeek-Flash")
                assertEquals("true", m4["supports_vision"]!!.jsonPrimitive.content)
                assertEquals("1000000", m4["max_input_tokens"]!!.jsonPrimitive.content)
                assertEquals("256000", m4["max_output_tokens"]!!.jsonPrimitive.content)
                assertEquals("32000", flash["max_output_tokens"]!!.jsonPrimitive.content)
                assertEquals("false", m4["supports_none_reasoning_effort"]!!.jsonPrimitive.content)
                assertEquals(
                    "true",
                    flash["supports_none_reasoning_effort"]!!.jsonPrimitive.content,
                )
                assertEquals("/v1/models", upstream.requests.remove().path)
                fun forward(model: String, fields: String): JsonObject {
                    val response =
                        post(
                            proxy.port,
                            "/v1/chat/completions",
                            """{"model":"mm-$model","messages":[{"role":"user","content":"hi"}],$fields}""",
                        )
                    assertEquals(200, response.statusCode(), response.body())
                    return JsonHelper.JSON.parseToJsonElement(upstream.requests.remove().body)
                        .jsonObject
                }
                val off = """"thinking":{"type":"disabled"}"""
                val none = """"reasoning_effort":"none""""
                val adaptive = forward("MiniMax-M4", none)
                assertEquals("low", adaptive["reasoning_effort"]!!.jsonPrimitive.content)
                val m3 = forward("MiniMax-M3", none)
                assertTrue("reasoning_effort" !in m3)
                assertEquals(
                    "disabled",
                    m3["thinking"]!!.jsonObject["type"]!!.jsonPrimitive.content,
                )
                val enabled = forward("MiniMax-M3", """"reasoning_effort":"medium"""")
                assertEquals(
                    "adaptive",
                    enabled["thinking"]!!.jsonObject["type"]!!.jsonPrimitive.content,
                )
                val highspeed = forward("MiniMax-M4-Highspeed", off)
                assertTrue("thinking" !in highspeed)
                assertEquals("low", highspeed["reasoning_effort"]!!.jsonPrimitive.content)
                val deepSeek = forward("DeepSeek-Flash", "$off,$none")
                assertEquals("none", deepSeek["reasoning_effort"]!!.jsonPrimitive.content)
                assertEquals(
                    "disabled",
                    deepSeek["thinking"]!!.jsonObject["type"]!!.jsonPrimitive.content,
                )
            } finally {
                proxy.server.stop(gracePeriodMillis = 0)
            }
        }
    }

    @Test
    fun forwardsPrefixedModelsMissingFromDiscovery() {
        TestUpstream().use { upstream ->
            val proxy = newProxy(upstream.baseUri)
            try {
                proxy.server.start()

                val chatResponse =
                    post(
                        proxy.port,
                        "/v1/chat/completions",
                        "{\"model\":\"mm-MiniMax-M2.7\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}",
                    )

                assertEquals(200, chatResponse.statusCode())
                assertEquals(
                    "/v1/models",
                    assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS)).path,
                )
                val chatRequest = assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                assertEquals("/v1/chat/completions", chatRequest.path)
                assertTrue(
                    chatRequest.body.contains("\"model\":\"MiniMax-M2.7\""),
                    chatRequest.body,
                )
                assertTrue(!chatRequest.body.contains("mm-MiniMax-M2.7"), chatRequest.body)
            } finally {
                proxy.server.stop(gracePeriodMillis = 0)
            }
        }
    }

    private fun newProxy(upstreamBaseUri: URI): TestProxy {
        val port = freePort()
        val provider =
            MiniMaxSubscriptionProxyProvider(
                apiKeyProvider = { "minimax-key" },
                regionProvider = { MiniMaxRegion.GLOBAL },
                upstreamBaseUri = upstreamBaseUri,
                requestLogDir =
                    Files.createTempDirectory("minimax-subscription-proxy-test-logs").toString(),
            )
        return TestProxy(
            port,
            SubscriptionProxyServer(
                port = port,
                localApiKeyProvider = { "local-key" },
                providers = { listOf(provider) },
                requestLogDir =
                    Files.createTempDirectory("subscription-proxy-test-logs").toString(),
            ),
        )
    }

    private fun get(port: Int, path: String): HttpResponse<String> {
        return httpClient.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path"))
                .header("Authorization", "Bearer local-key")
                .GET()
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        )
    }

    private fun post(port: Int, path: String, body: String): HttpResponse<String> {
        return httpClient.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path"))
                .header("Authorization", "Bearer local-key")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        )
    }

    private data class TestProxy(val port: Int, val server: SubscriptionProxyServer)

    private class TestUpstream : AutoCloseable {
        val requests = LinkedBlockingQueue<CapturedRequest>()
        private val server =
            HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        val baseUri: URI

        init {
            server.createContext("/") { exchange ->
                val body = exchange.requestBody.use { it.readBytes().toString(Charsets.UTF_8) }
                requests +=
                    CapturedRequest(
                        path = exchange.requestURI.rawPath,
                        headers = exchange.requestHeaders.mapValues { it.value.toList() },
                        body = body,
                    )
                val responseBody =
                    if (exchange.requestURI.rawPath.endsWith("/models")) {
                        "{\"object\":\"list\",\"data\":[" +
                            "{\"id\":\"MiniMax-M2.1\",\"object\":\"model\"}," +
                            "{\"id\":\"MiniMax-M3\",\"object\":\"model\"}," +
                            "{\"id\":\"MiniMax-M4\",\"object\":\"model\"}," +
                            "{\"id\":\"DeepSeek-Flash\",\"object\":\"model\",\"max_output_tokens\":32000}," +
                            "{\"id\":\"embedding\",\"object\":\"embedding\"}" +
                            "]}"
                    } else {
                        "{\"id\":\"chatcmpl_1\",\"choices\":[]}"
                    }
                val response = responseBody.toByteArray(Charsets.UTF_8)
                exchange.responseHeaders.set("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, response.size.toLong())
                exchange.responseBody.use { output -> output.write(response) }
            }
            server.start()
            baseUri = URI.create("http://127.0.0.1:${server.address.port}/v1")
        }

        override fun close() {
            server.stop(0)
        }
    }

    private data class CapturedRequest(
        val path: String,
        val headers: Map<String, List<String>>,
        val body: String,
    ) {
        fun firstHeader(name: String): String? {
            return headers.entries
                .firstOrNull { it.key.equals(name, ignoreCase = true) }
                ?.value
                ?.firstOrNull()
        }
    }

    private fun freePort(): Int {
        ServerSocket(0).use { socket ->
            socket.reuseAddress = true
            return socket.localPort
        }
    }

    companion object {
        private val httpClient: HttpClient = HttpClient.newHttpClient()
    }
}

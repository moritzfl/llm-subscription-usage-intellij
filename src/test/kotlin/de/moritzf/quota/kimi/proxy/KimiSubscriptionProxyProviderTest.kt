package de.moritzf.quota.kimi.proxy

import com.sun.net.httpserver.HttpServer
import de.moritzf.proxy.server.JsonHelper
import de.moritzf.proxy.subscription.SubscriptionProxyServer
import de.moritzf.quota.kimi.KimiCredentials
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
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class KimiSubscriptionProxyProviderTest {
    @Test
    fun advertisesDiscoveredKimiCodeModelsFromOAuthCredentials() {
        TestUpstream().use { upstream ->
            val proxy = newProxy(upstream)
            try {
                proxy.server.start()
                val response = get(proxy.port, "/v1/models")

                assertEquals(200, response.statusCode())
                val ids =
                    JsonHelper.JSON.parseToJsonElement(response.body())
                        .jsonObject["data"]!!
                        .jsonArray
                        .map { it.jsonObject["id"]!!.jsonPrimitive.content }
                assertEquals(listOf("ki-kimi-for-coding", "ki-kimi-k2.5"), ids)
                val request = assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                assertEquals("/coding/v1/models", request.path)
                assertEquals("Bearer kimi-token", request.firstHeader("Authorization"))
            } finally {
                proxy.server.stop(gracePeriodMillis = 0)
            }
        }
    }

    @Test
    fun readsTheCurrentKimiCodeModelFormat() {
        TestUpstream(
                modelsBody =
                    """{"data":[
                      {"id":"kimi-for-coding","display_name":"Kimi For Coding",
                       "limit":{"context":1000000,"output":32768},
                       "modalities":{"input":["text","image"]},
                       "reasoning":{"type":"effort","effort":{"valid":["low","high"],"default":"high"}},
                       "protocol":"openai"},
                      {"id":"k3","limit":{"context":262144},"modalities":{"input":["text"]},
                       "supports_tool_use":false},
                      {"id":"no-context","modalities":{"input":["text"]}}]}""",
            )
            .use { upstream ->
                val proxy = newProxy(upstream)
                try {
                    proxy.server.start()
                    val info =
                        JsonHelper.JSON.parseToJsonElement(get(proxy.port, "/v1/model/info").body())
                            .jsonObject["data"]!!
                            .jsonArray
                            .associateBy { it.jsonObject["model_name"]!!.jsonPrimitive.content }
                    assertEquals(setOf("ki-kimi-for-coding", "ki-k3"), info.keys)
                    val coding =
                        info.getValue("ki-kimi-for-coding").jsonObject["model_info"]!!.jsonObject
                    assertEquals("1000000", coding["max_input_tokens"]!!.jsonPrimitive.content)
                    assertEquals("32768", coding["max_output_tokens"]!!.jsonPrimitive.content)
                    assertEquals("true", coding["supports_vision"]!!.jsonPrimitive.content)
                    val k3 = info.getValue("ki-k3").jsonObject["model_info"]!!.jsonObject
                    assertEquals("false", k3["supports_vision"]!!.jsonPrimitive.content)
                    assertEquals("false", k3["supports_function_calling"]!!.jsonPrimitive.content)
                    assertNull(k3["max_output_tokens"], "unknown output limits stay unset")
                } finally {
                    proxy.server.stop(gracePeriodMillis = 0)
                }
            }
    }

    @Test
    fun augmentsManagedDefaultModelFromModelsDevKimiCodeCatalog() {
        TestUpstream(modelsBody = managedModelsBody("kimi-for-coding")).use { upstream ->
            TestModelsDevCatalog().use { catalog ->
                val proxy = newProxy(upstream, modelsDevCatalogUri = catalog.uri)
                try {
                    proxy.server.start()
                    val response = get(proxy.port, "/v1/models")

                    assertEquals(200, response.statusCode())
                    val ids =
                        JsonHelper.JSON.parseToJsonElement(response.body())
                            .jsonObject["data"]!!
                            .jsonArray
                            .map { it.jsonObject["id"]!!.jsonPrimitive.content }
                    assertEquals(
                        listOf("ki-k2p7", "ki-kimi-k2-thinking", "ki-kimi-for-coding"),
                        ids,
                    )
                    assertEquals(
                        "/coding/v1/models",
                        assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS)).path,
                    )
                    assertEquals(
                        "/api.json",
                        assertNotNull(catalog.requests.poll(2, TimeUnit.SECONDS)).path,
                    )

                    val models = proxy.provider.models()
                    assertTrue(models.single { it.localId == "ki-kimi-for-coding" }.isDefault)
                    assertTrue(!models.single { it.localId == "ki-k2p7" }.isDefault)
                    assertEquals(
                        true,
                        models.single { it.localId == "ki-kimi-k2-thinking" }.supportsVision,
                    )

                    val chat =
                        post(
                            proxy.port,
                            "/v1/chat/completions",
                            "{\"model\":\"ki-k2p7\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"max_tokens\":16}",
                        )

                    assertEquals(200, chat.statusCode())
                    val chatRequest = assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                    assertEquals("/coding/v1/chat/completions", chatRequest.path)
                    assertTrue(chatRequest.body.contains("\"model\":\"k2p7\""), chatRequest.body)
                    assertEquals("kimi-code-cli/2.10.1", chatRequest.firstHeader("User-Agent"))
                    assertEquals("kimi_code_cli", chatRequest.firstHeader("X-Msh-Platform"))
                    assertEquals("proxy-device", chatRequest.firstHeader("X-Msh-Device-Id"))
                } finally {
                    proxy.server.stop(gracePeriodMillis = 0)
                }
            }
        }
    }

    @Test
    fun fallsBackToKimiForCodingWhenDiscoveryFails() {
        TestUpstream(modelsStatus = 500).use { upstream ->
            val proxy = newProxy(upstream)
            try {
                proxy.server.start()
                val response = get(proxy.port, "/v1/models")

                assertEquals(200, response.statusCode())
                val ids =
                    JsonHelper.JSON.parseToJsonElement(response.body())
                        .jsonObject["data"]!!
                        .jsonArray
                        .map { it.jsonObject["id"]!!.jsonPrimitive.content }
                assertEquals(
                    listOf(
                        KimiSubscriptionProxyProvider.PREFIX +
                            KimiSubscriptionProxyProvider.MODEL_ID,
                    ),
                    ids,
                )
                assertEquals(
                    "/coding/v1/models",
                    assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS)).path,
                )

                val cachedResponse = get(proxy.port, "/v1/models")
                assertEquals(200, cachedResponse.statusCode())
                assertNull(upstream.requests.poll(200, TimeUnit.MILLISECONDS))
            } finally {
                proxy.server.stop(gracePeriodMillis = 0)
            }
        }
    }

    @Test
    fun ignoresModelsDevCatalogWhenKimiProviderApiDoesNotMatch() {
        TestUpstream(modelsBody = managedModelsBody("kimi-for-coding")).use { upstream ->
            TestModelsDevCatalog(providerApi = "https://api.moonshot.ai/v1").use { catalog ->
                val proxy = newProxy(upstream, modelsDevCatalogUri = catalog.uri)
                try {
                    proxy.server.start()
                    val response = get(proxy.port, "/v1/models")

                    assertEquals(200, response.statusCode())
                    val ids =
                        JsonHelper.JSON.parseToJsonElement(response.body())
                            .jsonObject["data"]!!
                            .jsonArray
                            .map { it.jsonObject["id"]!!.jsonPrimitive.content }
                    assertEquals(listOf("ki-kimi-for-coding"), ids)
                    assertEquals(
                        "/coding/v1/models",
                        assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS)).path,
                    )
                    assertEquals(
                        "/api.json",
                        assertNotNull(catalog.requests.poll(2, TimeUnit.SECONDS)).path,
                    )
                } finally {
                    proxy.server.stop(gracePeriodMillis = 0)
                }
            }
        }
    }

    @Test
    fun forwardsAnthropicMessagesToKimiCodingBase() {
        TestUpstream().use { upstream ->
            val proxy = newProxy(upstream)
            try {
                proxy.server.start()
                val response =
                    post(
                        proxy.port,
                        "/v1/messages",
                        "{\"model\":\"ki-kimi-for-coding\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"max_tokens\":16}",
                    )

                assertEquals(200, response.statusCode())
                assertEquals(
                    "/coding/v1/models",
                    assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS)).path,
                )
                val request = assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                assertEquals("/coding/v1/messages", request.path)
                assertEquals("Bearer kimi-token", request.firstHeader("Authorization"))
                assertTrue(request.body.contains("\"model\":\"kimi-for-coding\""), request.body)
            } finally {
                proxy.server.stop(gracePeriodMillis = 0)
            }
        }
    }

    @Test
    fun forwardsPrefixedAnthropicModelsMissingFromDiscovery() {
        TestUpstream().use { upstream ->
            val proxy = newProxy(upstream)
            try {
                proxy.server.start()
                val response =
                    post(
                        proxy.port,
                        "/v1/messages",
                        "{\"model\":\"ki-k2p6\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"max_tokens\":16}",
                    )

                assertEquals(200, response.statusCode())
                assertEquals(
                    "/coding/v1/models",
                    assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS)).path,
                )
                val request = assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                assertEquals("/coding/v1/messages", request.path)
                assertTrue(request.body.contains("\"model\":\"k2p6\""), request.body)
                assertTrue(!request.body.contains("ki-k2p6"), request.body)
            } finally {
                proxy.server.stop(gracePeriodMillis = 0)
            }
        }
    }

    @Test
    fun forwardsPrefixedChatModelsMissingFromDiscovery() {
        TestUpstream().use { upstream ->
            val proxy = newProxy(upstream)
            try {
                proxy.server.start()
                val response =
                    post(
                        proxy.port,
                        "/v1/chat/completions",
                        "{\"model\":\"ki-k2p6\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"max_tokens\":16}",
                    )

                assertEquals(200, response.statusCode())
                assertEquals(
                    "/coding/v1/models",
                    assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS)).path,
                )
                val request = assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                assertEquals("/coding/v1/chat/completions", request.path)
                assertTrue(request.body.contains("\"model\":\"k2p6\""), request.body)
                assertTrue(!request.body.contains("ki-k2p6"), request.body)
            } finally {
                proxy.server.stop(gracePeriodMillis = 0)
            }
        }
    }

    @Test
    fun omitsUnsupportedChatTemperature() {
        TestUpstream().use { upstream ->
            val proxy = newProxy(upstream)
            try {
                proxy.server.start()
                val response =
                    post(
                        proxy.port,
                        "/v1/chat/completions",
                        "{\"model\":\"ki-kimi-for-coding\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"temperature\":0}",
                    )

                assertEquals(200, response.statusCode())
                assertEquals(
                    "/coding/v1/models",
                    assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS)).path,
                )
                val request = assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                assertEquals("/coding/v1/chat/completions", request.path)
                assertTrue(request.body.contains("\"model\":\"kimi-for-coding\""), request.body)
                assertTrue(!request.body.contains("temperature"), request.body)

                val k27 =
                    post(
                        proxy.port,
                        "/v1/chat/completions",
                        "{\"model\":\"ki-kimi-k2.7-code\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]," +
                            "\"reasoning_effort\":\"low\",\"stop\":[\"</COMMAND>\"]}",
                    )
                assertEquals(200, k27.statusCode(), k27.body())
                val k27Request = assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                assertFalse(k27Request.body.contains("reasoning_effort"), k27Request.body)
                assertFalse(k27Request.body.contains("\"stop\""), k27Request.body)
            } finally {
                proxy.server.stop(gracePeriodMillis = 0)
            }
        }
    }

    @Test
    fun downgradesForcedChatToolChoiceObjectToAuto() {
        TestUpstream().use { upstream ->
            val proxy = newProxy(upstream)
            try {
                proxy.server.start()
                val response =
                    post(
                        proxy.port,
                        "/v1/chat/completions",
                        "{\"model\":\"ki-kimi-for-coding\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]," +
                            "\"tools\":[{\"type\":\"function\",\"function\":{\"name\":\"submit\",\"parameters\":{\"type\":\"object\",\"properties\":{}}}}]," +
                            "\"tool_choice\":{\"type\":\"function\",\"function\":{\"name\":\"submit\"}}}",
                    )

                assertEquals(200, response.statusCode())
                assertEquals(
                    "/coding/v1/models",
                    assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS)).path,
                )
                val request = assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                val upstreamBody = JsonHelper.JSON.parseToJsonElement(request.body).jsonObject
                assertEquals("auto", upstreamBody["tool_choice"]!!.jsonPrimitive.content)
            } finally {
                proxy.server.stop(gracePeriodMillis = 0)
            }
        }
    }

    @Test
    fun downgradesRequiredChatToolChoiceToAuto() {
        TestUpstream().use { upstream ->
            val proxy = newProxy(upstream)
            try {
                proxy.server.start()
                val response =
                    post(
                        proxy.port,
                        "/v1/chat/completions",
                        "{\"model\":\"ki-kimi-for-coding\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]," +
                            "\"tools\":[{\"type\":\"function\",\"function\":{\"name\":\"submit\",\"parameters\":{\"type\":\"object\",\"properties\":{}}}}]," +
                            "\"tool_choice\":\"required\"}",
                    )

                assertEquals(200, response.statusCode())
                assertEquals(
                    "/coding/v1/models",
                    assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS)).path,
                )
                val request = assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                val upstreamBody = JsonHelper.JSON.parseToJsonElement(request.body).jsonObject
                assertEquals("auto", upstreamBody["tool_choice"]!!.jsonPrimitive.content)
            } finally {
                proxy.server.stop(gracePeriodMillis = 0)
            }
        }
    }

    private fun newProxy(upstream: TestUpstream, modelsDevCatalogUri: URI? = null): TestProxy {
        val port = freePort()
        val provider =
            KimiSubscriptionProxyProvider(
                deviceId = "proxy-device",
                credentialsProvider = { KimiCredentials(accessToken = "kimi-token") },
                openAiCompatibleBaseUri = upstream.openAiBaseUri,
                anthropicCompatibleBaseUri = upstream.anthropicBaseUri,
                modelsDevCatalogUri = modelsDevCatalogUri,
                requestLogDir =
                    Files.createTempDirectory("kimi-subscription-proxy-test-logs").toString(),
            )
        return TestProxy(
            port,
            provider,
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

    private data class TestProxy(
        val port: Int,
        val provider: KimiSubscriptionProxyProvider,
        val server: SubscriptionProxyServer,
    )

    private class TestUpstream(
        private val modelsStatus: Int = 200,
        private val modelsBody: String = managedModelsBody("kimi-for-coding", "kimi-k2.5"),
    ) : AutoCloseable {
        val requests = LinkedBlockingQueue<CapturedRequest>()
        private val server =
            HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        val openAiBaseUri: URI
        val anthropicBaseUri: URI

        init {
            server.createContext("/") { exchange ->
                val body = exchange.requestBody.use { it.readBytes().toString(Charsets.UTF_8) }
                requests +=
                    CapturedRequest(
                        path = exchange.requestURI.rawPath,
                        headers = exchange.requestHeaders.mapValues { it.value.toList() },
                        body = body,
                    )
                val isModelsRequest = exchange.requestURI.rawPath.endsWith("/models")
                val responseBody =
                    if (isModelsRequest) {
                        modelsBody
                    } else {
                        "{\"id\":\"msg_1\",\"content\":[]}"
                    }
                val response = responseBody.toByteArray(Charsets.UTF_8)
                exchange.responseHeaders.set("Content-Type", "application/json")
                exchange.sendResponseHeaders(
                    if (isModelsRequest) modelsStatus else 200,
                    response.size.toLong(),
                )
                exchange.responseBody.use { output -> output.write(response) }
            }
            server.start()
            val base = "http://127.0.0.1:${server.address.port}"
            openAiBaseUri = URI.create("$base/coding/v1")
            anthropicBaseUri = URI.create("$base/coding")
        }

        override fun close() {
            server.stop(0)
        }
    }

    private class TestModelsDevCatalog(
        private val providerApi: String = "https://api.kimi.com/coding/v1",
    ) : AutoCloseable {
        val requests = LinkedBlockingQueue<CapturedRequest>()
        private val server =
            HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        val uri: URI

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
                    """
                {
                  "kimi-for-coding": {
                    "id": "kimi-for-coding",
                    "name": "Kimi For Coding",
                    "api": "$providerApi",
                    "models": {
                      "k2p7": {
                        "id": "k2p7",
                        "name": "Kimi K2.7 Code",
                        "attachment": true,
                        "tool_call": true,
                        "limit": { "context": 262144, "output": 32768 }
                      },
                      "kimi-k2-thinking": {
                        "id": "kimi-k2-thinking",
                        "name": "Kimi K2 Thinking",
                        "attachment": false,
                        "modalities": { "input": ["text", "image", "video"], "output": ["text"] },
                        "tool_call": true,
                        "limit": { "context": 262144, "output": 32768 }
                      },
                      "missing-context": {
                        "id": "missing-context"
                      }
                    }
                  },
                  "moonshotai": {
                    "id": "moonshotai",
                    "api": "https://api.moonshot.ai/v1",
                    "models": {
                      "kimi-api-key-only": {
                        "id": "kimi-api-key-only",
                        "limit": { "context": 131072, "output": 8192 }
                      }
                    }
                  }
                }
                """
                        .trimIndent()
                val response = responseBody.toByteArray(Charsets.UTF_8)
                exchange.responseHeaders.set("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, response.size.toLong())
                exchange.responseBody.use { output -> output.write(response) }
            }
            server.start()
            uri = URI.create("http://127.0.0.1:${server.address.port}/api.json")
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

        private fun managedModelsBody(vararg ids: String): String {
            val models =
                ids.joinToString(",\n") { id ->
                    val contextLength = if (id == "kimi-k2.5") 250_000 else 262_144
                    """
                {
                  "id": "$id",
                  "context_length": $contextLength,
                  "supports_reasoning": true,
                  "supports_image_in": true,
                  "supports_video_in": true,
                  "supports_tool_use": true
                }
                """
                        .trimIndent()
                }
            return """
            {
              "data": [
                $models,
                {
                  "id": "missing-context"
                },
                {
                  "id": "zero-context",
                  "context_length": 0
                }
              ]
            }
            """
                .trimIndent()
        }
    }
}

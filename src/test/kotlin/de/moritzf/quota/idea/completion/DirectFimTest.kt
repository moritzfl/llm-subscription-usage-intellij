package de.moritzf.quota.idea.completion

import com.sun.net.httpserver.HttpServer
import de.moritzf.proxy.fim.CompletionsConfig
import de.moritzf.proxy.fim.FimContext
import de.moritzf.proxy.fim.FimSchema
import de.moritzf.proxy.subscription.SubscriptionModelCatalog
import de.moritzf.quota.compatible.CompatibleEndpoint
import de.moritzf.quota.compatible.proxy.CompatibleSubscriptionProxyProvider
import de.moritzf.quota.shared.JsonSupport
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class DirectFimTest {
    private val context =
        FimContext(FimSchema.UNKNOWN_CHAT, "val sum = ", "\n}", languageHint = "kt")

    @Test
    fun customEndpointUsesSelectedRouteAndDecodesSplitStreams() = runBlocking {
        val requests = CopyOnWriteArrayList<Pair<String, String>>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val path = exchange.requestURI.path
            requests += path to exchange.requestBody.bufferedReader().readText()
            val chat = path.endsWith("/chat/completions")
            exchange.responseHeaders.set(
                "Content-Type",
                if (chat) "application/json" else "text/event-stream",
            )
            exchange.sendResponseHeaders(200, 0)
            val data =
                if (chat) """{"choices":[{"message":{"content":"a + b"}}]}"""
                else
                    """data: {"choices":[{"text":"hö\n"}]}

data: {"choices":[{"text":"more"}]}

data: [DONE]

"""
            exchange.responseBody.use { out ->
                data.toByteArray().forEach { out.write(it.toInt()) }
            }
        }
        server.start()
        try {
            val provider =
                CompatibleSubscriptionProxyProvider(
                    "one",
                    "Local",
                    CompatibleEndpoint(
                        URI("http://127.0.0.1:${server.address.port}/v1"),
                        listOf("qwen2.5-coder"),
                    ),
                    { "draft" },
                )
            val catalog = SubscriptionModelCatalog(listOf(provider))
            val config = CompletionsConfig(true, "api-one/qwen2.5-coder")
            val partial = mutableListOf<String>()
            val result = DirectFim.complete(catalog, config, context, onLines = { partial += it })
            assertEquals("hö\nmore", result.text)
            assertEquals(listOf("hö"), partial)
            assertEquals("/v1/completions", requests.first().first)
            val native = JsonSupport.json.parseToJsonElement(requests.first().second).jsonObject
            assertEquals("qwen2.5-coder", native["model"]?.jsonPrimitive?.content)
            assertEquals(
                "<|fim_prefix|>val sum = <|fim_suffix|>\n}<|fim_middle|>",
                native["prompt"]?.jsonPrimitive?.content,
            )
            assertFalse("suffix" in native)
            assertEquals(
                "hö",
                DirectFim.complete(
                        catalog,
                        config,
                        context,
                        CompletionFormat.PREFIX_SUFFIX,
                        multiline = false,
                        onLines = {},
                    )
                    .text,
            )
            assertTrue(requests.last().second.contains("\"suffix\":"))
            assertEquals(
                "a + b",
                DirectFim.complete(catalog, config, context, CompletionFormat.CHAT).text,
            )
            assertEquals("/v1/chat/completions", requests.last().first)
        } finally {
            server.stop(0)
        }
    }
}

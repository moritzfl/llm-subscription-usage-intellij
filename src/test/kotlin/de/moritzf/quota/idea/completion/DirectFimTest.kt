package de.moritzf.quota.idea.completion

import com.sun.net.httpserver.HttpServer
import de.moritzf.proxy.fim.ChatFimPromptBuilder
import de.moritzf.proxy.fim.CompletionsConfig
import de.moritzf.proxy.fim.CompletionsRequest
import de.moritzf.proxy.fim.FimContext
import de.moritzf.proxy.fim.FimFileSlice
import de.moritzf.proxy.fim.FimPayload
import de.moritzf.proxy.fim.FimPromptParser
import de.moritzf.proxy.fim.FimSchema
import de.moritzf.proxy.subscription.SubscriptionModelCatalog
import de.moritzf.proxy.subscription.SubscriptionProxyModel
import de.moritzf.proxy.subscription.SubscriptionProxyRoute
import de.moritzf.quota.compatible.CompatibleEndpoint
import de.moritzf.quota.compatible.proxy.CompatibleSubscriptionProxyProvider
import de.moritzf.quota.idea.settings.CompletionPolicy
import de.moritzf.quota.idea.settings.CompletionProfile
import de.moritzf.quota.idea.settings.InlinePreferences
import de.moritzf.quota.shared.JsonSupport
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class DirectFimTest {
    private val context =
        FimContext(FimSchema.UNKNOWN_CHAT, "val sum = ", "\n}", languageHint = "kt")

    @Test
    fun commitDraftUsesOnlyBoundedProseAndRejectsSourceMetadata() {
        val draft =
            FimContext(
                FimSchema.UNKNOWN_CHAT,
                "older text\n".repeat(200) + "Fix ",
                " at checkout",
                isCommitMessage = true,
            )
        val fit = CompletionFormat.CHAT.budget(draft, 768)
        val request = CompletionsRequest("model", fit.prefix, fit.suffix)
        val body = FimPayload.chatBody("model", request, fit, 128)
        assertFalse("prompt_cache_key" in body)
        val (system, user) =
            body.getValue("messages").jsonArray.map {
                it.jsonObject.getValue("content").jsonPrimitive.content
            }
        assertTrue("commit message" in system)
        assertTrue(user.endsWith("Fix │ at checkout"))
        assertFalse("File:" in user)
        assertTrue(system.length + user.length <= 768)
        assertFailsWith<IllegalArgumentException> { draft.copy(filePath = "private.txt") }
        assertFailsWith<IllegalArgumentException> {
            draft.copy(extraFiles = listOf(FimFileSlice("diff", "private")))
        }
    }

    @Test
    fun editorLimitsFitModelAndPolicyWithoutIncreasingSourceBudget() {
        val model =
            SubscriptionProxyModel(
                "api-one/qwen2.5-coder",
                "qwen2.5-coder",
                "openai-compatible",
                "Local",
                "openai",
                setOf(SubscriptionProxyRoute.CHAT_COMPLETIONS),
                maxInputTokens = 2048,
                maxOutputTokens = 90,
            )
        val config = CompletionProfile(timeoutSeconds = 60).config()
        assertEquals(60_000L, config.timeoutMillis)
        assertEquals(10_000L, CompletionProfile().config().timeoutMillis)
        assertEquals(28_000L, CompletionsConfig().timeoutMillis)
        val small = CompletionFormat.QWEN.limits(config, model, InlinePreferences())
        assertEquals(90, small.maxOutputTokens)
        assertEquals((2048 - 90) * 3, small.maxPromptChars)
        val large = model.copy(maxInputTokens = 200_000, maxOutputTokens = null)
        for ((policy, expected) in CompletionPolicy.entries.zip(listOf(128, 256, 512))) {
            val fit = CompletionFormat.QWEN.limits(config, large, InlinePreferences(policy))
            assertEquals(expected, fit.maxOutputTokens)
            assertEquals(4096 * 3, fit.maxPromptChars)
        }
        val short =
            CompletionFormat.CHAT.limits(
                config,
                model.copy(maxOutputTokens = 8),
                InlinePreferences(),
            )
        assertEquals(8, short.maxOutputTokens)
        val custom =
            CompletionFormat.QWEN.limits(
                config.copy(maxOutputTokens = 32),
                large,
                InlinePreferences(),
            )
        assertEquals(32, custom.maxOutputTokens)
    }

    @Test
    fun nativeAndChatBudgetsIncludePromptAndKeepCaretNeighborhood() {
        val source =
            context.copy(
                filePath = "A.kt",
                prefix = "p".repeat(9000) + context.prefix,
                suffix = context.suffix + "s".repeat(9000),
                extraFiles =
                    listOf(
                        FimFileSlice("Helper.kt", "class Helper"),
                        FimFileSlice("Huge.kt", "a".repeat(8000)),
                    ),
            )
        for (format in CompletionFormat.entries - CompletionFormat.AUTO) {
            val fit = format.budget(source, 4096)
            assertTrue(fit.prefix.endsWith(context.prefix))
            assertTrue(fit.suffix.startsWith(context.suffix))
            assertEquals(source.extraFiles.take(1), fit.extraFiles)
            val prompt =
                if (format == CompletionFormat.CHAT) {
                    ChatFimPromptBuilder.SYSTEM_PROMPT + ChatFimPromptBuilder.userPrompt(fit)
                } else format.encode(fit).let { it.prefix + it.suffix }
            assertTrue(prompt.length <= 4096, format.name)
            assertTrue("class Helper" in prompt)
            if (format == CompletionFormat.QWEN) {
                val parsed = FimPromptParser.parse(prompt)
                assertEquals(fit.prefix, parsed.prefix)
                assertEquals(fit.filePath, parsed.filePath)
                assertEquals("Helper.kt", parsed.extraFiles.single().path)
            }
        }
        assertFailsWith<IllegalStateException> { CompletionFormat.CHAT.budget(context, 40) }
    }

    @Test
    fun nativeFramingDoesNotDiscardTheBestDefinitionInALongFile() {
        val budget = 3072
        val name = "Basket.java"
        val definition = FimFileSlice(name, "x".repeat(budget / 4 - name.length - 32))
        val source =
            context.copy(
                filePath = "Checkout.java",
                prefix = "p".repeat(budget) + "return cart.",
                suffix = ";\n}",
                extraFiles = listOf(definition),
            )
        val fit = CompletionFormat.QWEN.budget(source, budget)
        assertEquals(listOf(definition), fit.extraFiles)
        assertTrue(fit.prefix.endsWith("return cart."))
        assertEquals(source.suffix, fit.suffix)
        assertTrue(CompletionFormat.QWEN.encode(fit).prefix.length <= budget)
    }

    @Test
    fun cancellationInterruptsAnOpenStreamWithoutWaitingForAnotherToken() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val release = CountDownLatch(1)
        server.createContext("/v1/completions") { exchange ->
            exchange.requestBody.use { it.readBytes() }
            exchange.responseHeaders.set("Content-Type", "text/event-stream")
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.use { output ->
                output.write("data: {\"choices\":[{\"text\":\"first\\n\"}]}\n\n".toByteArray())
                output.flush()
                release.await(15, TimeUnit.SECONDS)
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
                        listOf("starcoder"),
                    ),
                    { "draft" },
                )
            val first = CompletableDeferred<String>()
            val work =
                launch(Dispatchers.IO) {
                    DirectFim(
                            SubscriptionModelCatalog(listOf(provider)),
                            CompletionsConfig(true, "api-one/starcoder"),
                        )
                        .complete(context) {
                            first.complete(it)
                        }
                }
            withTimeout(10_000) {
                assertEquals("first", first.await())
                work.cancelAndJoin()
            }
            assertTrue(work.isCancelled)
        } finally {
            release.countDown()
            server.stop(0)
        }
    }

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

data: {"choices":[{"text":"more<|file_"}]}

data: {"choices":[{"text":"sep|>Other.kt"}]}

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
            val result = DirectFim(catalog, config).complete(context) { partial += it }
            assertEquals("hö\nmore", result.text)
            assertEquals(listOf("hö"), partial)
            assertEquals("/v1/completions", requests.first().first)
            val native = JsonSupport.json.parseToJsonElement(requests.first().second).jsonObject
            assertEquals("qwen2.5-coder", native["model"]?.jsonPrimitive?.content)
            assertEquals("128", native.getValue("max_tokens").jsonPrimitive.content)
            assertEquals(
                "<|fim_prefix|>val sum = <|fim_suffix|>\n}<|fim_middle|>",
                native["prompt"]?.jsonPrimitive?.content,
            )
            assertFalse("suffix" in native)
            assertTrue(native.getValue("stop").jsonArray.size <= 4)
            assertTrue(
                native.getValue("stop").jsonArray.any {
                    it.jsonPrimitive.content == "<|file_sep|>"
                },
            )
            assertEquals(
                "hö",
                DirectFim(
                        catalog,
                        config,
                        CompletionTarget.Editor(
                            CompletionFormat.PREFIX_SUFFIX,
                            InlinePreferences(multiline = false),
                        ),
                    )
                    .complete(context, onLines = {})
                    .text,
            )
            assertTrue(requests.last().second.contains("\"suffix\":"))
            assertTrue(requests.last().second.contains("\"max_tokens\":64"))
            assertEquals(
                "a + b",
                DirectFim(
                        catalog,
                        config,
                        CompletionTarget.Editor(CompletionFormat.CHAT),
                    )
                    .complete(context)
                    .text,
            )
            assertEquals("/v1/chat/completions", requests.last().first)
            assertFalse("prompt_cache_key" in requests.last().second)
            assertTrue(requests.last().second.contains("\"max_tokens\":512"))
        } finally {
            server.stop(0)
        }
    }
}

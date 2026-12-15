package de.moritzf.quota.github.proxy

import com.sun.net.httpserver.HttpServer
import de.moritzf.proxy.fim.CompletionsConfig
import de.moritzf.proxy.server.JsonHelper
import de.moritzf.proxy.subscription.SubscriptionProxyServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class GitHubCopilotSubscriptionProxyProviderTest {
    @Test
    fun autoRefreshesRejectedLoginOnceAndPassesImageRoutingHint() {
        TestUpstream().use { upstream ->
            val attempts = AtomicInteger()
            upstream.onAuto = {
                upstream.autoStatus = if (attempts.incrementAndGet() == 1) 401 else 200
            }
            HttpClient.newHttpClient().use { client ->
                val auto =
                    GitHubCopilotAutoClient(
                        accessTokenProvider = { "stale-login" },
                        tokenRefresher = {
                            assertEquals("stale-login", it)
                            "fresh-login"
                        },
                        httpClient = client,
                        baseUri = upstream.baseUri,
                    )
                val body =
                    JsonHelper.JSON.parseToJsonElement(
                            """{"messages":[{"role":"user","content":[{"type":"text","text":"Read this"},{"type":"image_url","image_url":{"url":"data:image/png;base64,abc"}}]}]}""",
                        )
                        .jsonObject
                val selection = auto.select(body)
                assertEquals("fresh-login", selection.githubToken)
                assertEquals(2, attempts.get())
                val first = nextInferenceRequest(upstream, "auto")
                val second = nextInferenceRequest(upstream, "auto")
                assertEquals("Bearer stale-login", first.firstHeader("Authorization"))
                assertEquals("Bearer fresh-login", second.firstHeader("Authorization"))
                val routed = JsonHelper.JSON.parseToJsonElement(second.body).jsonObject
                assertEquals("Read this", routed["prompt"]!!.jsonPrimitive.content)
                assertEquals("true", routed["has_image"]!!.jsonPrimitive.content)
                assertFalse(second.body.contains("base64"))
            }
        }
    }

    @Test
    fun discoversAutoForStudentAccountsAlongsideNativeCompletion() {
        TestUpstream { autoOnlyModels }
            .use { upstream ->
                val proxy = newProxy(upstream.baseUri)
                try {
                    proxy.start()
                    assertEquals(
                        listOf("gh-gpt-41-copilot", "gh-auto"),
                        modelInfoIds(get(proxy.port, "/v1/model/info")),
                    )
                } finally {
                    proxy.stop()
                }
            }
    }

    @Test
    fun nativeCompletionDiscoveryKeepsAllSelectableChatModels() {
        TestUpstream { modelsBody(copilotModels + nativeCompletionModel) }
            .use { upstream ->
                val provider =
                    GitHubCopilotSubscriptionProxyProvider(
                        { "editor-token" },
                        upstreamBaseUri = upstream.baseUri,
                    )
                val models = provider.models().map { it.localId }
                assertTrue("gh-gpt-41-copilot" in models)
                assertTrue("gh-gpt-5-mini" in models)
                assertTrue("gh-gpt-5.4-mini" in models)
                assertTrue("gh-claude-sonnet-4.6" in models)
                assertTrue("gh-gemini-3.5-flash" in models)
                assertTrue("gh-auto" in models)
                assertFalse("gh-gpt-5.5" in models)
            }
    }

    @Test
    fun autoKeepsNamedDefaultAndAlphabeticalFallback() {
        for (declaredDefault in listOf(true, false)) {
            TestUpstream {
                modelsBody(
                    listOf(
                        copilotModel("gpt-5-mini", "gpt-mini", isDefault = declaredDefault),
                        copilotModel("gpt-5.4-mini", "gpt-mini", endpoints = listOf("/responses")),
                    ),
                )
            }
                .use { upstream ->
                    val proxy = newProxy(upstream.baseUri)
                    try {
                        proxy.start()
                        assertEquals(
                            listOf("gh-gpt-5-mini", "gh-gpt-5.4-mini", "gh-auto"),
                            modelInfoIds(get(proxy.port, "/v1/model/info")),
                        )
                        val response =
                            post(
                                proxy.port,
                                "/v1/chat/completions",
                                """{"messages":[{"role":"user","content":"hi"}]}""",
                                bearer = true,
                            )
                        assertEquals(200, response.statusCode(), response.body())
                        val expectedModel = if (declaredDefault) "gpt-5-mini" else "gpt-5.4-mini"
                        val inference = nextInferenceRequest(upstream, expectedModel)
                        assertEquals(
                            if (declaredDefault) "/chat/completions" else "/responses",
                            inference.path,
                        )
                        assertEquals(
                            expectedModel,
                            JsonHelper.JSON.parseToJsonElement(inference.body)
                                .jsonObject["model"]!!
                                .jsonPrimitive
                                .content,
                        )
                        assertEquals(null, inference.firstHeader("Copilot-Session-Token"))
                    } finally {
                        proxy.stop()
                    }
                }
        }
    }

    @Test
    fun preservesUpstreamAutoModelWithoutDuplicatingIt() {
        TestUpstream {
            modelsBody(
                listOf(
                    copilotModel("gpt-5-mini", "gpt-mini"),
                    copilotModel("auto", "auto", isDefault = true),
                ),
            )
        }
            .use { upstream ->
                val provider =
                    GitHubCopilotSubscriptionProxyProvider(
                        { "github-token" },
                        upstreamBaseUri = upstream.baseUri,
                    )
                val models = provider.models()
                assertEquals(listOf("gh-gpt-5-mini", "gh-auto"), models.map { it.localId })
                assertTrue(models.single { it.localId == "gh-auto" }.isDefault)
            }
    }

    @Test
    fun autoUsesAuthorizedSelectionAcrossChatResponsesAndMessagesInJsonAndSse() {
        for ((id, path) in
            listOf(
                "gpt-5-mini" to "/chat/completions",
                "future-responses-model" to "/responses",
                "claude-haiku-4.5" to "/v1/messages",
            )) {
            for ((stream, catalog) in
                listOf(
                    false to autoOnlyModels,
                    true to autoOnlyModels,
                    false to modelsBody(copilotModels),
                    true to modelsBody(copilotModels),
                )) {
                TestUpstream { catalog }
                    .use { upstream ->
                        upstream.autoBody =
                            autoSelection(
                                copilotModel(
                                    id,
                                    "test",
                                    endpoints = listOf(path),
                                    pickerEnabled = false,
                                ),
                            )
                        val proxy = newProxy(upstream.baseUri)
                        try {
                            proxy.start()
                            val response =
                                post(
                                    proxy.port,
                                    "/v1/chat/completions",
                                    """{"model":"gh-auto","stream":$stream,"messages":[{"role":"user","content":"old prompt"},{"role":"assistant","content":"old answer"},{"role":"user","content":"current prompt"}]}""",
                                    true,
                                )
                            assertEquals(200, response.statusCode(), response.body())
                            assertFalse(response.body().contains("auto-secret"), response.body())
                            if (stream) {
                                assertTrue(
                                    response.body().contains("chat.completion.chunk"),
                                    response.body(),
                                )
                                assertTrue(
                                    response.body().contains("data: [DONE]"),
                                    response.body(),
                                )
                            } else
                                assertTrue(
                                    response.body().contains("chat.completion"),
                                    response.body(),
                                )
                            val selection = nextInferenceRequest(upstream, "auto")
                            assertEquals("/auto", selection.path)
                            assertEquals(
                                "2026-08-01",
                                selection.firstHeader("X-GitHub-Api-Version"),
                            )
                            assertEquals(
                                "current prompt",
                                JsonHelper.JSON.parseToJsonElement(selection.body)
                                    .jsonObject["prompt"]!!
                                    .jsonPrimitive
                                    .content,
                            )
                            val inference = nextInferenceRequest(upstream, id)
                            assertEquals(path, inference.path)
                            assertEquals(
                                "auto-secret",
                                inference.firstHeader("Copilot-Session-Token"),
                            )
                            assertEquals(
                                "Bearer github-token",
                                inference.firstHeader("Authorization"),
                            )
                            assertTrue(inference.body.contains("\"model\":\"$id\""), inference.body)
                            assertFalse(inference.body.contains("auto-secret"), inference.body)
                            if (path == "/responses")
                                assertTrue(
                                    response.body().contains("hi from responses"),
                                    response.body(),
                                )
                            if (path == "/v1/messages")
                                assertTrue(
                                    response.body().contains("hi from claude"),
                                    response.body(),
                                )
                        } finally {
                            proxy.stop()
                        }
                    }
            }
        }
    }

    @Test
    fun autoSelectionStaysBoundToItsLoginAndDoesNotLeakIntoNamedRequests() {
        TestUpstream { autoOnlyModels }
            .use { upstream ->
                var token = "first-login"
                upstream.onAuto = { token = "second-login" }
                val provider =
                    GitHubCopilotSubscriptionProxyProvider(
                        { token },
                        upstreamBaseUri = upstream.baseUri,
                    )
                val proxy =
                    TestProxy(SubscriptionProxyServer(0, { "local-key" }, { listOf(provider) }))
                try {
                    proxy.start()
                    assertEquals(
                        200,
                        post(
                                proxy.port,
                                "/v1/chat/completions",
                                """{"model":"gh-auto","messages":[{"role":"user","content":"hi"}]}""",
                                true,
                            )
                            .statusCode(),
                    )
                    assertEquals("/auto", nextInferenceRequest(upstream, "auto").path)
                    val selected = nextInferenceRequest(upstream, "auto")
                    assertEquals("Bearer first-login", selected.firstHeader("Authorization"))
                    assertEquals("auto-secret", selected.firstHeader("Copilot-Session-Token"))
                    assertEquals(
                        200,
                        post(
                                proxy.port,
                                "/v1/chat/completions",
                                """{"model":"gh-gpt-5-mini","messages":[{"role":"user","content":"hi"}]}""",
                                true,
                            )
                            .statusCode(),
                    )
                    val named = nextInferenceRequest(upstream, "gpt-5-mini")
                    assertEquals("Bearer second-login", named.firstHeader("Authorization"))
                    assertEquals(null, named.firstHeader("Copilot-Session-Token"))
                } finally {
                    proxy.stop()
                }
            }
    }

    @Test
    fun autoErrorsAndInvalidSelectionsDoNotLeakCredentialsOrStartInference() {
        val cases =
            listOf(
                429 to "auto-secret",
                200 to """{"session_token":"auto-secret","expires_at":"broken"}""",
                200 to autoSelection(copilotModel("disabled", "test", disabled = true)),
                200 to autoSelection(nativeCompletionModel),
                200 to
                    """{"session_token":"auto-secret","expires_at":1,"selected_model":{"id":"gpt-5-mini"}}""",
                200 to
                    """{"session_token":"auto-secret","expires_at":9999999999,"selected_model":{"id":"embedding","capabilities":{"type":"embeddings"}}}""",
            )
        for ((status, body) in cases) {
            TestUpstream { autoOnlyModels }
                .use { upstream ->
                    upstream.autoStatus = status
                    upstream.autoBody = body
                    val proxy = newProxy(upstream.baseUri)
                    try {
                        proxy.start()
                        val response =
                            post(
                                proxy.port,
                                "/v1/chat/completions",
                                """{"model":"gh-auto","messages":[{"role":"user","content":"hi"}]}""",
                                true,
                            )
                        assertEquals(
                            if (status == 429) 429 else 502,
                            response.statusCode(),
                            response.body(),
                        )
                        assertFalse(response.body().contains("auto-secret"), response.body())
                        assertEquals("/auto", nextInferenceRequest(upstream, "auto").path)
                        assertTrue(upstream.requests.isEmpty())
                    } finally {
                        proxy.stop()
                    }
                }
        }
    }

    @Test
    fun advertisesOpenAiCompatibleCopilotModelsWithGhPrefix() {
        TestUpstream().use { upstream ->
            val proxy = newProxy(upstream.baseUri)
            try {
                proxy.start()
                val response = get(proxy.port, "/v1/models")

                assertEquals(200, response.statusCode())
                val ids =
                    JsonHelper.JSON.parseToJsonElement(response.body())
                        .jsonObject["data"]!!
                        .jsonArray
                        .map { it.jsonObject["id"]!!.jsonPrimitive.content }
                assertEquals(
                    listOf(
                        "gh-claude-haiku-4.5",
                        "gh-claude-sonnet-4.5",
                        "gh-claude-sonnet-4.6",
                        "gh-gemini-2.5-pro",
                        "gh-gemini-3-flash-preview",
                        "gh-gemini-3.1-pro-preview",
                        "gh-gemini-3.5-flash",
                        "gh-gpt-5-mini",
                        "gh-gpt-5.3-codex",
                        "gh-gpt-5.4",
                        "gh-gpt-5.4-mini",
                        "gh-mai-code-1-flash-picker",
                        "gh-grok-4.7",
                        "gh-auto",
                    ),
                    ids,
                )
                assertFalse("gh-gpt-5.5" in ids)
                val request = assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                assertEquals("/models", request.path)
                assertEquals("Bearer github-token", request.firstHeader("Authorization"))
                assertEquals("vscode-chat", request.firstHeader("Copilot-Integration-Id"))
                assertEquals("vscode/1.151.0", request.firstHeader("Editor-Version"))
                assertEquals("copilot-chat/0.79.0", request.firstHeader("Editor-Plugin-Version"))
                assertEquals("GitHubCopilotChat/0.79.0", request.firstHeader("User-Agent"))
                assertEquals("2026-06-01", request.firstHeader("X-GitHub-Api-Version"))
            } finally {
                proxy.stop()
            }
        }
    }

    @Test
    fun rewritesPrefixedModelAndAddsCopilotHeaders() {
        TestUpstream().use { upstream ->
            val proxy = newProxy(upstream.baseUri)
            try {
                proxy.start()
                val response =
                    post(
                        proxy.port,
                        "/v1/chat/completions",
                        "{\"model\":\"gh-gpt-5-mini\",\"messages\":[{\"role\":\"user\",\"content\":[{\"type\":\"image_url\",\"image_url\":{\"url\":\"data:image/png;base64,abc\"}}]}]}",
                        bearer = true,
                    )

                assertEquals(200, response.statusCode())
                assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS)) // /models discovery
                val inference = assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                assertEquals("/chat/completions", inference.path)
                assertEquals("Bearer github-token", inference.firstHeader("Authorization"))
                assertEquals("vscode-chat", inference.firstHeader("Copilot-Integration-Id"))
                assertEquals("conversation-edits", inference.firstHeader("Openai-Intent"))
                assertEquals("true", inference.firstHeader("Copilot-Vision-Request"))
                assertTrue(inference.body.contains("\"model\":\"gpt-5-mini\""), inference.body)
            } finally {
                proxy.stop()
            }
        }
    }

    @Test
    fun normalizesCopilotChatCompletionStreamChunks() {
        TestUpstream().use { upstream ->
            val proxy = newProxy(upstream.baseUri)
            try {
                proxy.start()
                val response =
                    post(
                        proxy.port,
                        "/v1/chat/completions",
                        "{\"model\":\"gh-gpt-5-mini\",\"stream\":true,\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}",
                        bearer = true,
                    )

                assertEquals(200, response.statusCode())
                assertTrue(
                    response
                        .headers()
                        .firstValue("Content-Type")
                        .orElse("")
                        .contains("text/event-stream"),
                )
                assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS)) // /models discovery
                val inference = assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                assertEquals("/chat/completions", inference.path)
                assertTrue(inference.body.contains("\"stream\":true"), inference.body)
                assertTrue(
                    response.body().contains("\"object\":\"chat.completion.chunk\""),
                    response.body(),
                )
                assertTrue(response.body().contains("\"model\":\"gpt-5-mini\""), response.body())
                assertTrue(response.body().contains("\"choices\""), response.body())
                assertTrue(response.body().contains("data: [DONE]"), response.body())
                assertTrue(response.body().contains("\n\n"), response.body())
            } finally {
                proxy.stop()
            }
        }
    }

    @Test
    fun forwardsPrefixedModelsMissingFromDiscovery() {
        TestUpstream().use { upstream ->
            val proxy = newProxy(upstream.baseUri)
            try {
                proxy.start()
                val response =
                    post(
                        proxy.port,
                        "/v1/responses",
                        "{\"model\":\"gh-gpt-6.0\",\"input\":\"hi\"}",
                        bearer = true,
                    )

                assertEquals(200, response.statusCode())
                assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS)) // /models discovery
                val inference = assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                assertEquals("/responses", inference.path)
                assertTrue(inference.body.contains("\"model\":\"gpt-6.0\""), inference.body)
                assertFalse(inference.body.contains("gh-gpt-6.0"), inference.body)
            } finally {
                proxy.stop()
            }
        }
    }

    @Test
    fun forwardsOpenCodeNamespacedModels() {
        TestUpstream().use { upstream ->
            val proxy = newProxy(upstream.baseUri)
            try {
                proxy.start()
                val response =
                    post(
                        proxy.port,
                        "/v1/responses",
                        "{\"model\":\"github-copilot/gpt-5.4-mini\",\"input\":\"hi\"}",
                        bearer = true,
                    )

                assertEquals(200, response.statusCode())
                assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS)) // /models discovery
                val inference = assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                assertEquals("/responses", inference.path)
                assertTrue(inference.body.contains("\"model\":\"gpt-5.4-mini\""), inference.body)
                assertFalse(inference.body.contains("github-copilot/gpt-5.4-mini"), inference.body)
            } finally {
                proxy.stop()
            }
        }
    }

    @Test
    fun omitsResponseOutputLimitForCopilotGptModels() {
        TestUpstream().use { upstream ->
            val proxy = newProxy(upstream.baseUri)
            try {
                proxy.start()
                val response =
                    post(
                        proxy.port,
                        "/v1/responses",
                        "{\"model\":\"gh-gpt-5.4-mini\",\"input\":\"hi\",\"max_output_tokens\":16}",
                        bearer = true,
                    )

                assertEquals(200, response.statusCode())
                assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS)) // /models discovery
                val inference = assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                assertEquals("/responses", inference.path)
                assertTrue(inference.body.contains("\"model\":\"gpt-5.4-mini\""), inference.body)
                assertFalse(inference.body.contains("max_output_tokens"), inference.body)
            } finally {
                proxy.stop()
            }
        }
    }

    @Test
    fun bridgesResponsesOnlyGptChatCompletionsToResponsesApi() {
        TestUpstream().use { upstream ->
            val proxy = newProxy(upstream.baseUri)
            try {
                proxy.start()
                val response =
                    post(
                        proxy.port,
                        "/v1/chat/completions",
                        "{\"model\":\"gh-gpt-5.4-mini\",\"max_tokens\":16,\"messages\":[{\"role\":\"system\",\"content\":\"be brief\"},{\"role\":\"user\",\"content\":\"hi\"}]}",
                        bearer = true,
                    )

                assertEquals(200, response.statusCode())
                assertTrue(
                    response.body().contains("\"object\":\"chat.completion\""),
                    response.body(),
                )
                assertTrue(response.body().contains("hi from responses"), response.body())
                assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS)) // /models discovery
                val inference = assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                assertEquals("/responses", inference.path)
                assertEquals("Bearer github-token", inference.firstHeader("Authorization"))
                assertEquals("vscode-chat", inference.firstHeader("Copilot-Integration-Id"))
                assertEquals("conversation-edits", inference.firstHeader("Openai-Intent"))
                assertTrue(inference.body.contains("\"model\":\"gpt-5.4-mini\""), inference.body)
                assertTrue(inference.body.contains("\"input\""), inference.body)
                assertTrue(inference.body.contains("\"instructions\":\"be brief\""), inference.body)
                assertFalse(inference.body.contains("\"messages\""), inference.body)
                assertFalse(inference.body.contains("max_output_tokens"), inference.body)
                assertFalse(inference.body.contains("\"store\""), inference.body)
            } finally {
                proxy.stop()
            }
        }
    }

    @Test
    fun bridgesResponsesOnlyGptStreamingChatCompletionsToResponsesApi() {
        TestUpstream().use { upstream ->
            val proxy = newProxy(upstream.baseUri)
            try {
                proxy.start()
                val response =
                    post(
                        proxy.port,
                        "/v1/chat/completions",
                        "{\"model\":\"gh-gpt-5.4-mini\",\"stream\":true,\"stream_options\":{\"include_usage\":true},\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}",
                        bearer = true,
                    )

                assertEquals(200, response.statusCode())
                assertTrue(
                    response
                        .headers()
                        .firstValue("Content-Type")
                        .orElse("")
                        .contains("text/event-stream"),
                )
                assertTrue(
                    response.body().contains("\"object\":\"chat.completion.chunk\""),
                    response.body(),
                )
                assertTrue(response.body().contains("hi from responses"), response.body())
                assertTrue(response.body().contains("data: [DONE]"), response.body())
                assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS)) // /models discovery
                val inference = assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                assertEquals("/responses", inference.path)
                assertTrue(inference.body.contains("\"stream\":true"), inference.body)
                assertTrue(inference.body.contains("\"model\":\"gpt-5.4-mini\""), inference.body)
            } finally {
                proxy.stop()
            }
        }
    }

    @Test
    fun bridgesMaiResponsesOnlyChatCompletionsToResponsesApi() {
        TestUpstream().use { upstream ->
            val proxy = newProxy(upstream.baseUri)
            try {
                proxy.start()
                val response =
                    post(
                        proxy.port,
                        "/v1/chat/completions",
                        "{\"model\":\"gh-mai-code-1-flash-picker\",\"temperature\":0.2,\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}",
                        bearer = true,
                    )

                assertEquals(200, response.statusCode())
                assertTrue(
                    response.body().contains("\"object\":\"chat.completion\""),
                    response.body(),
                )
                assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS)) // /models discovery
                val inference = assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                assertEquals("/responses", inference.path)
                assertTrue(
                    inference.body.contains("\"model\":\"mai-code-1-flash-picker\""),
                    inference.body,
                )
                assertFalse(inference.body.contains("\"messages\""), inference.body)
                assertFalse(inference.body.contains("\"temperature\""), inference.body)
            } finally {
                proxy.stop()
            }
        }
    }

    @Test
    fun bridgesGrokResponsesOnlyChatCompletionsAndStripsRejectedFields() {
        TestUpstream().use { upstream ->
            val proxy = newProxy(upstream.baseUri)
            try {
                proxy.start()
                val response =
                    post(
                        proxy.port,
                        "/v1/chat/completions",
                        "{\"model\":\"gh-grok-4.7\",\"temperature\":0.2,\"max_tokens\":32," +
                            "\"stop\":[\"</COMMAND>\"],\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}",
                        bearer = true,
                    )

                assertEquals(200, response.statusCode(), response.body())
                assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                val inference = assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                assertEquals("/responses", inference.path)
                assertTrue(inference.body.contains("\"model\":\"grok-4.7\""), inference.body)
                assertFalse(inference.body.contains("\"temperature\""), inference.body)
                assertFalse(inference.body.contains("max_output_tokens"), inference.body)
                assertFalse(inference.body.contains("\"stop\""), inference.body)
            } finally {
                proxy.stop()
            }
        }
    }

    @Test
    fun fitsReasoningEffortToTheLevelsCopilotListsForEachModel() {
        val catalog =
            modelsBody(
                listOf(
                    copilotModel(
                        "gemini-3.8-flash",
                        family = "gemini-flash",
                        reasoningEfforts = listOf("low", "medium", "high"),
                    ),
                    copilotModel(
                        "gpt-5.4-mini",
                        family = "gpt-mini",
                        endpoints = listOf("/chat/completions", "/responses"),
                        reasoningEfforts = listOf("medium", "high"),
                    ),
                ),
            )
        TestUpstream(modelsBodyProvider = { catalog }).use { upstream ->
            val proxy = newProxy(upstream.baseUri)
            try {
                proxy.start()
                // Gemini chat: "minimal" moves to the lowest level Copilot lists.
                val gemini =
                    post(
                        proxy.port,
                        "/v1/chat/completions",
                        "{\"model\":\"gh-gemini-3.8-flash\",\"reasoning_effort\":\"minimal\"," +
                            "\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}",
                        bearer = true,
                    )
                assertEquals(200, gemini.statusCode(), gemini.body())
                assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                val geminiUpstream = assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                assertTrue(
                    geminiUpstream.body.contains("\"reasoning_effort\":\"low\""),
                    geminiUpstream.body,
                )

                // Responses-bridged: "low" moves up to "medium" before the mapper sees it.
                val mini =
                    post(
                        proxy.port,
                        "/v1/chat/completions",
                        "{\"model\":\"gh-gpt-5.4-mini\",\"reasoning_effort\":\"low\"," +
                            "\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}",
                        bearer = true,
                    )
                assertEquals(200, mini.statusCode(), mini.body())
                val miniUpstream = assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                assertEquals("/responses", miniUpstream.path)
                assertTrue(
                    miniUpstream.body.contains("\"effort\":\"medium\""),
                    miniUpstream.body,
                )
            } finally {
                proxy.stop()
            }
        }
    }

    @Test
    fun dropsJunieFieldsCopilotChatRejects() {
        TestUpstream().use { upstream ->
            val proxy = newProxy(upstream.baseUri)
            try {
                proxy.start()
                val mini =
                    post(
                        proxy.port,
                        "/v1/chat/completions",
                        "{\"model\":\"gh-gpt-5-mini\",\"stop\":[\"</COMMAND>\"],\"reasoning_effort\":\"low\"," +
                            "\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}",
                        bearer = true,
                    )
                assertEquals(200, mini.statusCode(), mini.body())
                assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                val miniUpstream = assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                assertEquals("/chat/completions", miniUpstream.path)
                assertFalse(miniUpstream.body.contains("\"stop\""), miniUpstream.body)
                assertTrue(
                    miniUpstream.body.contains("\"reasoning_effort\":\"low\""),
                    miniUpstream.body,
                )

                val gemini =
                    post(
                        proxy.port,
                        "/v1/chat/completions",
                        "{\"model\":\"gh-gemini-3.5-flash\",\"stop\":[\"</COMMAND>\"],\"reasoning_effort\":\"low\"," +
                            "\"max_tokens\":64,\"tools\":[{\"type\":\"function\",\"function\":{\"name\":\"submit\"}}]," +
                            "\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}",
                        bearer = true,
                    )
                assertEquals(200, gemini.statusCode(), gemini.body())
                val geminiUpstream = assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                assertTrue(
                    geminiUpstream.body.contains("\"reasoning_effort\":\"low\""),
                    geminiUpstream.body,
                )
                assertTrue(geminiUpstream.body.contains("\"stop\""), geminiUpstream.body)
                assertTrue(geminiUpstream.body.contains("\"max_tokens\":2112"), geminiUpstream.body)
            } finally {
                proxy.stop()
            }
        }
    }

    @Test
    fun routesAllAdvertisedGhModelsOnChatCompletions() {
        TestUpstream().use { upstream ->
            val proxy = newProxy(upstream.baseUri)
            try {
                proxy.start()
                val modelInfoResponse = get(proxy.port, "/v1/model/info")
                assertEquals(200, modelInfoResponse.statusCode())
                val modelInfos =
                    JsonHelper.JSON.parseToJsonElement(modelInfoResponse.body())
                        .jsonObject["data"]!!
                        .jsonArray
                        .map { it.jsonObject }
                        .filter { it["id"]!!.jsonPrimitive.content.startsWith("gh-") }
                assertTrue(modelInfos.isNotEmpty())
                assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS)) // /models discovery

                for (modelInfo in modelInfos) {
                    val modelId = modelInfo["id"]!!.jsonPrimitive.content
                    val endpoints =
                        modelInfo["model_info"]!!
                            .jsonObject["supported_endpoints"]!!
                            .jsonArray
                            .map { it.jsonPrimitive.content }
                    val expectedUpstreamPath = expectedChatUpstreamPath(modelId, endpoints)

                    val response =
                        post(
                            proxy.port,
                            "/v1/chat/completions",
                            "{\"model\":\"$modelId\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}",
                            bearer = true,
                        )
                    assertEquals(
                        200,
                        response.statusCode(),
                        "model=$modelId body=${response.body()}",
                    )

                    if (modelId == "gh-auto") {
                        assertEquals("/auto", nextInferenceRequest(upstream, modelId).path)
                    }
                    val inference = nextInferenceRequest(upstream, modelId)
                    assertEquals(
                        expectedUpstreamPath,
                        inference.path,
                        "model=$modelId endpoints=$endpoints",
                    )
                    assertEquals(
                        if (modelId == "gh-auto") "auto-secret" else null,
                        inference.firstHeader("Copilot-Session-Token"),
                    )
                }
            } finally {
                proxy.stop()
            }
        }
    }

    @Test
    fun bridgesAnthropicModelsOnOpenAiChatCompletionsRoute() {
        TestUpstream().use { upstream ->
            val proxy = newProxy(upstream.baseUri)
            try {
                proxy.start()
                val response =
                    post(
                        proxy.port,
                        "/v1/chat/completions",
                        "{\"model\":\"gh-claude-haiku-4.5\",\"max_tokens\":16,\"messages\":[{\"role\":\"system\",\"content\":\"be brief\"},{\"role\":\"user\",\"content\":\"hi\"}]}",
                        bearer = true,
                    )

                assertEquals(200, response.statusCode())
                assertTrue(
                    response.body().contains("\"object\":\"chat.completion\""),
                    response.body(),
                )
                assertTrue(response.body().contains("hi from claude"), response.body())
                assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS)) // /models discovery only
                val inference = assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                assertEquals("/v1/messages", inference.path)
                assertTrue(
                    inference.body.contains("\"model\":\"claude-haiku-4.5\""),
                    inference.body,
                )
                assertTrue(inference.body.contains("\"system\":\"be brief\""), inference.body)
                assertTrue(inference.body.contains("\"max_tokens\":16"), inference.body)
                assertTrue(inference.body.contains("\"content\":\"hi\""), inference.body)
            } finally {
                proxy.stop()
            }
        }
    }

    @Test
    fun adaptsClaudeCodeCompletionsThroughExistingChatBridge() {
        for (modelId in listOf("gh-claude-haiku-4.5", "gh-claude-sonnet-4.6")) {
            TestUpstream().use { upstream ->
                val proxy =
                    newProxy(
                        upstream.baseUri,
                        completionsConfig =
                            CompletionsConfig(
                                enabled = true,
                                modelLocalId = modelId,
                                minIntervalMillis = 0,
                            ),
                    )
                try {
                    proxy.start()
                    val models = get(proxy.port, "/v1/models")
                    assertTrue(models.body().contains("qwen2.5-coder"), models.body())
                    val info =
                        JsonHelper.JSON.parseToJsonElement(get(proxy.port, "/v1/model/info").body())
                            .jsonObject["data"]!!
                            .jsonArray
                            .single { it.jsonObject["id"]!!.jsonPrimitive.content == modelId }
                            .jsonObject["model_info"]!!
                            .jsonObject
                    assertEquals("adapter", info["fim_mode"]!!.jsonPrimitive.content)
                    assertEquals("true", info["supports_fim_adapter"]!!.jsonPrimitive.content)

                    for (stream in listOf(false, true)) {
                        val response =
                            post(
                                proxy.port,
                                "/v1/completions",
                                """{"model":"qwen2.5-coder","prompt":"val greeting = \"","suffix":"\"\n","max_tokens":32,"stop":["STOP_FIM"],"stream":$stream}""",
                                bearer = true,
                            )
                        assertEquals(200, response.statusCode(), response.body())
                        val chunks =
                            if (stream) {
                                assertTrue(
                                    response.body().endsWith("data: [DONE]\n\n"),
                                    response.body(),
                                )
                                response
                                    .body()
                                    .lineSequence()
                                    .filter { it.startsWith("data: {") }
                                    .map {
                                        JsonHelper.JSON.parseToJsonElement(
                                                it.removePrefix("data: "),
                                            )
                                            .jsonObject
                                    }
                                    .toList()
                            } else {
                                listOf(
                                    JsonHelper.JSON.parseToJsonElement(response.body()).jsonObject,
                                )
                            }
                        assertTrue(
                            chunks.all {
                                it["object"]!!.jsonPrimitive.content == "text_completion"
                            },
                        )
                        assertTrue(
                            chunks.all { it["model"]!!.jsonPrimitive.content == "qwen2.5-coder" },
                        )
                        val choices = chunks.map { it["choices"]!!.jsonArray.single().jsonObject }
                        assertEquals(
                            "hi from claude",
                            choices.joinToString("") { it["text"]!!.jsonPrimitive.content },
                        )
                        assertEquals(
                            "stop",
                            choices.last()["finish_reason"]!!.jsonPrimitive.content,
                        )

                        val inference = nextInferenceRequest(upstream, modelId)
                        assertEquals("/v1/messages", inference.path)
                        val body = JsonHelper.JSON.parseToJsonElement(inference.body).jsonObject
                        assertEquals(
                            modelId.removePrefix("gh-"),
                            body["model"]!!.jsonPrimitive.content,
                        )
                        assertEquals("32", body["max_tokens"]!!.jsonPrimitive.content)
                        assertEquals(stream.toString(), body["stream"]!!.jsonPrimitive.content)
                        assertTrue(
                            body["system"]!!.jsonPrimitive.content.contains("exact text to insert"),
                        )
                        val prompt =
                            body["messages"]!!
                                .jsonArray
                                .single()
                                .jsonObject["content"]!!
                                .jsonPrimitive
                                .content
                        assertTrue(
                            prompt.contains(
                                "<code_before_cursor>\nval greeting = \"\n</code_before_cursor>",
                            ),
                            prompt,
                        )
                        assertTrue(
                            prompt.contains("<code_after_cursor>\n\"\n\n</code_after_cursor>"),
                            prompt,
                        )
                        assertTrue(
                            body["stop_sequences"]!!.jsonArray.any {
                                it.jsonPrimitive.content == "STOP_FIM"
                            },
                        )
                    }
                } finally {
                    proxy.stop()
                }
            }
        }
    }

    @Test
    fun bridgesStreamingAnthropicModelsOnOpenAiChatCompletionsRoute() {
        TestUpstream().use { upstream ->
            val proxy = newProxy(upstream.baseUri)
            try {
                proxy.start()
                val response =
                    post(
                        proxy.port,
                        "/v1/chat/completions",
                        "{\"model\":\"gh-claude-haiku-4.5\",\"stream\":true,\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}",
                        bearer = true,
                    )

                assertEquals(200, response.statusCode())
                assertTrue(
                    response
                        .headers()
                        .firstValue("Content-Type")
                        .orElse("")
                        .contains("text/event-stream"),
                )
                assertTrue(
                    response.body().contains("\"object\":\"chat.completion.chunk\""),
                    response.body(),
                )
                assertTrue(response.body().contains("hi from claude"), response.body())
                assertTrue(response.body().contains("data: [DONE]"), response.body())
                assertTrue(response.body().contains("\n\n"), response.body())
                assertFalse(response.body().contains("event: message_start"), response.body())
                assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS)) // /models discovery only
                val inference = assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                assertEquals("/v1/messages", inference.path)
                assertTrue(inference.body.contains("\"stream\":true"), inference.body)
                assertTrue(
                    inference.body.contains("\"model\":\"claude-haiku-4.5\""),
                    inference.body,
                )
            } finally {
                proxy.stop()
            }
        }
    }

    @Test
    fun bridgesStreamingAnthropicUsageWhenOpenAiClientRequestsIt() {
        TestUpstream().use { upstream ->
            val proxy = newProxy(upstream.baseUri)
            try {
                proxy.start()
                val response =
                    post(
                        proxy.port,
                        "/v1/chat/completions",
                        "{\"model\":\"gh-claude-haiku-4.5\",\"stream\":true,\"stream_options\":{\"include_usage\":true},\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}",
                        bearer = true,
                    )

                assertEquals(200, response.statusCode())
                assertTrue(response.body().contains("\"choices\":[],\"usage\":{"), response.body())
                assertTrue(response.body().contains("\"prompt_tokens\":3"), response.body())
                assertTrue(response.body().contains("\"completion_tokens\":5"), response.body())
                assertTrue(response.body().contains("data: [DONE]"), response.body())
                assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS)) // /models discovery only
                val inference = assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                assertEquals("/v1/messages", inference.path)
                assertTrue(inference.body.contains("\"stream\":true"), inference.body)
            } finally {
                proxy.stop()
            }
        }
    }

    @Test
    fun bridgesAnthropicToolCallsOnOpenAiChatCompletionsRoute() {
        TestUpstream().use { upstream ->
            val proxy = newProxy(upstream.baseUri)
            try {
                proxy.start()
                val response =
                    post(
                        proxy.port,
                        "/v1/chat/completions",
                        "{\"model\":\"gh-claude-sonnet-4.6\",\"max_tokens\":64,\"tools\":[{\"type\":\"function\",\"function\":{\"name\":\"get_weather\",\"description\":\"Get weather\",\"parameters\":{\"type\":\"object\",\"properties\":{\"city\":{\"type\":\"string\"}},\"required\":[\"city\"]}}}],\"tool_choice\":\"auto\",\"messages\":[{\"role\":\"user\",\"content\":\"Use the tool for Berlin weather.\"}]}",
                        bearer = true,
                    )

                assertEquals(200, response.statusCode())
                assertTrue(
                    response.body().contains("\"finish_reason\":\"tool_calls\""),
                    response.body(),
                )
                assertTrue(response.body().contains("\"tool_calls\""), response.body())
                assertTrue(response.body().contains("\"name\":\"get_weather\""), response.body())
                val arguments = response.body().replace(" ", "")
                assertTrue(arguments.contains("\\\"city\\\":\\\"Berlin\\\""), response.body())
                assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS)) // /models discovery
                val inference = assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                assertEquals("/v1/messages", inference.path)
                assertTrue(inference.body.contains("\"tools\""), inference.body)
                assertTrue(inference.body.contains("\"input_schema\""), inference.body)
                assertTrue(
                    inference.body.contains("\"tool_choice\":{\"type\":\"auto\"}"),
                    inference.body,
                )
            } finally {
                proxy.stop()
            }
        }
    }

    @Test
    fun omitsAnthropicToolsWhenOpenAiToolChoiceIsNone() {
        TestUpstream().use { upstream ->
            val proxy = newProxy(upstream.baseUri)
            try {
                proxy.start()
                val response =
                    post(
                        proxy.port,
                        "/v1/chat/completions",
                        "{\"model\":\"gh-claude-sonnet-4.6\",\"max_tokens\":64,\"tool_choice\":\"none\",\"tools\":[{\"type\":\"function\",\"function\":{\"name\":\"get_weather\",\"parameters\":{\"type\":\"object\"}}}],\"messages\":[{\"role\":\"user\",\"content\":\"Say hello without tools.\"}]}",
                        bearer = true,
                    )

                assertEquals(200, response.statusCode())
                assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS)) // /models discovery
                val inference = assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                assertEquals("/v1/messages", inference.path)
                assertFalse(inference.body.contains("\"tools\""), inference.body)
                assertFalse(inference.body.contains("\"tool_choice\""), inference.body)
            } finally {
                proxy.stop()
            }
        }
    }

    @Test
    fun mapsLegacyOpenAiFunctionsToAnthropicTools() {
        TestUpstream().use { upstream ->
            val proxy = newProxy(upstream.baseUri)
            try {
                proxy.start()
                val response =
                    post(
                        proxy.port,
                        "/v1/chat/completions",
                        "{\"model\":\"gh-claude-sonnet-4.6\",\"max_tokens\":64,\"functions\":[{\"name\":\"get_weather\",\"description\":\"Get weather\",\"parameters\":{\"type\":\"object\",\"properties\":{\"city\":{\"type\":\"string\"}},\"required\":[\"city\"]}}],\"function_call\":{\"name\":\"get_weather\"},\"messages\":[{\"role\":\"user\",\"content\":\"Use the tool for Berlin weather.\"}]}",
                        bearer = true,
                    )

                assertEquals(200, response.statusCode())
                assertTrue(response.body().contains("\"function_call\""), response.body())
                assertTrue(
                    response.body().contains("\"finish_reason\":\"function_call\""),
                    response.body(),
                )
                assertFalse(response.body().contains("\"tool_calls\""), response.body())
                assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS)) // /models discovery
                val inference = assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                assertEquals("/v1/messages", inference.path)
                assertTrue(inference.body.contains("\"tools\""), inference.body)
                assertTrue(inference.body.contains("\"input_schema\""), inference.body)
                assertTrue(
                    inference.body.contains(
                        "\"tool_choice\":{\"type\":\"tool\",\"name\":\"get_weather\"}",
                    ),
                    inference.body,
                )
            } finally {
                proxy.stop()
            }
        }
    }

    @Test
    fun mapsDataOpenAiImageUrlToAnthropicImageSource() {
        TestUpstream().use { upstream ->
            val proxy = newProxy(upstream.baseUri)
            try {
                proxy.start()
                val response =
                    post(
                        proxy.port,
                        "/v1/chat/completions",
                        "{\"model\":\"gh-claude-sonnet-4.6\",\"max_tokens\":64,\"messages\":[{\"role\":\"user\",\"content\":[{\"type\":\"text\",\"text\":\"describe\"},{\"type\":\"image_url\",\"image_url\":{\"url\":\"data:image/png;base64,iVBORw0KGgo=\"}}]}]}",
                        bearer = true,
                    )

                assertEquals(200, response.statusCode())
                assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS)) // /models discovery
                val inference = assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                assertEquals("/v1/messages", inference.path)
                assertTrue(inference.body.contains("\"type\":\"image\""), inference.body)
                assertTrue(
                    inference.body.contains(
                        "\"source\":{\"type\":\"base64\",\"media_type\":\"image/png\"",
                    ),
                    inference.body,
                )
                assertFalse(inference.body.contains("\"image_url\""), inference.body)
            } finally {
                proxy.stop()
            }
        }
    }

    @Test
    fun blocksLoopbackRemoteImageUrlsForClaudeBridge() {
        TestUpstream().use { upstream ->
            val proxy = newProxy(upstream.baseUri)
            try {
                proxy.start()
                val response =
                    post(
                        proxy.port,
                        "/v1/chat/completions",
                        "{\"model\":\"gh-claude-sonnet-4.6\",\"max_tokens\":64,\"messages\":[{\"role\":\"user\",\"content\":[{\"type\":\"text\",\"text\":\"describe\"},{\"type\":\"image_url\",\"image_url\":{\"url\":\"http://127.0.0.1:9/secret.png\"}}]}]}",
                        bearer = true,
                    )

                assertEquals(200, response.statusCode())
                assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS)) // /models discovery
                val inference = assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                assertEquals("/v1/messages", inference.path)
                // SSRF guard drops unsafe remote images instead of server-side fetching them.
                assertFalse(inference.body.contains("\"type\":\"image\""), inference.body)
                assertFalse(inference.body.contains("secret.png"), inference.body)
            } finally {
                proxy.stop()
            }
        }
    }

    @Test
    fun mapsOpenAiJsonResponseFormatToSystemInstruction() {
        TestUpstream().use { upstream ->
            val proxy = newProxy(upstream.baseUri)
            try {
                proxy.start()
                val response =
                    post(
                        proxy.port,
                        "/v1/chat/completions",
                        "{\"model\":\"gh-claude-sonnet-4.6\",\"max_tokens\":64,\"response_format\":{\"type\":\"json_object\"},\"messages\":[{\"role\":\"user\",\"content\":\"Return JSON.\"}]}",
                        bearer = true,
                    )

                assertEquals(200, response.statusCode())
                assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS)) // /models discovery
                val inference = assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                assertEquals("/v1/messages", inference.path)
                assertTrue(
                    inference.body.contains("Respond with a valid JSON object only"),
                    inference.body,
                )
            } finally {
                proxy.stop()
            }
        }
    }

    @Test
    fun bridgesStreamingAnthropicToolCallsOnOpenAiChatCompletionsRoute() {
        TestUpstream().use { upstream ->
            val proxy = newProxy(upstream.baseUri)
            try {
                proxy.start()
                val response =
                    post(
                        proxy.port,
                        "/v1/chat/completions",
                        "{\"model\":\"gh-claude-sonnet-4.6\",\"stream\":true,\"max_tokens\":64,\"tools\":[{\"type\":\"function\",\"function\":{\"name\":\"get_weather\",\"parameters\":{\"type\":\"object\",\"properties\":{\"city\":{\"type\":\"string\"}}}}}],\"messages\":[{\"role\":\"user\",\"content\":\"Use the tool for Berlin weather.\"}]}",
                        bearer = true,
                    )

                assertEquals(200, response.statusCode())
                assertTrue(response.body().contains("\"tool_calls\""), response.body())
                assertTrue(
                    response.body().contains("\"index\":0,\"id\":\"toolu_1\""),
                    response.body(),
                )
                assertTrue(response.body().contains("\"id\":\"toolu_1\""), response.body())
                assertTrue(response.body().contains("\"name\":\"get_weather\""), response.body())
                assertTrue(
                    response.body().contains("\"arguments\":\"{\\\"city\\\":"),
                    response.body(),
                )
                assertTrue(
                    response.body().contains("\"finish_reason\":\"tool_calls\""),
                    response.body(),
                )
                assertTrue(response.body().contains("data: [DONE]"), response.body())
                assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS)) // /models discovery
                val inference = assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                assertEquals("/v1/messages", inference.path)
                assertTrue(inference.body.contains("\"stream\":true"), inference.body)
                assertTrue(inference.body.contains("\"tools\""), inference.body)
            } finally {
                proxy.stop()
            }
        }
    }

    @Test
    fun acceptsAnthropicStyleLocalApiKeyForMessagesRoute() {
        TestUpstream().use { upstream ->
            val proxy = newProxy(upstream.baseUri)
            try {
                proxy.start()
                val response =
                    post(
                        proxy.port,
                        "/v1/messages",
                        "{\"model\":\"gh-claude-sonnet-4.6\",\"output_config\":{\"effort\":\"high\"},\"thinking\":{\"type\":\"adaptive\"},\"context_management\":{\"edits\":[]},\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}",
                        bearer = false,
                        extraHeaders = mapOf("anthropic-beta" to "effort-2025-11-24"),
                    )

                assertEquals(200, response.statusCode())
                assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS)) // /models discovery
                val inference = assertNotNull(upstream.requests.poll(2, TimeUnit.SECONDS))
                assertEquals("/v1/messages", inference.path)
                assertEquals("Bearer github-token", inference.firstHeader("Authorization"))
                assertEquals(null, inference.firstHeader("anthropic-beta"))
                assertTrue(
                    inference.body.contains("\"model\":\"claude-sonnet-4.6\""),
                    inference.body,
                )
                assertFalse(inference.body.contains("output_config"), inference.body)
                assertFalse(inference.body.contains("thinking"), inference.body)
                assertFalse(inference.body.contains("context_management"), inference.body)
            } finally {
                proxy.stop()
            }
        }
    }

    @Test
    fun modelInfoAdvertisesClaudeCompatibleMessagesEndpoint() {
        TestUpstream().use { upstream ->
            val proxy = newProxy(upstream.baseUri)
            try {
                proxy.start()
                val response = get(proxy.port, "/v1/model/info")

                assertEquals(200, response.statusCode())
                val data =
                    JsonHelper.JSON.parseToJsonElement(response.body())
                        .jsonObject["data"]!!
                        .jsonArray
                val claudeInfo =
                    data
                        .first {
                            it.jsonObject["id"]!!.jsonPrimitive.content == "gh-claude-haiku-4.5"
                        }
                        .jsonObject["model_info"]!!
                        .jsonObject
                val endpoints =
                    claudeInfo["supported_endpoints"]!!.jsonArray.map { it.jsonPrimitive.content }
                assertTrue("/v1/messages" in endpoints)
                assertTrue("/v1/chat/completions" in endpoints)
                assertTrue(
                    claudeInfo["supports_anthropic_messages"]!!.jsonPrimitive.content.toBoolean(),
                )

                val gptInfo =
                    data
                        .first { it.jsonObject["id"]!!.jsonPrimitive.content == "gh-gpt-5.4-mini" }
                        .jsonObject["model_info"]!!
                        .jsonObject
                val gptEndpoints =
                    gptInfo["supported_endpoints"]!!.jsonArray.map { it.jsonPrimitive.content }
                assertTrue("/v1/responses" in gptEndpoints)
                assertTrue("/v1/chat/completions" in gptEndpoints)
                assertFalse(
                    gptInfo["supports_anthropic_messages"]!!.jsonPrimitive.content.toBoolean(),
                )
            } finally {
                proxy.stop()
            }
        }
    }

    @Test
    fun usesPersistedCatalogAcrossProxyRestartsBeforeEvictingMissingModels() {
        val fullCatalog =
            modelsBody(
                listOf(
                    copilotModel("gpt-5-mini", family = "gpt-mini"),
                    copilotModel(
                        "gpt-5.4-mini",
                        family = "gpt-mini",
                        endpoints = listOf("/responses"),
                    ),
                ),
            )
        val reducedCatalog = modelsBody(listOf(copilotModel("gpt-5-mini", family = "gpt-mini")))
        val modelRequests = AtomicInteger()
        val retryRequests = CountDownLatch(10)
        var persistedCatalog: String? = null
        TestUpstream(
                modelsBodyProvider = {
                    val requestNumber = modelRequests.incrementAndGet()
                    if (requestNumber >= 3) retryRequests.countDown()
                    if (requestNumber == 1) fullCatalog else reducedCatalog
                },
            )
            .use { upstream ->
                val firstProxy =
                    newProxy(
                        upstream.baseUri,
                        persistentModelCacheProvider = { persistedCatalog },
                        persistentModelCacheSaver = { persistedCatalog = it },
                    )
                try {
                    firstProxy.start()
                    assertTrue(
                        "gh-gpt-5.4-mini" in modelInfoIds(get(firstProxy.port, "/v1/model/info")),
                    )
                } finally {
                    firstProxy.stop()
                }

                val restartedProxy =
                    newProxy(
                        upstream.baseUri,
                        persistentModelCacheProvider = { persistedCatalog },
                        persistentModelCacheSaver = { persistedCatalog = it },
                        missingModelRetryDelays = List(10) { Duration.ZERO },
                    )
                try {
                    restartedProxy.start()

                    assertTrue(
                        "gh-gpt-5.4-mini" in
                            modelInfoIds(get(restartedProxy.port, "/v1/model/info")),
                    )
                    assertTrue(
                        retryRequests.await(2, TimeUnit.SECONDS),
                        "background model retries did not complete",
                    )
                    assertTrue(
                        waitUntil {
                            "gh-gpt-5.4-mini" !in
                                modelInfoIds(get(restartedProxy.port, "/v1/model/info"))
                        },
                    )
                } finally {
                    restartedProxy.stop()
                }
            }
    }

    @Test
    fun stopsBackgroundRetriesWhenMissingModelReappears() {
        val fullCatalog =
            modelsBody(
                listOf(
                    copilotModel("gpt-5-mini", family = "gpt-mini"),
                    copilotModel(
                        "gpt-5.4-mini",
                        family = "gpt-mini",
                        endpoints = listOf("/responses"),
                    ),
                ),
            )
        val reducedCatalog = modelsBody(listOf(copilotModel("gpt-5-mini", family = "gpt-mini")))
        val modelRequests = AtomicInteger()
        val firstRetry = CountDownLatch(1)
        var persistedCatalog: String? = null
        TestUpstream(
                modelsBodyProvider = {
                    val requestNumber = modelRequests.incrementAndGet()
                    if (requestNumber >= 3) firstRetry.countDown()
                    when (requestNumber) {
                        1 -> fullCatalog
                        2 -> reducedCatalog
                        else -> fullCatalog
                    }
                },
            )
            .use { upstream ->
                val firstProxy =
                    newProxy(
                        upstream.baseUri,
                        persistentModelCacheProvider = { persistedCatalog },
                        persistentModelCacheSaver = { persistedCatalog = it },
                    )
                try {
                    firstProxy.start()
                    assertTrue(
                        "gh-gpt-5.4-mini" in modelInfoIds(get(firstProxy.port, "/v1/model/info")),
                    )
                } finally {
                    firstProxy.stop()
                }

                val restartedProxy =
                    newProxy(
                        upstream.baseUri,
                        persistentModelCacheProvider = { persistedCatalog },
                        persistentModelCacheSaver = { persistedCatalog = it },
                        missingModelRetryDelays = List(10) { Duration.ZERO },
                    )
                try {
                    restartedProxy.start()

                    assertTrue(
                        "gh-gpt-5.4-mini" in
                            modelInfoIds(get(restartedProxy.port, "/v1/model/info")),
                    )
                    assertTrue(
                        firstRetry.await(2, TimeUnit.SECONDS),
                        "background model retry did not run",
                    )
                    Thread.sleep(100)
                    assertEquals(3, modelRequests.get())
                } finally {
                    restartedProxy.stop()
                }
            }
    }

    @Test
    fun keepsMissingModelsWhenBackgroundRetriesCannotConfirmCatalog() {
        val fullCatalog =
            modelsBody(
                listOf(
                    copilotModel("gpt-5-mini", family = "gpt-mini"),
                    copilotModel(
                        "gpt-5.4-mini",
                        family = "gpt-mini",
                        endpoints = listOf("/responses"),
                    ),
                ),
            )
        val reducedCatalog = modelsBody(listOf(copilotModel("gpt-5-mini", family = "gpt-mini")))
        val emptyCatalog = modelsBody(emptyList())
        val modelRequests = AtomicInteger()
        val retryRequests = CountDownLatch(10)
        var persistedCatalog: String? = null
        TestUpstream(
                modelsBodyProvider = {
                    val requestNumber = modelRequests.incrementAndGet()
                    if (requestNumber >= 3) retryRequests.countDown()
                    when (requestNumber) {
                        1 -> fullCatalog
                        2 -> reducedCatalog
                        else -> emptyCatalog
                    }
                },
            )
            .use { upstream ->
                val firstProxy =
                    newProxy(
                        upstream.baseUri,
                        persistentModelCacheProvider = { persistedCatalog },
                        persistentModelCacheSaver = { persistedCatalog = it },
                    )
                try {
                    firstProxy.start()
                    assertTrue(
                        "gh-gpt-5.4-mini" in modelInfoIds(get(firstProxy.port, "/v1/model/info")),
                    )
                } finally {
                    firstProxy.stop()
                }

                val restartedProxy =
                    newProxy(
                        upstream.baseUri,
                        persistentModelCacheProvider = { persistedCatalog },
                        persistentModelCacheSaver = { persistedCatalog = it },
                        missingModelRetryDelays = List(10) { Duration.ZERO },
                    )
                try {
                    restartedProxy.start()

                    assertTrue(
                        "gh-gpt-5.4-mini" in
                            modelInfoIds(get(restartedProxy.port, "/v1/model/info")),
                    )
                    assertTrue(
                        retryRequests.await(2, TimeUnit.SECONDS),
                        "background model retries did not complete",
                    )
                    assertTrue(
                        "gh-gpt-5.4-mini" in
                            modelInfoIds(get(restartedProxy.port, "/v1/model/info")),
                    )
                } finally {
                    restartedProxy.stop()
                }
            }
    }

    private fun newProxy(
        upstreamBaseUri: URI,
        persistentModelCacheProvider: () -> String? = { null },
        persistentModelCacheSaver: (String?) -> Unit = {},
        missingModelRetryDelays: List<Duration> = emptyList(),
        modelCacheTtl: kotlin.time.Duration = 5.minutes,
        completionsConfig: CompletionsConfig = CompletionsConfig(),
    ): TestProxy {
        val provider =
            GitHubCopilotSubscriptionProxyProvider(
                accessTokenProvider = { "github-token" },
                upstreamBaseUri = upstreamBaseUri,
                persistentModelCacheProvider = persistentModelCacheProvider,
                persistentModelCacheSaver = persistentModelCacheSaver,
                missingModelRetryDelays = missingModelRetryDelays,
                modelCacheTtl = modelCacheTtl,
                requestLogDir =
                    Files.createTempDirectory("github-subscription-proxy-test-logs").toString(),
            )
        return TestProxy(
            SubscriptionProxyServer(
                port = if (completionsConfig.enabled) ServerSocket(0).use { it.localPort } else 0,
                localApiKeyProvider = { "local-key" },
                providers = { listOf(provider) },
                completionsConfig = { completionsConfig },
                requestLogDir =
                    Files.createTempDirectory("subscription-proxy-test-logs").toString(),
            ),
        )
    }

    private fun modelInfoIds(response: HttpResponse<String>): List<String> {
        return JsonHelper.JSON.parseToJsonElement(response.body())
            .jsonObject["data"]!!
            .jsonArray
            .map { it.jsonObject["id"]!!.jsonPrimitive.content }
    }

    private fun waitUntil(timeoutMillis: Long = 2_000, predicate: () -> Boolean): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (System.nanoTime() < deadline) {
            if (predicate()) return true
            Thread.sleep(10)
        }
        return predicate()
    }

    private fun expectedChatUpstreamPath(modelId: String, endpoints: List<String>): String {
        val upstreamModelId = modelId.removePrefix("gh-")
        return when {
            "/v1/messages" in endpoints -> "/v1/messages"
            "/v1/responses" in endpoints && shouldBridgeChatToResponses(upstreamModelId) ->
                "/responses"
            else -> "/chat/completions"
        }
    }

    private fun shouldBridgeChatToResponses(upstreamModelId: String): Boolean {
        if (upstreamModelId.startsWith("mai-code-") || upstreamModelId.startsWith("grok-")) {
            return true
        }
        val gptMajor =
            GPT_MAJOR_REGEX.find(upstreamModelId)?.groupValues?.getOrNull(1)?.toIntOrNull()
                ?: return false
        return gptMajor >= 5 && !upstreamModelId.startsWith("gpt-5-mini")
    }

    private fun nextInferenceRequest(upstream: TestUpstream, modelId: String): CapturedRequest {
        repeat(5) {
            val next = upstream.requests.poll(2, TimeUnit.SECONDS)
            if (next != null && next.path != "/models") {
                return next
            }
        }
        error("Timed out waiting for inference request for $modelId")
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

    private fun post(
        port: Int,
        path: String,
        body: String,
        bearer: Boolean,
        extraHeaders: Map<String, String> = emptyMap(),
    ): HttpResponse<String> {
        val builder =
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path"))
                .header("Content-Type", "application/json")
        extraHeaders.forEach { (name, value) -> builder.header(name, value) }
        if (bearer) {
            builder.header("Authorization", "Bearer local-key")
        } else {
            builder.header("x-api-key", "local-key")
        }
        return httpClient.send(
            builder.POST(HttpRequest.BodyPublishers.ofString(body)).build(),
            HttpResponse.BodyHandlers.ofString(),
        )
    }

    private class TestProxy(val server: SubscriptionProxyServer) {
        var port: Int = 0
            private set

        fun start() {
            server.start()
            port = runBlocking { server.boundPort() }
        }

        fun stop() = server.stop(gracePeriodMillis = 0)
    }

    private class TestUpstream(
        private val modelsBodyProvider: () -> String = { modelsBody(copilotModels) },
    ) : AutoCloseable {
        val requests = LinkedBlockingQueue<CapturedRequest>()
        private val server =
            HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        val baseUri: URI
        var autoBody = autoSelection(copilotModel("gpt-5-mini", "gpt-mini"))
        var autoStatus = 200
        var onAuto: () -> Unit = {}

        init {
            server.createContext("/") { exchange ->
                val body = exchange.requestBody.use { it.readBytes().toString(Charsets.UTF_8) }
                requests +=
                    CapturedRequest(
                        path = exchange.requestURI.rawPath,
                        headers = exchange.requestHeaders.mapValues { it.value.toList() },
                        body = body,
                    )
                if (exchange.requestURI.rawPath == "/image.png") {
                    val response = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47)
                    exchange.responseHeaders.set("Content-Type", "image/png")
                    exchange.sendResponseHeaders(200, response.size.toLong())
                    exchange.responseBody.use { output -> output.write(response) }
                    return@createContext
                }
                val responseBody =
                    if (exchange.requestURI.rawPath == "/models") {
                        modelsBodyProvider()
                    } else if (exchange.requestURI.rawPath == "/auto") {
                        onAuto()
                        autoBody
                    } else if (
                        exchange.requestURI.rawPath == "/responses" &&
                            body.contains("\"stream\":true")
                    ) {
                        responsesStreamBody()
                    } else if (
                        exchange.requestURI.rawPath == "/v1/messages" &&
                            body.contains("\"tools\"") &&
                            body.contains("\"stream\":true")
                    ) {
                        anthropicToolUseStreamBody()
                    } else if (
                        exchange.requestURI.rawPath == "/v1/messages" && body.contains("\"tools\"")
                    ) {
                        anthropicToolUseBody()
                    } else if (
                        exchange.requestURI.rawPath == "/v1/messages" &&
                            body.contains("\"stream\":true")
                    ) {
                        anthropicStreamBody()
                    } else if (exchange.requestURI.rawPath == "/v1/messages") {
                        anthropicMessageBody()
                    } else if (body.contains("\"stream\":true")) {
                        "data: {\"choices\":[{\"delta\":{\"role\":\"assistant\",\"content\":\"hi\"},\"index\":0}]}\n\n" +
                            "data: {\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1,\"total_tokens\":2}}\n\n" +
                            "data: [DONE]\n\n"
                    } else {
                        "{\"id\":\"ok\",\"choices\":[]}"
                    }
                val response = responseBody.toByteArray(Charsets.UTF_8)
                exchange.responseHeaders.set(
                    "Content-Type",
                    if (body.contains("\"stream\":true")) "text/event-stream"
                    else "application/json",
                )
                exchange.sendResponseHeaders(
                    if (exchange.requestURI.rawPath == "/auto") autoStatus else 200,
                    response.size.toLong(),
                )
                exchange.responseBody.use { output -> output.write(response) }
            }
            server.start()
            baseUri = URI.create("http://127.0.0.1:${server.address.port}")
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

    companion object {
        private val httpClient: HttpClient = HttpClient.newHttpClient()
        private val GPT_MAJOR_REGEX = Regex("^gpt-(\\d+)")
        private val nativeCompletionModel =
            """{"id":"gpt-41-copilot","model_picker_enabled":false,"capabilities":{"type":"completion"}}"""
        private val autoOnlyModels =
            """{"data":[$nativeCompletionModel,{"id":"mai-code-1.1-flash","model_picker_enabled":false,"policy":{"state":"enabled"},"supported_endpoints":["/responses"],"capabilities":{"type":"chat","supports":{"tool_calls":true,"vision":true}}}]}"""

        private fun autoSelection(model: String): String =
            """{"session_token":"auto-secret","expires_at":${System.currentTimeMillis() / 1000 + 86400},"selected_model":$model}"""

        // Local fixture only: production discovers models from GitHub Copilot's /models endpoint.
        private val copilotModels =
            listOf(
                copilotModel(
                    "claude-haiku-4.5",
                    family = "claude-haiku",
                    endpoints = listOf("/v1/messages"),
                ),
                copilotModel(
                    "claude-sonnet-4.5",
                    family = "claude-sonnet",
                    endpoints = listOf("/v1/messages"),
                ),
                copilotModel(
                    "claude-sonnet-4.6",
                    family = "claude-sonnet",
                    endpoints = listOf("/chat/completions", "/v1/messages"),
                ),
                copilotModel("gemini-2.5-pro", family = "gemini-pro"),
                copilotModel("gemini-3-flash-preview", family = "gemini-flash"),
                copilotModel("gemini-3.1-pro-preview", family = "gemini-pro"),
                copilotModel("gemini-3.5-flash", family = "gemini-flash"),
                copilotModel("gpt-5-mini", family = "gpt-mini"),
                copilotModel(
                    "gpt-5.3-codex",
                    family = "gpt-codex",
                    endpoints = listOf("/responses"),
                ),
                copilotModel("gpt-5.4", family = "gpt", endpoints = listOf("/responses")),
                copilotModel("gpt-5.4-mini", family = "gpt-mini", endpoints = listOf("/responses")),
                copilotModel(
                    "mai-code-1-flash-picker",
                    family = "mai",
                    endpoints = listOf("/responses"),
                    toolCalls = null,
                    maxOutputTokens = null,
                ),
                copilotModel("grok-4.7", family = "grok", endpoints = listOf("/responses")),
                copilotModel("gpt-5.5", family = "gpt", pickerEnabled = false),
                copilotModel("disabled-model", family = "test", disabled = true),
            )

        private fun modelsBody(models: List<String>): String =
            "{\"data\":[" + models.joinToString(",") + "]}"

        private fun responsesStreamBody(): String {
            return "data: {\"type\":\"response.output_text.delta\",\"delta\":\"hi from responses\"}\n\n" +
                "data: {\"type\":\"response.completed\",\"response\":{\"id\":\"resp_1\",\"status\":\"completed\",\"output\":[{\"type\":\"message\",\"role\":\"assistant\",\"content\":[{\"type\":\"output_text\",\"text\":\"hi from responses\"}]}],\"usage\":{\"input_tokens\":1,\"output_tokens\":2,\"total_tokens\":3}}}\n\n" +
                "data: [DONE]\n\n"
        }

        private fun anthropicMessageBody(): String {
            return "{\"id\":\"msg_1\",\"type\":\"message\",\"role\":\"assistant\",\"content\":[{\"type\":\"text\",\"text\":\"hi from claude\"}],\"stop_reason\":\"end_turn\",\"usage\":{\"input_tokens\":1,\"output_tokens\":2}}"
        }

        private fun anthropicToolUseBody(): String {
            return "{\"id\":\"msg_2\",\"type\":\"message\",\"role\":\"assistant\",\"content\":[{\"type\":\"tool_use\",\"id\":\"toolu_1\",\"name\":\"get_weather\",\"input\":{\"city\":\"Berlin\"}}],\"stop_reason\":\"tool_use\",\"usage\":{\"input_tokens\":1,\"output_tokens\":2}}"
        }

        private fun anthropicToolUseStreamBody(): String {
            return "event: message_start\n" +
                "data: {\"type\":\"message_start\",\"message\":{\"id\":\"msg_2\",\"type\":\"message\",\"role\":\"assistant\",\"content\":[]}}\n\n" +
                "event: content_block_start\n" +
                "data: {\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"text\",\"text\":\"\"}}\n\n" +
                "event: content_block_delta\n" +
                "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"Sure.\"}}\n\n" +
                "event: content_block_stop\n" +
                "data: {\"type\":\"content_block_stop\",\"index\":0}\n\n" +
                "event: content_block_start\n" +
                "data: {\"type\":\"content_block_start\",\"index\":1,\"content_block\":{\"type\":\"tool_use\",\"id\":\"toolu_1\",\"name\":\"get_weather\",\"input\":{}}}\n\n" +
                "event: content_block_delta\n" +
                "data: {\"type\":\"content_block_delta\",\"index\":1,\"delta\":{\"type\":\"input_json_delta\",\"partial_json\":\"{\\\"city\\\":\"}}\n\n" +
                "event: content_block_delta\n" +
                "data: {\"type\":\"content_block_delta\",\"index\":1,\"delta\":{\"type\":\"input_json_delta\",\"partial_json\":\"\\\"Berlin\\\"}\"}}\n\n" +
                "event: content_block_stop\n" +
                "data: {\"type\":\"content_block_stop\",\"index\":1}\n\n" +
                "event: message_delta\n" +
                "data: {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"tool_use\"}}\n\n" +
                "event: message_stop\n" +
                "data: {\"type\":\"message_stop\"}\n\n" +
                "data: [DONE]\n\n"
        }

        private fun anthropicStreamBody(): String {
            return "event: message_start\n" +
                "data: {\"type\":\"message_start\",\"message\":{\"id\":\"msg_1\",\"type\":\"message\",\"role\":\"assistant\",\"content\":[]}}\n\n" +
                "event: content_block_delta\n" +
                "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"hi from claude\"}}\n\n" +
                "event: message_delta\n" +
                "data: {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"end_turn\"},\"usage\":{\"input_tokens\":3,\"output_tokens\":5}}\n\n" +
                "event: message_stop\n" +
                "data: {\"type\":\"message_stop\"}\n\n" +
                "data: [DONE]\n\n"
        }

        private fun copilotModel(
            id: String,
            family: String,
            endpoints: List<String> = listOf("/chat/completions"),
            pickerEnabled: Boolean = true,
            disabled: Boolean = false,
            toolCalls: Boolean? = true,
            maxOutputTokens: Int? = 64_000,
            isDefault: Boolean = false,
            reasoningEfforts: List<String>? = null,
        ): String {
            val endpointsJson = endpoints.joinToString(prefix = "[", postfix = "]") { "\"$it\"" }
            val policy = if (disabled) ",\"policy\":{\"state\":\"disabled\"}" else ""
            val limits =
                listOfNotNull(
                        "\"max_context_window_tokens\":128000",
                        "\"max_prompt_tokens\":128000",
                        maxOutputTokens?.let { "\"max_output_tokens\":$it" },
                    )
                    .joinToString(",")
            val supports =
                listOfNotNull(
                        toolCalls?.let { "\"tool_calls\":$it" },
                        "\"vision\":true",
                        reasoningEfforts?.let { levels ->
                            "\"reasoning_effort\":[" + levels.joinToString(",") { "\"$it\"" } + "]"
                        },
                    )
                    .joinToString(",")
            return "{" +
                "\"model_picker_enabled\":$pickerEnabled," +
                "\"is_default\":$isDefault," +
                "\"id\":\"$id\"," +
                "\"name\":\"$id\"," +
                "\"version\":\"$id-2026-01-01\"," +
                "\"supported_endpoints\":$endpointsJson" +
                policy +
                "," +
                "\"capabilities\":{" +
                "\"family\":\"$family\"," +
                "\"limits\":{$limits}," +
                "\"supports\":{$supports}" +
                "}}"
        }
    }
}

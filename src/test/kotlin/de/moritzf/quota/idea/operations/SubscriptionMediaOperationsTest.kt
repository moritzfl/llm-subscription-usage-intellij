package de.moritzf.quota.idea.operations

import com.intellij.ide.passwordSafe.PasswordSafe
import com.intellij.mock.MockApplication
import com.intellij.openapi.util.Disposer
import com.sun.net.httpserver.HttpServer
import de.moritzf.quota.idea.MemoryPasswordSafe
import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.mcp.SpeechToTextProvider
import de.moritzf.quota.idea.mcp.TextToSpeechProvider
import de.moritzf.quota.idea.mcp.VisionProvider
import de.moritzf.quota.idea.mistral.MistralApiKeyStore
import de.moritzf.quota.idea.ollama.OllamaApiKeyStore
import de.moritzf.quota.idea.settings.ProviderAccount
import de.moritzf.quota.idea.settings.QuotaSettingsState
import de.moritzf.quota.mistral.MistralAudioClient
import de.moritzf.quota.mistral.MistralVisionClient
import de.moritzf.quota.ollama.OllamaWebSearchClient
import de.moritzf.quota.shared.JsonSupport
import de.moritzf.quota.supergrok.SuperGrokImagineClient
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.LinkedBlockingQueue
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.io.TempDir

class SubscriptionMediaOperationsTest {
    @Test
    fun audioPinsAllThreeOperationsToTheChosenLoginAndRejectsUnknownNames(@TempDir dir: Path) =
        withProject { settings, base, requests ->
            fun add(name: String) =
                settings.addAccount(QuotaProviderType.MISTRAL).apply {
                    id = ProviderAccount.newId()
                    this.name = name
                    MistralApiKeyStore.forAccount(id).save("$name-key")
                }
            val personal = add("personal")
            val work = add("work")
            settings.setDefaultAccount(personal.id)
            val operations =
                SubscriptionOperations(
                    mistralAudioClient =
                        MistralAudioClient(
                            voicesUri = base.resolve("voices"),
                            speechUri = base.resolve("speech"),
                            transcriptionsUri = base.resolve("transcribe"),
                        ),
                    projectBaseDirectory = { dir },
                )
            val provider = TextToSpeechProvider.MISTRAL
            fun error(body: String) =
                JsonSupport.json
                    .parseToJsonElement(body)
                    .jsonObject
                    .getValue("error")
                    .jsonPrimitive
                    .content
            assertTrue(
                "No Mistral account" in
                    error(operations.subscription_list_voices(provider, "missing")),
            )
            assertEquals(
                "Only Mistral accepts pageToken.",
                error(
                    operations.subscription_list_voices(
                        TextToSpeechProvider.MINIMAX,
                        pageToken = "next",
                    ),
                ),
            )
            assertTrue(requests.isEmpty())
            operations.subscription_list_voices(provider, "work", "next")
            assertEquals(
                "/voices?type=all&page_size=100&page_token=next" to "Bearer work-key",
                requests.remove(),
            )
            operations.subscription_text_to_speech(
                "test",
                provider,
                "test.mp3",
                "preset",
                account = work.id,
            )
            assertEquals("/speech" to "Bearer work-key", requests.remove())
            val file = dir.resolve("test.mp3")
            assertEquals(listOf<Byte>(1, 2), Files.readAllBytes(file).toList())
            val result =
                operations.subscription_speech_to_text(
                    SpeechToTextProvider.MISTRAL,
                    localFile = file.toString(),
                    account = "Work",
                )
            assertEquals("""{"text":"hello","other":42}""", result)
            assertEquals("/transcribe" to "Bearer work-key", requests.remove())
            operations.subscription_list_voices(provider)
            assertEquals(
                "/voices?type=all&page_size=100" to "Bearer personal-key",
                requests.remove(),
            )
            MistralApiKeyStore.forAccount(work.id).save(null)
            assertTrue(
                "Mistral API key missing" in
                    error(operations.subscription_list_voices(provider, work.id)),
            )
            assertTrue(requests.isEmpty(), "A pinned login must never fall back to the default key")
        }

    @Test
    fun rasterizesLocallyAndRoutesVisionFetchAndEditsToMockProviders(@TempDir dir: Path) =
        withProject { settings, base, requests ->
            val m =
                settings.addAccount(QuotaProviderType.MISTRAL).apply {
                    id = ProviderAccount.newId()
                }
            val o =
                settings.addAccount(QuotaProviderType.OLLAMA).apply { id = ProviderAccount.newId() }
            MistralApiKeyStore.forAccount(m.id).save("vision")
            OllamaApiKeyStore.forAccount(o.id).save("fetch")
            val operations =
                SubscriptionOperations(
                    accounts =
                        AccountOperations(
                            resolve = { type, _ -> ProviderAccount("a", type.id) },
                            token = { "edit" },
                        ),
                    projectBaseDirectory = { dir },
                    mistralVisionClient =
                        MistralVisionClient(chatCompletionsUri = base.resolve("vision")),
                    superGrokImagineClient = SuperGrokImagineClient(baseUri = base),
                    ollamaSearchClient =
                        object : OllamaWebSearchClient() {
                            override fun webFetch(apiKey: String, url: String): String {
                                assertEquals("fetch", apiKey)
                                return """{"links":[],"source":"$url","extra":42}"""
                            }
                        },
                )
            val svg =
                Files.writeString(
                    dir.resolve("shape.svg"),
                    """<svg xmlns="http://www.w3.org/2000/svg" width="12" height="9"><circle cx="4" cy="4" r="3"/></svg>""",
                )
            val png = dir.resolve("shape.png")
            assertTrue(
                "output_file" in operations.subscription_svg_to_png(svg.toString(), dpi = 144),
            )
            assertEquals(24, ImageIO.read(png.toFile()).width)
            val answer =
                operations.subscription_vision(
                    "Describe",
                    VisionProvider.MISTRAL,
                    localFile = png.toString(),
                    model = "vision",
                )
            assertEquals(
                "circle",
                JsonSupport.json
                    .parseToJsonElement(answer)
                    .jsonObject
                    .getValue("content")
                    .jsonPrimitive
                    .content,
            )
            assertEquals("/vision" to "Bearer vision", requests.remove())
            assertEquals(
                """{"data":[{"url":"https://example.test/out.png"}]}""",
                operations.subscription_image_edit("test", localFile = png.toString()),
            )
            assertEquals("/images/edits" to "Bearer edit", requests.remove())
            assertEquals(
                """{"links":[],"source":"https://example.test","extra":42}""",
                operations.subscription_web_fetch(url = "https://example.test"),
            )
        }

    private fun withProject(
        block: suspend (QuotaSettingsState, URI, LinkedBlockingQueue<Pair<String, String>>) -> Unit,
    ) {
        val disposable = Disposer.newDisposable()
        val app = MockApplication.setUp(disposable)
        val settings = QuotaSettingsState()
        app.registerService(QuotaSettingsState::class.java, settings)
        app.registerService(PasswordSafe::class.java, MemoryPasswordSafe())
        val requests = LinkedBlockingQueue<Pair<String, String>>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.requestBody.readBytes()
            requests +=
                exchange.requestURI.toString() to
                    exchange.requestHeaders.getFirst("Authorization").orEmpty()
            val body =
                when (exchange.requestURI.path) {
                    "/voices" -> """{"data":[]}"""
                    "/speech" -> """{"audio_data":"AQI="}"""
                    "/transcribe" -> """{"text":"hello","other":42}"""
                    "/vision" -> """{"choices":[{"message":{"content":"circle"}}]}"""
                    "/images/edits" -> """{"data":[{"url":"https://example.test/out.png"}]}"""
                    else -> "{}"
                }.toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            runBlocking {
                block(settings, URI.create("http://127.0.0.1:${server.address.port}/"), requests)
            }
        } finally {
            server.stop(0)
            Disposer.dispose(disposable)
        }
    }
}

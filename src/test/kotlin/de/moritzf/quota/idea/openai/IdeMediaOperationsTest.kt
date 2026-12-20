package de.moritzf.quota.idea.openai

import com.sun.net.httpserver.HttpServer
import de.moritzf.proxy.media.MediaOperationException
import de.moritzf.quota.idea.operations.AccountOperations
import de.moritzf.quota.idea.settings.ProviderAccount
import de.moritzf.quota.minimax.MiniMaxAudioClient
import de.moritzf.quota.minimax.MiniMaxRegionPreference
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class IdeMediaOperationsTest {
    @Test
    fun retiredSpeechModelsDoNotSendTextToAnyProvider() {
        val operations = IdeMediaOperations(codex = { error("Unexpected Codex request") })
        for (model in listOf("gpt-live-1-codex", "gpt-4o-mini-tts")) {
            val error =
                assertFailsWith<MediaOperationException> {
                    operations.synthesizeSpeech("openai", model, "Hello", null, "wav")
                }
            assertEquals("Speech synthesis is not available for openai.", error.message)
        }
    }

    @Test
    fun proxySpeechWritesThroughTheProviderClientAndReturnsTheAudio() {
        val response = """{"data":{"audio":"09080706"}}""".toByteArray()
        val paths = LinkedBlockingQueue<String>()
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/") { exchange ->
            exchange.requestBody.use { it.readBytes() }
            paths += exchange.requestURI.rawPath
            exchange.responseHeaders.set("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, response.size.toLong())
            exchange.responseBody.use { it.write(response) }
        }
        server.start()
        try {
            val operations =
                IdeMediaOperations(
                    accounts =
                        AccountOperations(
                            resolve = { type, _ -> ProviderAccount("a", type.id) },
                            miniMaxKey = { "key" },
                            miniMaxRegion = { MiniMaxRegionPreference.GLOBAL },
                        ),
                    miniMaxAudio =
                        MiniMaxAudioClient(
                            httpClient = HttpClient.newHttpClient(),
                            globalApiHost = URI.create("http://127.0.0.1:${server.address.port}/"),
                        ),
                )

            val speech =
                operations.synthesizeSpeech("minimax", "speech-2.6-turbo", "Hello", null, "mp3")

            assertEquals(byteArrayOf(9, 8, 7, 6).toList(), speech.bytes.toList())
            assertEquals("/v1/t2a_v2", paths.poll(2, TimeUnit.SECONDS))
        } finally {
            server.stop(0)
        }
    }
}

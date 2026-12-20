package de.moritzf.quota.mistral

import com.sun.net.httpserver.HttpServer
import de.moritzf.quota.shared.JsonSupport
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.io.TempDir

class MistralToolClientTest {
    @Test
    fun conversationRequestUsesWebSearchTool() {
        val json =
            MistralWebSearchClient.conversationRequestJson(
                "hello",
                "mistral-small-latest",
                premium = false,
            )
        assertTrue(json.contains("\"web_search\""))
        assertTrue(json.contains("hello"))
    }

    @Test
    fun conversationRequestCanUsePremiumSearch() {
        val json =
            MistralWebSearchClient.conversationRequestJson(
                "hello",
                "mistral-small-latest",
                premium = true,
            )
        assertTrue(json.contains("\"web_search_premium\""))
    }

    @Test
    fun imageOutputDefaultsToUniqueProjectFile() {
        val dir = Path.of("/tmp/project").toAbsolutePath().normalize()
        val default = MistralImageClient.resolveOutput(null, dir)
        assertEquals(dir, default?.parent)
        assertTrue(default!!.fileName.toString().matches(Regex("image-[0-9a-f-]{36}\\.png")))
        assertEquals(dir.resolve("out/hi.png"), MistralImageClient.resolveOutput("out/hi.png", dir))
        assertEquals(null, MistralImageClient.resolveOutput(null, null))
    }

    @Test
    fun firstToolFileIdReadsNestedConversationOutput() {
        val body =
            """
            {
              "outputs": [
                {"type": "tool.execution", "name": "image_generation"},
                {
                  "type": "message.output",
                  "content": [
                    {"type": "text", "text": "here"},
                    {"type": "tool_file", "file_id": "file-123", "file_type": "png"}
                  ]
                }
              ]
            }
            """
                .trimIndent()
        assertEquals("file-123", MistralImageClient.firstToolFileId(body))
    }

    @Test
    fun transcriptionFieldsUseFileUrlAndSegmentTimestampsForSpeakers() {
        assertEquals(
            listOf(
                "model" to "voxtral-mini-latest",
                "file_url" to "https://example.com/a.mp3",
                "language" to "en",
                "diarize" to "true",
                "timestamp_granularities" to "segment",
            ),
            MistralAudioClient.transcriptionFields(
                "voxtral-mini-latest",
                "https://example.com/a.mp3",
                "en",
                true,
            ),
        )
        assertEquals(
            listOf("model" to MistralAudioClient.DEFAULT_TRANSCRIBE_MODEL),
            MistralAudioClient.transcriptionFields(" ", null, " ", false),
        )
    }

    @Test
    fun audioUrlTranscriptionIsSentAsMultipartWithoutAFile() {
        val captured = java.util.concurrent.LinkedBlockingQueue<Pair<String, String>>()
        val server =
            com.sun.net.httpserver.HttpServer.create(
                java.net.InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), 0),
                0,
            )
        server.createContext("/") { exchange ->
            captured +=
                exchange.requestHeaders.getFirst("Content-Type") to
                    exchange.requestBody.readBytes().decodeToString()
            val body = """{"text":"hi"}""".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val result =
                MistralAudioClient(
                        transcriptionsUri =
                            java.net.URI.create("http://127.0.0.1:${server.address.port}/t"),
                    )
                    .transcribe("key", audioUrl = "https://example.com/a.mp3", diarize = true)

            assertTrue("\"hi\"" in result, result)
            val (contentType, body) = captured.poll(5, java.util.concurrent.TimeUnit.SECONDS)!!
            assertTrue(contentType.startsWith("multipart/form-data; boundary="), contentType)
            assertTrue("name=\"model\"\r\n\r\nvoxtral-mini-transcribe-3" in body, body)
            assertTrue("name=\"file_url\"\r\n\r\nhttps://example.com/a.mp3" in body, body)
            assertTrue("name=\"timestamp_granularities\"\r\n\r\nsegment" in body, body)
            assertTrue("name=\"file\"" !in body, body)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun voicesReturnNativePageAndDefaultSpeechUsesPresetSlug(@TempDir dir: Path) {
        val voices =
            """{"data":[{"slug":"voice_478","id":"v1"}],"next_page_token":"next","more":1}"""
        val requests = LinkedBlockingQueue<Pair<String, String>>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            requests +=
                exchange.requestURI.toString() to exchange.requestBody.readBytes().decodeToString()
            val body =
                (if (exchange.requestMethod == "GET") voices else """{"audio_data":"AQI="}""")
                    .toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val base = URI.create("http://127.0.0.1:${server.address.port}")
            val client =
                MistralAudioClient(
                    speechUri = base.resolve("/v1/audio/speech"),
                    voicesUri = base.resolve("/v2/audio/voices"),
                )
            assertEquals(voices, client.listVoices("key"))
            assertEquals("/v2/audio/voices?type=all&page_size=100", requests.remove().first)
            assertEquals(voices, client.listVoices("key", "a+/=&"))
            assertEquals(
                "/v2/audio/voices?type=all&page_size=100&page_token=a%2B%2F%3D%26",
                requests.remove().first,
            )
            client.synthesize("key", "Test", "speech.mp3", dir)
            assertEquals("/v2/audio/voices?type=preset&page_size=1", requests.remove().first)
            val request = JsonSupport.json.parseToJsonElement(requests.remove().second).jsonObject
            assertEquals("voice_478", request["voice_id"]?.jsonPrimitive?.content)
            assertEquals("mp3", request["response_format"]?.jsonPrimitive?.content)
            assertTrue("ref_audio" !in request)
            val clip = dir.resolve("speech.mp3")
            assertEquals(listOf<Byte>(1, 2), Files.readAllBytes(clip).toList())
            client.synthesize("key", "Test", "reference.mp3", dir, refAudioFile = clip)
            val (path, body) = requests.remove()
            assertEquals("/v1/audio/speech", path)
            val reference = JsonSupport.json.parseToJsonElement(body).jsonObject
            assertTrue("voice_id" !in reference)
            assertEquals("AQI=", reference["ref_audio"]?.jsonPrimitive?.content)
            assertFailsWith<MistralQuotaException> {
                client.synthesize("key", "Test", "bad.mp3", dir, "voice_id", clip)
            }
            assertTrue(requests.isEmpty())
        } finally {
            server.stop(0)
        }
        assertEquals("v1", MistralAudioClient.firstPresetVoiceId("""{"data":[{"id":"v1"}]}"""))
        assertEquals(null, MistralAudioClient.firstPresetVoiceId("{}"))
    }

    @Test
    fun speechOutputDefaultsToProjectSpeechFile() {
        val dir = Path.of("/tmp/project").toAbsolutePath().normalize()
        assertEquals(
            dir.resolve("out/hi.mp3"),
            MistralAudioClient.resolveOutput("out/hi.mp3", dir, "mp3"),
        )
        val default = MistralAudioClient.resolveOutput(null, dir, "wav")
        assertEquals(dir, default?.parent)
        assertTrue(default!!.fileName.toString().matches(Regex("speech-[0-9a-f-]{36}\\.wav")))
        assertEquals(null, MistralAudioClient.resolveOutput(null, null, "mp3"))
    }

    @Test
    fun writeMarkdownPersistsImagesInIsolatedFolderAndRewritesLinks() {
        val dir = Files.createTempDirectory("mistral-ocr")
        val markdownFile = dir.resolve("doc.md")
        val png = Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3, 4))
        val body =
            """
            {
              "pages": [
                {
                  "markdown": "Hello ![img-0.jpeg](img-0.jpeg)",
                  "images": [{"id": "img-0.jpeg", "image_base64": "$png"}]
                }
              ]
            }
        """
                .trimIndent()

        val result = MistralOcrClient.writeMarkdown(body, markdownFile, includeImages = true)

        assertEquals(markdownFile.toString(), result.outputFile)
        assertEquals(1, result.pages)
        val image = Path.of(result.imageFiles.single())
        assertEquals(dir, image.parent.parent)
        assertTrue(image.parent.fileName.toString().startsWith("doc-images-"))
        assertEquals(
            "Hello ![img-0.jpeg](${image.parent.fileName}/${image.fileName})",
            Files.readString(markdownFile),
        )
        assertTrue(Files.size(image) > 0)
    }

    @Test
    fun writeMarkdownAcceptsDataUriAndIgnoresPathTraversalIds() {
        val dir = Files.createTempDirectory("mistral-ocr-uri")
        val markdownFile = dir.resolve("doc.md")
        val png = Base64.getEncoder().encodeToString(byteArrayOf(9, 8, 7))
        val body =
            """
            {
              "pages": [
                {
                  "markdown": "A ![img-0.jpeg](img-0.jpeg)",
                  "images": [
                    {"id": "../img-0.jpeg", "image_base64": "data:image/jpeg;base64,$png"},
                    {"id": "..", "image_base64": "$png"}
                  ]
                }
              ]
            }
        """
                .trimIndent()

        val result = MistralOcrClient.writeMarkdown(body, markdownFile, includeImages = true)

        val image = Path.of(result.imageFiles.single())
        assertEquals(dir, image.parent.parent)
        assertEquals(byteArrayOf(9, 8, 7).toList(), Files.readAllBytes(image).toList())
        assertEquals(
            "A ![img-0.jpeg](${image.parent.fileName}/${image.fileName})",
            Files.readString(markdownFile),
        )
    }

    @Test
    fun imageFileNameKeepsApiBasename() {
        assertEquals("img-0.jpeg", MistralOcrClient.imageFileName("img-0.jpeg"))
        assertEquals("img-0.jpeg", MistralOcrClient.imageFileName("../img-0.jpeg"))
        assertEquals(null, MistralOcrClient.imageFileName(".."))
        assertEquals(null, MistralOcrClient.imageFileName("  "))
    }

    @Test
    fun defaultMarkdownOutputSitsBesideLocalFile() {
        val pdf = Path.of("/tmp/ticket.pdf")
        assertEquals(Path.of("/tmp/ticket.md"), MistralOcrClient.defaultMarkdownOutput(pdf))
        assertEquals(null, MistralOcrClient.defaultMarkdownOutput(null))
    }

    @Test
    fun ocrRequestDisablesBlockPayload() {
        val json =
            MistralOcrClient.ocrRequestJson(
                "mistral-ocr-latest",
                MistralOcrDocumentDto(type = "file", fileId = "file-1"),
                includeImageBase64 = true,
            )
        assertTrue("\"include_blocks\": false" in json)
        assertTrue("\"include_image_base64\": true" in json)
        assertTrue("\"file_id\": \"file-1\"" in json)
        assertTrue("document_url" !in json)
    }

    @Test
    fun writeMarkdownAcceptsNullImages() {
        val dir = Files.createTempDirectory("mistral-ocr-null-images")
        val markdownFile = dir.resolve("doc.md")
        val body = """{"pages":[{"markdown":"Hi","images":null}]}"""
        val result = MistralOcrClient.writeMarkdown(body, markdownFile, includeImages = true)
        assertEquals(1, result.pages)
        assertEquals(emptyList(), result.imageFiles)
        assertEquals("Hi", Files.readString(markdownFile))
    }

    @Test
    fun mistralErrorDetailReadsMessageAndNestedError() {
        assertEquals("bad file", MistralOcrClient.mistralErrorDetail("""{"message":"bad file"}"""))
        assertEquals(
            "nope",
            MistralOcrClient.mistralErrorDetail("""{"error":{"message":"nope"}}"""),
        )
        assertEquals(
            "invalid",
            MistralOcrClient.mistralErrorDetail("""{"detail":[{"msg":"invalid"}]}"""),
        )
        assertEquals(null, MistralOcrClient.mistralErrorDetail("not-json"))
    }
}

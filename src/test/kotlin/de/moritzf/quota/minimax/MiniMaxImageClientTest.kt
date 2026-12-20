package de.moritzf.quota.minimax

import com.sun.net.httpserver.HttpServer
import de.moritzf.quota.shared.JsonSupport
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.LinkedBlockingQueue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.io.TempDir

class MiniMaxImageClientTest {
    @Test
    fun routesH3AndLegacyModelsAndDownloadsOnlyTheRequestedFile(@TempDir dir: Path) {
        val requests = LinkedBlockingQueue<Pair<String, String>>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val host = URI.create("http://127.0.0.1:${server.address.port}")
        val page = """{"data":[{"url":"$host/image.png"}],"metadata":{"width":512}}"""
        val legacy = """{"data":{"image_urls":["$host/image.png"]}}"""
        server.createContext("/") { exchange ->
            val path = exchange.requestURI.path
            requests += path to exchange.requestBody.readBytes().decodeToString()
            val body =
                when (path) {
                    "/v1/image_generation" -> legacy.toByteArray()
                    "/image.png" -> byteArrayOf(1, 2, 3)
                    else -> page.toByteArray()
                }
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val client = MiniMaxImageClient(globalApiHost = host, cnApiHost = host)
            assertFailsWith<MiniMaxQuotaException> {
                client.generateImage("key", MiniMaxRegion.GLOBAL, "test", "../outside.png", dir)
            }
            assertTrue(requests.isEmpty())
            client.generateImage("key", MiniMaxRegion.GLOBAL, "test", "nested/a.png", dir)
            val (path, body) = requests.remove()
            assertEquals("/v1/images/generations", path)
            val request = JsonSupport.json.parseToJsonElement(body).jsonObject
            assertEquals("MiniMax-H3-Image", request.getValue("model").jsonPrimitive.content)
            assertEquals("png", request.getValue("output_format").jsonPrimitive.content)
            assertFalse("response_format" in request)
            assertEquals("/image.png", requests.remove().first)
            assertEquals(
                listOf<Byte>(1, 2, 3),
                Files.readAllBytes(dir.resolve("nested/a.png")).toList(),
            )
            assertEquals(
                page,
                client.generateImage(
                    "key",
                    MiniMaxRegion.CN,
                    "test",
                    model = "MiniMax-H3-Image-Highspeed",
                ),
            )
            assertEquals("/v1/images/generations", requests.remove().first)
            assertEquals(
                legacy,
                client.generateImage("key", MiniMaxRegion.GLOBAL, "test", model = "image-01"),
            )
            val (oldPath, oldBody) = requests.remove()
            assertEquals("/v1/image_generation", oldPath)
            assertEquals(
                "url",
                JsonSupport.json
                    .parseToJsonElement(oldBody)
                    .jsonObject
                    .getValue("response_format")
                    .jsonPrimitive
                    .content,
            )
            assertTrue(requests.isEmpty())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun firstImageUrlReadsDataArray() {
        assertEquals(
            "https://cdn.example.com/a.png",
            MiniMaxImageClient.firstImageUrl(
                """{"data":{"image_urls":["https://cdn.example.com/a.png"]},"base_resp":{"status_code":0}}""",
            ),
        )
    }

    @Test
    fun checkBaseRespThrowsOnProviderError() {
        assertFailsWith<MiniMaxQuotaException> {
            MiniMaxImageClient.checkBaseResp(
                """{"base_resp":{"status_code":1004,"status_msg":"auth"}}""",
            )
        }
    }
}

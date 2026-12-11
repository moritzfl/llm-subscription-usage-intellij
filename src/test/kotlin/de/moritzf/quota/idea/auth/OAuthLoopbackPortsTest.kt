package de.moritzf.quota.idea.auth

import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlinx.coroutines.runBlocking

class OAuthLoopbackPortsTest {
    @Test
    fun choosesAnAvailableRegisteredPortAndAcceptsOnlyTheRootCallback() = runBlocking {
        val first = availableAdjacentPorts()
        first.use { reserved ->
            val port = reserved.localPort
            val config =
                OAuthClientConfig(
                    clientId = "test-client",
                    authorizationEndpoint = "https://example.test/authorize",
                    tokenEndpoint = "https://example.test/token",
                    redirectUri = "http://localhost:$port",
                    originator = "test",
                    scopes = "openid",
                    callbackPort = port,
                    callbackPorts = port..port + 1,
                    callbackAtRoot = true,
                    includeResponseType = false,
                )
            val flow = OAuthLoginFlow.start(config)
            try {
                assertEquals(port + 1, flow.config.callbackPort)
                assertEquals("http://localhost:${port + 1}", flow.config.redirectUri)
                val query = OAuthLoginFlow.parseQuery(URI(flow.authorizationUrl).rawQuery)
                assertEquals(flow.config.redirectUri, query["redirect_uri"])
                assertFalse(query.containsKey("response_type"))
                assertEquals(
                    listOf(
                        "client_id",
                        "scope",
                        "state",
                        "code_challenge",
                        "code_challenge_method",
                        "redirect_uri",
                    ),
                    URI(flow.authorizationUrl).rawQuery.split('&').map { it.substringBefore('=') },
                )
                val http = HttpClient.newHttpClient()
                fun get(path: String): Int =
                    http
                        .send(
                            HttpRequest.newBuilder()
                                .uri(URI("http://localhost:${port + 1}$path"))
                                .GET()
                                .build(),
                            HttpResponse.BodyHandlers.discarding(),
                        )
                        .statusCode()
                assertEquals(404, get("/favicon.ico"))
                val ipv6 = runCatching { InetAddress.getByName("::1") }.getOrNull()
                if (ipv6 != null && NetworkInterface.getByInetAddress(ipv6) != null) {
                    val ping =
                        HttpRequest.newBuilder()
                            .uri(URI("http://[::1]:${port + 1}/auth/ping"))
                            .GET()
                            .build()
                    assertEquals(
                        200,
                        http.send(ping, HttpResponse.BodyHandlers.discarding()).statusCode(),
                    )
                }
                assertEquals(200, get("/?code=test-code&state=${flow.expectedState}"))
                assertEquals("test-code", flow.waitForCallback().code)
            } finally {
                flow.stopServerNow()
            }
        }
    }

    private fun availableAdjacentPorts(): ServerSocket {
        repeat(100) {
            val first = ServerSocket(0, 0, InetAddress.getLoopbackAddress())
            if (first.localPort < 65535) {
                val second = runCatching {
                    ServerSocket(first.localPort + 1, 0, InetAddress.getLoopbackAddress())
                }
                    .getOrNull()
                if (second != null) {
                    second.close()
                    return first
                }
            }
            first.close()
        }
        return assertNotNull(null, "Could not reserve adjacent loopback ports")
    }
}

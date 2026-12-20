package de.moritzf.quota.jetbrains

import com.sun.net.httpserver.HttpServer
import de.moritzf.quota.shared.JsonSupport
import de.moritzf.quota.shared.auth.OAuthCredentials
import java.net.InetSocketAddress
import java.net.URI
import java.net.URLDecoder
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class JetBrainsNativeQuotaClientTest {
    private data class Request(
        val path: String,
        val method: String,
        val body: String,
        val authorization: String?,
        val grazie: String?,
    )

    @Test
    fun onlyRejectionsOfLoginCredentialsAllowRecoveryAndSensitiveBodiesStayPrivate() {
        var path = "/oauth2/token"
        var status = 400
        var error = "invalid_grant"
        withServer(
            CopyOnWriteArrayList(),
            { request ->
                when (request.path) {
                    path -> status to """{"error":"$error","private":"test-only"}"""
                    "/oauth2/token" -> 200 to """{"access_token":"test-management"}"""
                    "/user-management/api/ai-access-options" ->
                        200 to
                            """{"aiAccessOptions":[{"aiAccessEnabled":true,"licenseId":"one"}]}"""
                    "/auth/jetbrains-jwt/provide-access/license/v2" ->
                        200 to """{"token":"test-license"}"""
                    else -> error("Unexpected ${request.path}")
                }
            },
        ) { base ->
            val client = client(base)
            fun failure() =
                assertFailsWith<JetBrainsQuotaException> {
                    client.fetchQuota(credentials(), null)
                }
            val rejected = failure()
            assertEquals(
                JetBrainsQuotaException.Credential.REFRESH_TOKEN,
                rejected.rejectedCredential,
            )
            assertNull(rejected.rawBody)
            error = "invalid_scope"
            assertNull(failure().rejectedCredential)
            path = "/auth/jetbrains-jwt/provide-access/license/v2"
            status = 401
            val identity = failure()
            assertEquals(JetBrainsQuotaException.Credential.ID_TOKEN, identity.rejectedCredential)
            assertNull(identity.rawBody)
            for (code in listOf(403, 429, 503)) {
                status = code
                assertNull(failure().rejectedCredential)
            }
            path = "/user/v5/quota/get"
            status = 401
            val quota = failure()
            assertNull(quota.rejectedCredential)
            assertTrue(quota.rawBody!!.contains("invalid_scope"))
        }
    }

    @Test
    fun licensePreservesProviderSectionsWhenOptionalRefillFails() {
        val requests = CopyOnWriteArrayList<Request>()
        withServer(
            requests,
            { request ->
                when (request.path) {
                    "/oauth2/token" -> 200 to """{"access_token":"management-token"}"""
                    "/user-management/api/ai-access-options" ->
                        200 to
                            """{"aiAccessOptions":[{"type":"license","aiAccessEnabled":true,"licenseId":"license-1","name":"Pro","future":42}],"other":"kept"}"""
                    "/auth/jetbrains-jwt/provide-access/license/v2" ->
                        200 to """{"token":"grazie-secret"}"""
                    "/user/v5/quota/get" ->
                        200 to
                            """{"current":{"current":{"amount":"200000"},"maximum":{"amount":"1000000"}},"future_pool":{"available":77}}"""
                    "/user/v5/quota/metadata/refill" ->
                        503 to """{"message":"temporarily unavailable","extra":5}"""
                    else -> error("Unexpected ${request.path}")
                }
            },
        ) { base ->
            val quota = client(base).fetchQuota(credentials(), null)
            assertEquals(2.0, quota.period?.used)
            assertEquals(8.0, quota.period?.remaining)
            assertEquals("Pro", quota.accessName)
            assertTrue(quota.warnings.isNotEmpty())
            val raw = JsonSupport.json.parseToJsonElement(quota.rawJson!!).jsonObject
            assertEquals(
                77,
                raw["quota"]!!
                    .jsonObject["future_pool"]!!
                    .jsonObject["available"]!!
                    .jsonPrimitive
                    .content
                    .toInt(),
            )
            assertEquals(
                "kept",
                raw["access_options"]!!.jsonObject["other"]!!.jsonPrimitive.content,
            )
            assertTrue(raw.containsKey("refill_error"))
            assertFalse(quota.rawJson!!.contains("grazie-secret"))
            assertEquals(listOf("POST", "GET", "POST", "POST", "POST"), requests.map { it.method })
            assertEquals("Bearer identity-value", requests[2].authorization)
            assertEquals("grazie-secret", requests[3].grazie)
            assertEquals("{}", requests[3].body)
        }
    }

    @Test
    fun workspaceRetriesWithoutOrganizationAndKeepsQuotaAndRefill() {
        val requests = CopyOnWriteArrayList<Request>()
        var refusal = 403 to """{"error":"rejected"}"""
        withServer(
            requests,
            { request ->
                when (request.path) {
                    "/oauth2/token" -> {
                        val form = parseForm(request.body)
                        when (form["audience"]) {
                            "jcp-user-management" ->
                                200 to """{"access_token":"management-token"}"""
                            "org-service" -> 200 to """{"access_token":"org-token"}"""
                            "ai-access" ->
                                if (form.containsKey("org_id")) refusal
                                else 200 to """{"access_token":"seat-token"}"""
                            else -> error("Unexpected audience")
                        }
                    }
                    "/user-management/api/ai-access-options" ->
                        200 to
                            """{"aiAccessOptions":[{"type":"workspace","aiAccessEnabled":true,"workspaceId":"workspace-1","orgId":"org-1","workspaceName":"Work"}]}"""
                    "/org/orgsuserinfo" -> 200 to """{"signed":"abcdefgh.ijklmnop.signature"}"""
                    "/quota/api/quota/get" ->
                        200 to """{"current":{"current":250000,"maximum":1000000},"unknown":true}"""
                    "/quota/api/quota/refill" ->
                        200 to """{"current":{"next":1793491199999},"extra":"retained"}"""
                    else -> error("Unexpected ${request.path}")
                }
            },
        ) { base ->
            val quota = client(base).fetchQuota(credentials(), "workspace:workspace-1")
            assertEquals(2.5, quota.period?.used)
            assertEquals(7.5, quota.period?.remaining)
            val exchanges =
                requests.filter { it.path == "/oauth2/token" }.map { parseForm(it.body) }
            val seat = exchanges.filter { it["audience"] == "ai-access" }
            assertEquals(2, seat.size)
            assertEquals("org-1", seat[0]["org_id"])
            assertFalse(seat[1].containsKey("org_id"))
            assertEquals("abcdefgh.ijklmnop.signature", seat[1]["orgs_user_info"])
            assertEquals("Bearer seat-token", requests.last().authorization)
            assertTrue(quota.rawJson!!.contains("\"unknown\":true"))
            assertTrue(quota.rawJson!!.contains("\"extra\":\"retained\""))
            for (status in listOf(400, 401)) {
                requests.clear()
                refusal = status to """{"error":"invalid_grant"}"""
                val failure =
                    assertFailsWith<JetBrainsQuotaException> {
                        client(base).fetchQuota(credentials(), "workspace:workspace-1")
                    }
                assertEquals(
                    JetBrainsQuotaException.Credential.REFRESH_TOKEN,
                    failure.rejectedCredential,
                )
                assertEquals(1, requests.count { it.body.contains("audience=ai-access") })
            }
            assertFalse(quota.rawJson!!.contains("seat-token"))
        }
    }

    @Test
    fun rateLimitIsNotMistakenForPartialRefillAndMultipleSourcesRequireChoice() {
        val requests = CopyOnWriteArrayList<Request>()
        var multiple = false
        withServer(
            requests,
            { request ->
                when (request.path) {
                    "/oauth2/token" -> 200 to """{"access_token":"management-token"}"""
                    "/user-management/api/ai-access-options" ->
                        200 to
                            if (multiple)
                                """{"aiAccessOptions":[{"aiAccessEnabled":true,"licenseId":"one"},{"aiAccessEnabled":true,"licenseId":"two"}]}"""
                            else
                                """{"aiAccessOptions":[{"aiAccessEnabled":true,"licenseId":"one"}]}"""
                    "/auth/jetbrains-jwt/provide-access/license/v2" ->
                        200 to """{"token":"grazie-secret"}"""
                    "/user/v5/quota/get" -> 200 to """{"current":{"current":1,"maximum":10}}"""
                    "/user/v5/quota/metadata/refill" -> 429 to """{"error":"rate limited"}"""
                    else -> error("Unexpected")
                }
            },
        ) { base ->
            val client = client(base)
            val limited =
                assertFailsWith<JetBrainsQuotaException> { client.fetchQuota(credentials(), null) }
            assertEquals(429, limited.statusCode)
            val raw = JsonSupport.json.parseToJsonElement(limited.rawBody!!).jsonObject
            assertTrue(raw.containsKey("access_options"))
            assertTrue(raw.containsKey("quota"))
            assertTrue(raw.containsKey("refill_error"))
            multiple = true
            val failure =
                assertFailsWith<JetBrainsQuotaException> { client.fetchQuota(credentials(), null) }
            assertTrue(failure.message!!.contains("Select"))
        }
    }

    private fun credentials() =
        OAuthCredentials(
            accessToken = "access-value",
            refreshToken = "refresh-value",
            idToken = "identity-value",
        )

    private fun client(base: URI) =
        JetBrainsNativeQuotaClient(
            tokenUri = base.resolve("/oauth2/token"),
            cloudUri = base,
            aiUri = base,
        )

    private fun parseForm(value: String): Map<String, String> =
        value.split('&').associate {
            val parts = it.split('=', limit = 2)
            URLDecoder.decode(parts[0], Charsets.UTF_8) to
                URLDecoder.decode(parts.getOrElse(1) { "" }, Charsets.UTF_8)
        }

    private fun withServer(
        requests: MutableList<Request>,
        handler: (Request) -> Pair<Int, String>,
        test: (URI) -> Unit,
    ) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val request =
                Request(
                    exchange.requestURI.path,
                    exchange.requestMethod,
                    exchange.requestBody.readBytes().toString(Charsets.UTF_8),
                    exchange.requestHeaders.getFirst("Authorization"),
                    exchange.requestHeaders.getFirst("Grazie-Authenticate-JWT"),
                )
            requests += request
            val (status, body) = handler(request)
            val bytes = body.toByteArray()
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            test(URI("http://127.0.0.1:${server.address.port}"))
        } finally {
            server.stop(0)
        }
    }
}

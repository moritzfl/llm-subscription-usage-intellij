package de.moritzf.quota.kimi

import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.util.ArrayDeque
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KimiQuotaClientTest {
    @Test
    fun parseQuotaUsesRatioWindowsInsteadOfAccompanyingLegacyCounters() {
        // MoonshotAI/kimi-code packages/oauth/src/managed-usage.ts, afd95f64.
        val quota =
            KimiQuotaClient.parseQuota(
                """{
              "usages": {
                "limit_5h": {"used_ratio":0.25,"reset_time":"2026-10-13T12:00:00Z"},
                "limit_7d": {"used_ratio":"0.4","reset_time":"2026-10-20T00:00:00Z"},
                "limit_month_total": {"used_ratio":1,"reset_time":"2026-11-01T00:00:00Z"},
                "limit_month_code": {"used_ratio":0.6}
              },
              "usage": {"limit":"100","remaining":"0"},
              "limits": [{"window":{"duration":300,"timeUnit":"TIME_UNIT_MINUTE"},
                "detail":{"limit":"100","remaining":"0"}}]
            }""",
            )

        val session = assertNotNull(quota.sessionUsage)
        assertEquals(25.0, session.usagePercent)
        assertEquals(18_000_000, session.periodDurationMs)
        assertEquals("2026-10-13T12:00:00Z", session.resetsAt.toString())
        assertEquals(40.0, assertNotNull(quota.weeklyUsage).usagePercent)
        assertEquals(604_800_000, quota.weeklyUsage.periodDurationMs)
        val monthly = assertNotNull(quota.monthlyUsage)
        assertEquals(100.0, monthly.usagePercent)
        assertEquals("2026-11-01T00:00:00Z", monthly.resetsAt.toString())
        assertNull(quota.totalUsage)
        assertEquals(3, quota.windows().size)
        assertEquals(monthly, quota.primaryWindow())
        assertEquals(1.0, quota.usageFraction())
        assertEquals(
            mapOf("session" to 0.25, "weekly" to 0.4, "monthly" to 1.0),
            quota.activityWindows(),
        )
    }

    @Test
    fun parseQuotaKeepsUsableRatioWindowsWhenOtherEntriesAreInvalid() {
        val quota =
            KimiQuotaClient.parseQuota(
                """{"usages":{
              "limit_5h":{"used_ratio":"unknown"},
              "limit_7d":{"used_ratio":-1},
              "limit_month_total":{"used_ratio":0.6,"reset_time":"invalid"}
            }}""",
            )

        assertNull(quota.sessionUsage)
        assertNull(quota.weeklyUsage)
        assertEquals(60.0, assertNotNull(quota.monthlyUsage).usagePercent)
        assertNull(quota.monthlyUsage.resetsAt)
        assertTrue(quota.hasUsageState())
        assertEquals(quota.monthlyUsage, quota.primaryWindow())
    }

    @Test
    fun parseQuotaDoesNotFallBackToCountedUsageWhenRatioMapIsEmpty() {
        val quota =
            KimiQuotaClient.parseQuota("""{"usages":{},"usage":{"limit":"100","remaining":"0"}}""")

        assertFalse(quota.hasUsageState())
    }

    @Test
    fun parseQuotaExtractsSessionAndTotalUsage() {
        val body =
            """
            {
              "usage": {"limit":"100", "remaining":"74", "resetTime":"2026-02-11T17:32:50.757941Z"},
              "limits": [{
                "window": {"duration":300, "timeUnit":"TIME_UNIT_MINUTE"},
                "detail": {"limit":"100", "remaining":"85", "resetTime":"2026-02-07T12:32:50.757941Z"}
              }],
              "user": {"membership": {"level":"LEVEL_INTERMEDIATE"}}
            }
            """
                .trimIndent()

        val quota = KimiQuotaClient.parseQuota(body)

        assertEquals("Kimi Code Intermediate", quota.plan)
        val session = assertNotNull(quota.sessionUsage)
        assertEquals(15, session.used)
        assertEquals(100, session.limit)
        assertEquals(15.0, session.usagePercent)
        assertEquals(18_000_000, session.periodDurationMs)
        val total = assertNotNull(quota.totalUsage)
        assertEquals(26, total.used)
    }

    @Test
    fun counterReplacesARatioThatMissesAnExhaustedWindow() {
        // Real contradictory response from CodexBar issue #4306.
        val quota =
            KimiQuotaClient.parseQuota(
                """{"limits":[{"window":{"duration":300,"timeUnit":"TIME_UNIT_MINUTE"},
                  "detail":{"limit":"100","used":"100","resetTime":"2026-10-06T13:23:46.915474Z"}}],
                 "usages":{"limit_5h":{"used_ratio":0,"reset_time":"2026-10-06T13:23:46Z"},
                  "limit_month_total":{"used_ratio":0.5531,"reset_time":"2026-10-22T14:26:29Z"},
                  "limit_month_code":{"used_ratio":0,"reset_time":"2026-10-22T14:26:29Z"}}}""",
            )

        assertEquals(100.0, quota.sessionUsage?.usagePercent)
        assertEquals(100, quota.sessionUsage?.used)
        assertEquals(55.31, quota.monthlyUsage!!.usagePercent, 0.0001)
        assertNull(quota.weeklyUsage)
    }

    @Test
    fun ratioStaysWhenTheCounterIsNotTheSameWindow() {
        fun quota(detail: String, ratio: String = "0.1") =
            KimiQuotaClient.parseQuota(
                """{"limits":[{"window":{"duration":300,"timeUnit":"TIME_UNIT_MINUTE"},"detail":$detail}],
                 "usages":{"limit_5h":{"used_ratio":$ratio,"reset_time":"2026-10-06T13:00:00Z"}}}""",
            )

        // Resets more than two seconds apart, a lower count, and unreadable counts keep the ratio.
        assertEquals(
            10.0,
            quota("""{"limit":100,"used":90,"resetTime":"2026-10-06T13:00:03Z"}""")
                .sessionUsage
                ?.usagePercent,
        )
        assertEquals(
            10.0,
            quota("""{"limit":100,"used":5,"resetTime":"2026-10-06T13:00:00Z"}""")
                .sessionUsage
                ?.usagePercent,
        )
        assertEquals(
            10.0,
            quota("""{"limit":100,"resetTime":"2026-10-06T13:00:00Z"}""")
                .sessionUsage
                ?.usagePercent,
        )
        assertEquals(
            90.0,
            quota("""{"limit":100,"remaining":10,"reset_at":"2026-10-06T13:00:01Z"}""")
                .sessionUsage
                ?.usagePercent,
        )
    }

    @Test
    fun countersPreferUsedAndMarkUnreadableCountsUnreported() {
        val usedOnly = KimiQuotaClient.parseQuota("""{"usage":{"limit":"100","used":"19"}}""")
        val numeric = KimiQuotaClient.parseQuota("""{"usage":{"limit":200,"remaining":50}}""")
        val unreadable = KimiQuotaClient.parseQuota("""{"usage":{"limit":"100"}}""")
        val validZero =
            KimiQuotaClient.parseQuota("""{"usage":{"limit":"100","remaining":"100"}}""")

        assertEquals(19.0, usedOnly.totalUsage?.usagePercent)
        assertEquals(true, usedOnly.totalUsage?.reported)
        assertEquals(150, numeric.totalUsage?.used)
        assertEquals(75.0, numeric.totalUsage?.usagePercent)
        assertEquals(0.0, unreadable.totalUsage?.usagePercent)
        assertEquals(false, unreadable.totalUsage?.reported)
        assertEquals(0.0, validZero.totalUsage?.usagePercent)
        assertEquals(true, validZero.totalUsage?.reported)
    }

    @Test
    fun readsTheMonthlyCodeShareAndTheBoosterWallet() {
        val quota =
            KimiQuotaClient.parseQuota(
                """{"usages":{
                  "limit_5h":{"used_ratio":0.3,"reset_time":"2026-09-11T18:00:00Z"},
                  "limit_month_total":{"used_ratio":0.4,"reset_time":"2026-10-01T00:00:00Z"},
                  "limit_month_code":{"used_ratio":"0.25","reset_time":"2026-10-01T00:00:00Z"}},
                 "boosterWallet":{
                  "balance":{"type":"BOOSTER","amount":"20000000000","amountLeft":"10000000000"},
                  "monthlyChargeLimitEnabled":true,
                  "monthlyChargeLimit":{"currency":"USD","priceInCents":"20000"},
                  "monthlyUsed":{"currency":"USD","priceInCents":"5000"}}}""",
            )

        assertEquals(25.0, quota.monthlyCodeUsage?.usagePercent)
        assertEquals(0.4, quota.usageFraction(), "the code share is not a separate limit")
        assertEquals(
            KimiExtraUsage(
                balanceCents = 10_000,
                usedCents = 5_000,
                limitCents = 20_000,
                limitEnabled = true,
                currency = "USD",
            ),
            quota.extraUsage,
        )
        assertEquals(25.0, quota.extraUsage?.usagePercent)
    }

    @Test
    fun boosterWalletEdgeCases() {
        val tiny =
            KimiQuotaClient.parseQuota(
                """{"usages":{},"boosterWallet":{"balance":{"type":"BOOSTER","amount":"500000","amountLeft":"1"},
                  "monthlyChargeLimitEnabled":false,"monthlyUsed":{"currency":"CNY","priceInCents":"0"}}}""",
            )
        val plan =
            KimiQuotaClient.parseQuota(
                """{"usages":{},"boosterWallet":{"balance":{"type":"PLAN"}}}""",
            )
        val empty =
            KimiQuotaClient.parseQuota(
                """{"usages":{},"boosterWallet":{"balance":{"type":"BOOSTER","amount":"0"}}}""",
            )

        assertEquals(KimiExtraUsage(balanceCents = 1, currency = "CNY"), tiny.extraUsage)
        assertNull(tiny.extraUsage?.usagePercent, "no enabled cap")
        assertNull(plan.extraUsage)
        assertNull(empty.extraUsage)
    }

    @Test
    fun parseQuotaReportsInvalidPayload() {
        val body = "not json"

        val exception = assertFailsWith<KimiQuotaException> { KimiQuotaClient.parseQuota(body) }

        assertEquals("Could not parse usage data.", exception.message)
        assertEquals(body, exception.rawBody)
    }

    @Test
    fun fetchQuotaRefreshesCredentialsAndRetriesAfterUnauthorizedResponse() {
        TestKimiServer(
                usageResponses =
                    listOf(
                        401 to "{\"error\":\"expired\"}",
                        200 to
                            """
                            {
                              "usage": {"limit":"100", "remaining":"90"},
                              "limits": [],
                              "user": {"membership": {"level":"LEVEL_PREMIUM"}}
                            }
                            """
                                .trimIndent(),
                    ),
                tokenBody =
                    """
                    {
                      "access_token": "fresh-token",
                      "refresh_token": "refresh-2",
                      "expires_in": 3600
                    }
                    """
                        .trimIndent(),
            )
            .use { server ->
                val client =
                    KimiQuotaClient(
                        httpClient = httpClient,
                        usageEndpoint = server.baseUri.resolve("/usage"),
                        tokenEndpoint = server.baseUri.resolve("/token"),
                    )

                val result =
                    client.fetchQuota(
                        KimiCredentials(
                            accessToken = "stale-token",
                            refreshToken = "refresh-1",
                            expiresAtEpochSeconds = 9_999_999_999.0,
                        ),
                    )

                assertEquals("Kimi Code Premium", result.quota.plan)
                assertEquals("fresh-token", result.credentials.accessToken)
                assertEquals("refresh-2", result.credentials.refreshToken)
                val firstUsage = assertNotNull(server.requests.poll(2, TimeUnit.SECONDS))
                assertEquals("/usage", firstUsage.path)
                assertEquals("Bearer stale-token", firstUsage.firstHeader("Authorization"))
                val tokenRequest = assertNotNull(server.requests.poll(2, TimeUnit.SECONDS))
                assertEquals("/token", tokenRequest.path)
                assertTrue(tokenRequest.body.contains("refresh_token=refresh-1"))
                val retryUsage = assertNotNull(server.requests.poll(2, TimeUnit.SECONDS))
                assertEquals("/usage", retryUsage.path)
                assertEquals("Bearer fresh-token", retryUsage.firstHeader("Authorization"))
            }
    }

    private class TestKimiServer(
        usageResponses: List<Pair<Int, String>>,
        private val tokenBody: String,
        private val tokenStatus: Int = 200,
    ) : AutoCloseable {
        val requests = LinkedBlockingQueue<CapturedRequest>()
        private val queuedUsageResponses = ArrayDeque(usageResponses)
        private val server =
            HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        val baseUri: URI

        init {
            server.createContext("/") { exchange ->
                val requestBody =
                    exchange.requestBody.use { it.readBytes().toString(Charsets.UTF_8) }
                requests +=
                    CapturedRequest(
                        path = exchange.requestURI.rawPath,
                        headers = exchange.requestHeaders.mapValues { it.value.toList() },
                        body = requestBody,
                    )

                val (status, body) =
                    when (exchange.requestURI.rawPath) {
                        "/usage" -> nextUsageResponse()
                        "/token" -> tokenStatus to tokenBody
                        else -> 404 to "{}"
                    }
                val response = body.toByteArray(Charsets.UTF_8)
                exchange.responseHeaders.set("Content-Type", "application/json")
                exchange.sendResponseHeaders(status, response.size.toLong())
                exchange.responseBody.use { output -> output.write(response) }
            }
            server.start()
            baseUri = URI.create("http://127.0.0.1:${server.address.port}")
        }

        private fun nextUsageResponse(): Pair<Int, String> {
            if (queuedUsageResponses.size > 1) {
                return queuedUsageResponses.removeFirst()
            }
            return queuedUsageResponses.firstOrNull() ?: (500 to "{}")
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

    private companion object {
        val httpClient: HttpClient = HttpClient.newHttpClient()
    }
}

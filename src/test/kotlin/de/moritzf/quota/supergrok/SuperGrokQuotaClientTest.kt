package de.moritzf.quota.supergrok

import java.net.Authenticator
import java.net.CookieHandler
import java.net.ProxySelector
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpHeaders
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.Optional
import java.util.concurrent.CompletableFuture
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

class SuperGrokQuotaClientTest {
    @Test
    fun parseQuotaPrefersCurrentCreditPeriodOverDeprecatedBillingDates() {
        // xai-org/grok-build extensions/billing.rs specifies currentPeriod precedence.
        val quota =
            SuperGrokQuotaClient.parseQuota(
                """{"config":{
              "creditUsagePercent":25,
              "currentPeriod":{"type":"USAGE_PERIOD_TYPE_WEEKLY","start":"2026-10-13T00:00:00Z","end":"2026-10-20T00:00:00Z"},
              "billingPeriodStart":"2026-10-01T00:00:00Z",
              "billingPeriodEnd":"2026-11-01T00:00:00Z"
            }}""",
            )

        assertEquals(Instant.parse("2026-10-20T00:00:00Z"), quota.creditUsage?.resetsAt)
        assertEquals(604_800_000, quota.creditUsage?.periodDurationMs)
    }

    @Test
    fun parseQuotaKeepsDeprecatedBillingDatesWhenCurrentPeriodIsAbsent() {
        val quota =
            SuperGrokQuotaClient.parseQuota(
                """{"config":{
              "monthlyLimit":{"val":2000},"used":{"val":500},
              "billingPeriodStart":"2026-10-01T00:00:00Z",
              "billingPeriodEnd":"2026-11-01T00:00:00Z"
            }}""",
            )

        assertEquals(25.0, quota.creditUsage?.usagePercent)
        assertEquals(Instant.parse("2026-11-01T00:00:00Z"), quota.creditUsage?.resetsAt)
        assertEquals(2_678_400_000, quota.creditUsage?.periodDurationMs)
    }

    @Test
    fun parseQuotaExtractsWeeklyCreditsAndPlan() {
        val fetchedAt = Instant.parse("2026-07-10T12:00:00Z")
        val quota =
            SuperGrokQuotaClient.parseQuota(
                weeklyBillingJson = BILLING_WEEKLY_RESPONSE,
                settingsJson = SETTINGS_RESPONSE,
                fetchedAt = fetchedAt,
            )

        assertEquals("SuperGrok Heavy", quota.plan)
        assertEquals("xai-oauth-cli-proxy", quota.authSource)
        assertEquals(fetchedAt, quota.fetchedAt)
        assertEquals(0L, quota.onDemandCap)
        assertTrue(quota.isUnifiedBilling)
        assertEquals("USAGE_PERIOD_TYPE_WEEKLY", quota.periodType)
        val usage = quota.creditUsage ?: error("credit usage missing")
        assertEquals("Weekly credits", usage.label)
        assertEquals(100.0, usage.usagePercent)
        assertEquals(Instant.parse("2026-07-14T16:34:03.633192+00:00"), usage.resetsAt)
    }

    @Test
    fun parseQuotaReportsChangedBillingPayload() {
        val exception =
            assertFailsWith<SuperGrokQuotaException> {
                SuperGrokQuotaClient.parseQuota(weeklyBillingJson = """{"ok":true}""")
            }

        assertEquals("Grok billing response changed.", exception.message)
    }

    @Test
    fun parseQuotaInfersZeroPercentWhenUsageMissingButPeriodKnown() {
        val quota =
            SuperGrokQuotaClient.parseQuota(weeklyBillingJson = BILLING_CONFIG_ONLY_RESPONSE)

        val usage = quota.creditUsage ?: error("credit usage missing")
        assertEquals(0.0, usage.usagePercent)
        assertEquals(false, usage.reported)
        assertEquals("Weekly credits", usage.label)
        assertEquals(Instant.parse("2026-07-21T16:34:03.633192+00:00"), usage.resetsAt)
        assertTrue(quota.isUnifiedBilling)
        assertEquals("USAGE_PERIOD_TYPE_WEEKLY", quota.periodType)
    }

    @Test
    fun parseQuotaIgnoresMalformedOptionalFieldsInWrappedBillingPayload() {
        val quota = SuperGrokQuotaClient.parseQuota(weeklyBillingJson = WRAPPED_BILLING_RESPONSE)

        val usage = quota.creditUsage ?: error("credit usage missing")
        assertEquals(0.0, usage.usagePercent)
        assertEquals(false, usage.reported)
        assertTrue(quota.isUnifiedBilling)
        assertEquals("USAGE_PERIOD_TYPE_WEEKLY", quota.periodType)
    }

    @Test
    fun parseQuotaMarksReportedUsageWhenPercentPresent() {
        val quota = SuperGrokQuotaClient.parseQuota(weeklyBillingJson = BILLING_WEEKLY_RESPONSE)
        assertEquals(true, quota.creditUsage?.reported)
        assertEquals(100.0, quota.creditUsage?.usagePercent)
    }

    @Test
    fun parseQuotaFallsBackToProductUsagePercent() {
        val quota =
            SuperGrokQuotaClient.parseQuota(weeklyBillingJson = BILLING_PRODUCT_USAGE_ONLY_RESPONSE)
        assertEquals(16.0, quota.creditUsage?.usagePercent)
        assertEquals("Weekly credits", quota.creditUsage?.label)
    }

    @Test
    fun productSharesAddUpWhenTheTotalIsMissing() {
        val quota =
            SuperGrokQuotaClient.parseQuota(
                """{"config":{"currentPeriod":{"type":"USAGE_PERIOD_TYPE_WEEKLY","start":"2026-09-20T18:42:45.537749+00:00","end":"2026-09-27T18:42:45.537749+00:00"},
                "productUsage":[{"product":"GrokChat","usagePercent":4.0},{"product":"GrokBuild","usagePercent":2.0}]}}""",
            )

        assertEquals(6.0, quota.creditUsage?.usagePercent)
        assertEquals(2, quota.productUsage.size)
    }

    @Test
    fun incompleteProductSharesDoNotBecomeReportedZero() {
        val quota =
            SuperGrokQuotaClient.parseQuota(
                """{"config":{"currentPeriod":{"type":"USAGE_PERIOD_TYPE_WEEKLY","start":"2026-09-20T18:42:45.537749+00:00","end":"2026-09-27T18:42:45.537749+00:00"},
                "productUsage":[{"product":"GrokChat","usagePercent":4.0},{"product":"GrokBuild"}]}}""",
            )

        assertEquals(false, quota.creditUsage?.reported)
        assertTrue(quota.productUsage.isEmpty())
        assertNull(quota.usageFraction())
    }

    @Test
    fun missingUsedIsUnreportedAndBadSharesFallBackToValidCounts() {
        val missing =
            SuperGrokQuotaClient.parseQuota(
                """{"config":{"currentPeriod":{"end":"2026-09-27T18:42:45.537749+00:00"},"monthlyLimit":100}}""",
            )
        val explicitZero =
            SuperGrokQuotaClient.parseQuota(
                """{"config":{"used":0,"monthlyLimit":100}}""",
            )
        val countFallback =
            SuperGrokQuotaClient.parseQuota(
                """{"config":{"used":25,"monthlyLimit":100,"productUsage":[{"product":"GrokChat"}]}}""",
            )

        assertEquals(false, missing.creditUsage?.reported)
        assertNull(missing.usageFraction())
        assertEquals(true, explicitZero.creditUsage?.reported)
        assertEquals(0.0, explicitZero.creditUsage?.usagePercent)
        assertEquals(true, countFallback.creditUsage?.reported)
        assertEquals(25.0, countFallback.creditUsage?.usagePercent)
        assertTrue(countFallback.productUsage.isEmpty())
    }

    @Test
    fun readsPrepaidBalancePayAsYouGoAndTheProductBreakdown() {
        val quota =
            SuperGrokQuotaClient.parseQuota(
                """{"config":{
                  "currentPeriod":{"type":"USAGE_PERIOD_TYPE_WEEKLY","start":"2026-09-20T18:42:45.537749+00:00","end":"2026-09-27T18:42:45.537749+00:00"},
                  "creditUsagePercent":100,"onDemandCap":{"val":5000},"onDemandUsed":{"val":"1000"},
                  "productUsage":[{"product":"GrokChat","usagePercent":60.0},{"product":"GrokBuild","usagePercent":40.0}],
                  "isUnifiedBillingUser":true,"prepaidBalance":{"val":-1446}}}""",
            )
        val empty =
            SuperGrokQuotaClient.parseQuota(
                """{"config":{"creditUsagePercent":6,"prepaidBalance":{},"onDemandCap":{"val":0},
                  "productUsage":[{"product":"GrokChat","usagePercent":40.0}]}}""",
            )

        assertEquals(1446L, quota.prepaidBalance, "top-ups are stored as negative cents")
        assertEquals(5000L, quota.onDemandCap)
        assertEquals(1000L, quota.onDemandUsed)
        assertEquals(
            listOf(
                SuperGrokProductUsage("GrokChat", 60.0),
                SuperGrokProductUsage("GrokBuild", 40.0),
            ),
            quota.productUsage,
        )
        assertEquals(0L, empty.prepaidBalance)
        assertEquals(null, empty.onDemandUsed, "no pay as you go without a cap")
        assertTrue(empty.productUsage.isEmpty(), "a breakdown that does not add up is dropped")
    }

    @Test
    fun autoTopUpRuleIsReadOnlyWhenEnabled() {
        assertEquals(
            SuperGrokAutoTopUp(2000, 500, 10000),
            SuperGrokQuotaClient.parseAutoTopUp(
                """{"rule":{"enabled":true,"topupAmount":{"val":2000},"maxAmountPerMonth":{"val":10000},"minBeforeHittingSl":{"val":500}}}""",
            ),
        )
        for (json in
            listOf(
                "{}",
                """{"rule":null}""",
                """{"rule":{"topupAmount":{"val":500},"minBeforeHittingSl":{}}}""",
                "null",
                null,
            )) {
            assertEquals(null, SuperGrokQuotaClient.parseAutoTopUp(json), json)
        }
    }

    @Test
    fun unifiedPercentOnlyWindowIsNotExhaustedAtLowUsage() {
        val window =
            SuperGrokUsageWindow(
                label = "Weekly credits",
                used = 0,
                limit = 0,
                usagePercent = 7.0,
            )
        assertEquals(false, window.isExhausted())
        assertEquals(true, window.copy(usagePercent = 100.0).isExhausted())
        assertEquals(
            true,
            SuperGrokUsageWindow(used = 10, limit = 10, usagePercent = 50.0).isExhausted(),
        )
    }

    @Test
    fun fetchQuotaUsesWeeklyBillingEndpointAndSettings() {
        val httpClient =
            FakeHttpClient(
                FakeResponseSpec(BILLING_WEEKLY_RESPONSE),
                FakeResponseSpec(SETTINGS_RESPONSE),
            )
        val client = SuperGrokQuotaClient(httpClient, URI.create("https://grok.test/v1/"))

        val quota = client.fetchQuota("token-123")

        assertEquals("SuperGrok Heavy", quota.plan)
        assertEquals(
            listOf(
                "https://grok.test/v1/billing?format=credits",
                "https://grok.test/v1/settings",
                "https://grok.test/v1/auto-topup-rule",
                SuperGrokQuotaClient.DEFAULT_RESET_LIST_URI.toString(),
            ),
            httpClient.requests.map { it.uri().toString() },
        )
        httpClient.requests.take(2).forEach { request ->
            assertEquals(
                "Bearer token-123",
                request.headers().firstValue("Authorization").orElse(null),
            )
            assertEquals(
                "xai-grok-cli",
                request.headers().firstValue("X-XAI-Token-Auth").orElse(null),
            )
            assertEquals("application/json", request.headers().firstValue("Accept").orElse(null))
        }
        assertEquals(
            "Bearer token-123",
            httpClient.requests[3].headers().firstValue("Authorization").orElse(null),
        )
        assertEquals(
            "application/grpc-web+proto",
            httpClient.requests[3].headers().firstValue("Content-Type").orElse(null),
        )
        assertTrue(quota.rawJson?.contains("\"billing\"") == true)
        assertTrue(quota.rawJson?.contains("\"settings\"") == true)
        assertTrue(quota.resetTokens.isEmpty())
    }

    @Test
    fun fetchQuotaAttachesUnexpiredResetTokens() {
        val expiresAt = Clock.System.now() + 1.days
        val httpClient =
            FakeHttpClient(
                FakeResponseSpec(BILLING_WEEKLY_RESPONSE),
                FakeResponseSpec(SETTINGS_RESPONSE),
                resetListBody =
                    SuperGrokResetCodec.encodeTokens(
                        listOf(SuperGrokResetToken(tokenId = "restok_test", expiresAt = expiresAt)),
                    ),
            )
        val client = SuperGrokQuotaClient(httpClient, URI.create("https://grok.test/v1/"))

        val quota = client.fetchQuota("token-123")

        assertEquals(
            listOf(SuperGrokResetToken(tokenId = "restok_test", expiresAt = expiresAt)),
            quota.resetTokens,
        )
        assertTrue(quota.rawJson?.contains("restok_test") == true)
    }

    @Test
    fun redeemResetPostsTokenId() {
        val httpClient =
            FakeHttpClient(resetRedeemBody = SuperGrokResetCodec.encodeTokens(emptyList()))
        val client = SuperGrokQuotaClient(httpClient, URI.create("https://grok.test/v1/"))

        val remaining = client.redeemReset("token-123", "restok_test")

        assertEquals(emptyList(), remaining)
        val request = httpClient.requests.single()
        assertEquals(
            SuperGrokQuotaClient.DEFAULT_RESET_REDEEM_URI.toString(),
            request.uri().toString(),
        )
        assertEquals("Bearer token-123", request.headers().firstValue("Authorization").orElse(null))
        assertEquals(
            "application/grpc-web+proto",
            request.headers().firstValue("Content-Type").orElse(null),
        )
        assertEquals(
            SuperGrokResetCodec.redeemRequestFrame("restok_test").toList(),
            request.readBody().toList(),
        )
    }

    @Test
    fun fetchQuotaRejectsMissingTokenBeforeNetworkCall() {
        val httpClient = FakeHttpClient(FakeResponseSpec(BILLING_WEEKLY_RESPONSE))
        val client = SuperGrokQuotaClient(httpClient, URI.create("https://grok.test/v1/"))

        val exception = assertFailsWith<SuperGrokQuotaException> { client.fetchQuota(" ") }

        assertEquals("Grok login required. Log in from SuperGrok settings.", exception.message)
        assertEquals(emptyList(), httpClient.requests)
    }

    @Test
    fun fetchQuotaTreatsAuthRejectionAsExpiredLogin() {
        val client =
            SuperGrokQuotaClient(
                FakeHttpClient(FakeResponseSpec("""{"error":"forbidden"}""", status = 403)),
                URI.create("https://grok.test/v1/"),
            )

        val exception = assertFailsWith<SuperGrokQuotaException> { client.fetchQuota("token-123") }

        assertEquals(
            "Grok auth expired. Log in to SuperGrok again from settings.",
            exception.message,
        )
        assertEquals(403, exception.statusCode)
    }

    private data class FakeResponseSpec(val body: String, val status: Int = 200)

    private class FakeHttpClient(
        private vararg val responses: FakeResponseSpec,
        private val resetListBody: ByteArray = SuperGrokResetCodec.emptyRequestFrame(),
        private val resetRedeemBody: ByteArray = SuperGrokResetCodec.emptyRequestFrame(),
    ) : HttpClient() {
        val requests = mutableListOf<HttpRequest>()
        private var index = 0

        override fun <T : Any?> send(
            request: HttpRequest,
            responseBodyHandler: HttpResponse.BodyHandler<T>,
        ): HttpResponse<T> {
            requests.add(request)
            val path = request.uri().path
            if (path.endsWith("GetRemainingResets") || path.endsWith("RedeemReset")) {
                val body = if (path.endsWith("RedeemReset")) resetRedeemBody else resetListBody
                @Suppress("UNCHECKED_CAST")
                return FakeResponse(body, 200, request) as HttpResponse<T>
            }
            val response = responses.getOrElse(index) { responses.last() }
            index++
            @Suppress("UNCHECKED_CAST")
            return FakeResponse(response.body, response.status, request) as HttpResponse<T>
        }

        override fun <T : Any?> sendAsync(
            request: HttpRequest,
            responseBodyHandler: HttpResponse.BodyHandler<T>,
        ): CompletableFuture<HttpResponse<T>> = throw UnsupportedOperationException()

        override fun <T : Any?> sendAsync(
            request: HttpRequest,
            responseBodyHandler: HttpResponse.BodyHandler<T>,
            pushPromiseHandler: HttpResponse.PushPromiseHandler<T>,
        ): CompletableFuture<HttpResponse<T>> = throw UnsupportedOperationException()

        override fun cookieHandler(): Optional<CookieHandler> = Optional.empty()

        override fun connectTimeout(): Optional<java.time.Duration> = Optional.empty()

        override fun followRedirects(): Redirect = Redirect.NEVER

        override fun proxy(): Optional<ProxySelector> = Optional.empty()

        override fun sslContext(): SSLContext = SSLContext.getDefault()

        override fun sslParameters(): SSLParameters = SSLParameters()

        override fun authenticator(): Optional<Authenticator> = Optional.empty()

        override fun version(): Version = Version.HTTP_1_1

        override fun executor(): Optional<java.util.concurrent.Executor> = Optional.empty()
    }

    private class FakeResponse<T>(
        private val body: T,
        private val status: Int,
        private val request: HttpRequest,
    ) : HttpResponse<T> {
        override fun statusCode(): Int = status

        override fun request(): HttpRequest = request

        override fun previousResponse(): Optional<HttpResponse<T>> = Optional.empty()

        override fun headers(): HttpHeaders = HttpHeaders.of(emptyMap()) { _, _ -> true }

        override fun body(): T = body

        override fun sslSession(): Optional<SSLSession> = Optional.empty()

        override fun uri(): URI = request.uri()

        override fun version(): HttpClient.Version = HttpClient.Version.HTTP_1_1
    }

    private fun HttpRequest.readBody(): ByteArray {
        val publisher = bodyPublisher().orElseThrow()
        val stream = java.io.ByteArrayOutputStream()
        val latch = java.util.concurrent.CountDownLatch(1)
        publisher.subscribe(
            object : java.util.concurrent.Flow.Subscriber<java.nio.ByteBuffer> {
                override fun onSubscribe(subscription: java.util.concurrent.Flow.Subscription) {
                    subscription.request(Long.MAX_VALUE)
                }

                override fun onNext(item: java.nio.ByteBuffer) {
                    val bytes = ByteArray(item.remaining())
                    item.get(bytes)
                    stream.write(bytes)
                }

                override fun onError(throwable: Throwable) {
                    latch.countDown()
                    throw throwable
                }

                override fun onComplete() {
                    latch.countDown()
                }
            },
        )
        latch.await()
        return stream.toByteArray()
    }

    private companion object {
        private val BILLING_WEEKLY_RESPONSE =
            """
            {
              "config": {
                "currentPeriod": {
                  "type": "USAGE_PERIOD_TYPE_WEEKLY",
                  "start": "2026-07-07T16:34:03.633192+00:00",
                  "end": "2026-07-14T16:34:03.633192+00:00"
                },
                "creditUsagePercent": 100.0,
                "onDemandCap": {"val": 0},
                "onDemandUsed": {"val": 0},
                "isUnifiedBillingUser": true,
                "billingPeriodStart": "2026-07-07T16:34:03.633192+00:00",
                "billingPeriodEnd": "2026-07-14T16:34:03.633192+00:00"
              }
            }
            """
                .trimIndent()

        private val BILLING_CONFIG_ONLY_RESPONSE =
            """
            {
              "config": {
                "currentPeriod": {
                  "type": "USAGE_PERIOD_TYPE_WEEKLY",
                  "start": "2026-07-14T16:34:03.633192+00:00",
                  "end": "2026-07-21T16:34:03.633192+00:00"
                },
                "onDemandCap": {"val": 0},
                "onDemandUsed": {"val": 0},
                "isUnifiedBillingUser": true,
                "billingPeriodStart": "2026-07-14T16:34:03.633192+00:00",
                "billingPeriodEnd": "2026-07-21T16:34:03.633192+00:00"
              }
            }
            """
                .trimIndent()

        private val BILLING_PRODUCT_USAGE_ONLY_RESPONSE =
            """
            {
              "config": {
                "currentPeriod": {
                  "type": "USAGE_PERIOD_TYPE_WEEKLY",
                  "start": "2026-07-14T16:34:03.633192+00:00",
                  "end": "2026-07-21T16:34:03.633192+00:00"
                },
                "productUsage": [{"product": "Api", "usagePercent": 16.0}],
                "isUnifiedBillingUser": true,
                "billingPeriodStart": "2026-07-14T16:34:03.633192+00:00",
                "billingPeriodEnd": "2026-07-21T16:34:03.633192+00:00"
              }
            }
            """
                .trimIndent()

        private val WRAPPED_BILLING_RESPONSE =
            """
            {
              "authSource": "xai-oauth-cli-proxy",
              "billing": {
                "config": {
                  "currentPeriod": {
                    "type": "USAGE_PERIOD_TYPE_WEEKLY",
                    "start": "2026-07-14T16:34:03.633192+00:00",
                    "end": "2026-07-21T16:34:03.633192+00:00"
                  },
                  "onDemandCap": {"val": "not-a-number"},
                  "isUnifiedBillingUser": true,
                  "billingPeriodStart": "2026-07-14T16:34:03.633192+00:00",
                  "billingPeriodEnd": "2026-07-21T16:34:03.633192+00:00"
                }
              },
              "settings": {"future_field": ["ignored"]}
            }
            """
                .trimIndent()

        private val SETTINGS_RESPONSE =
            """
            {
              "subscription_tier_display": "SuperGrok Heavy"
            }
            """
                .trimIndent()
    }
}

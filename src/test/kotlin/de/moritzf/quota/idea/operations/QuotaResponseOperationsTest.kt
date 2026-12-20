package de.moritzf.quota.idea.operations

import com.intellij.ide.passwordSafe.PasswordSafe
import com.intellij.mock.MockApplication
import com.intellij.openapi.util.Disposer
import com.sun.net.httpserver.HttpServer
import de.moritzf.quota.claude.ClaudeQuota
import de.moritzf.quota.idea.MemoryPasswordSafe
import de.moritzf.quota.idea.common.CachedQuotaProvider
import de.moritzf.quota.idea.common.JetBrainsQuotaProvider
import de.moritzf.quota.idea.common.LiteLlmQuotaProvider
import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.common.QuotaUsageService
import de.moritzf.quota.idea.compatible.CompatibleApiKeyStore
import de.moritzf.quota.idea.settings.ProviderAccount
import de.moritzf.quota.idea.settings.QuotaSettingsState
import de.moritzf.quota.idea.ui.indicator.JetBrainsUi
import de.moritzf.quota.idea.ui.indicator.ProviderAuthState
import de.moritzf.quota.jetbrains.JetBrainsCreditPool
import de.moritzf.quota.jetbrains.JetBrainsQuota
import de.moritzf.quota.jetbrains.JetBrainsQuotaException
import de.moritzf.quota.shared.JsonSupport
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class QuotaResponseOperationsTest {
    @Test
    fun liteLlmRateLimitPreservesTheLastNativeKeyInfoAndKeepsDiagnosticsLocal() {
        val good = """{"info":{"spend":3,"max_budget":20,"future_limit":{"remaining":7}}}"""
        val limited = """{"detail":"retry later"}"""
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        var call = 0
        server.createContext("/key/info") { exchange ->
            val ok = call++ == 1
            val body = (if (ok) good else limited).toByteArray()
            exchange.sendResponseHeaders(if (ok) 200 else 429, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        val settings = QuotaSettingsState()
        val account =
            settings.addAccount(QuotaProviderType.LITELLM).apply {
                id = ProviderAccount.newId()
                setExtra(
                    ProviderAccount.EXTRA_COMPATIBLE_BASE_URL,
                    "http://127.0.0.1:${server.address.port}/v1",
                )
            }
        val provider = LiteLlmQuotaProvider(account.id)
        val service =
            QuotaUsageService(
                providers = listOf(provider),
                settingsProvider = { settings },
                updatePublisher = {},
                scheduleOnInit = false,
            )
        val disposable = Disposer.newDisposable()
        val app = MockApplication.setUp(disposable)
        app.registerService(QuotaSettingsState::class.java, settings)
        app.registerService(QuotaUsageService::class.java, service)
        app.registerService(PasswordSafe::class.java, MemoryPasswordSafe())
        server.start()
        try {
            CompatibleApiKeyStore.forAccount(account.id).save("test-key")
            val operations = SubscriptionOperations()
            fun read() =
                JsonSupport.json
                    .parseToJsonElement(operations.quotaResult(provider.type, account.id))
                    .jsonObject
            assertEquals(setOf("error"), read().keys)
            assertEquals(JsonSupport.json.parseToJsonElement(good), read())
            val stale = read()
            assertEquals(
                "rate_limited",
                stale.getValue("stale").jsonObject.getValue("reason").jsonPrimitive.content,
            )
            assertEquals(JsonSupport.json.parseToJsonElement(good), stale.getValue("response"))
            assertFalse("retry later" in stale.toString())
            assertEquals(limited, provider.getLastRawJson())
        } finally {
            server.stop(0)
            service.dispose()
            Disposer.dispose(disposable)
        }
    }

    @Test
    fun jetBrainsMcpNeverExportsRateLimitBodyAndPreservesNativeFields() {
        val settings = QuotaSettingsState()
        val account =
            settings.addAccount(QuotaProviderType.JETBRAINS).apply {
                setExtra(ProviderAccount.EXTRA_JETBRAINS_METHOD, "login")
            }
        val good = """{"quota":{"future_pool":{"available":42}},"refill":{"next":123}}"""
        var step = 0
        val provider =
            JetBrainsQuotaProvider(
                accountId = account.id,
                account = { account },
                login = {
                    if (step++ != 1)
                        throw JetBrainsQuotaException(
                            "rate limited",
                            429,
                            """{"private_error":"limit body"}""",
                        )
                    JetBrainsQuota(
                        "login",
                        period = JetBrainsCreditPool(1.0, 10.0, 9.0),
                        fetchedAt = kotlin.time.Instant.parse("2026-10-22T13:51:46Z"),
                        rawJson = good,
                    )
                },
            )
        val service =
            QuotaUsageService(
                providers = listOf(provider),
                settingsProvider = { settings },
                updatePublisher = {},
                scheduleOnInit = false,
            )
        val disposable = Disposer.newDisposable()
        val app = MockApplication.setUp(disposable)
        app.registerService(QuotaSettingsState::class.java, settings)
        app.registerService(QuotaUsageService::class.java, service)
        try {
            val operations = SubscriptionOperations()
            val first = operations.quotaResult(provider.type)
            assertFalse(first.contains("private_error"))
            assertEquals(
                "rate limited",
                JsonSupport.json
                    .parseToJsonElement(first)
                    .jsonObject["error"]!!
                    .jsonPrimitive
                    .content,
            )
            assertEquals(good, operations.quotaResult(provider.type))
            assertEquals(ProviderAuthState.AUTHENTICATED, JetBrainsUi.authState(account.id))
            val stale =
                JsonSupport.json
                    .parseToJsonElement(operations.quotaResult(provider.type))
                    .jsonObject
            assertEquals(
                "rate_limited",
                stale["stale"]!!.jsonObject["reason"]!!.jsonPrimitive.content,
            )
            assertEquals(
                "42",
                stale["response"]!!
                    .jsonObject["quota"]!!
                    .jsonObject["future_pool"]!!
                    .jsonObject["available"]!!
                    .jsonPrimitive
                    .content,
            )
            assertFalse(stale.toString().contains("private_error"))
        } finally {
            service.dispose()
            Disposer.dispose(disposable)
        }
    }

    @Test
    fun rateLimitedReadsReturnTheLastGoodResponseMarkedStale() {
        val settings = QuotaSettingsState()
        settings.addAccount(QuotaProviderType.CLAUDE)
        val fetchedAt = kotlin.time.Instant.parse("2026-10-22T13:51:46Z")
        val good = """{"five_hour":{"utilization":40},"access_token":"secret-token"}"""
        var step = 0
        val provider =
            object : CachedQuotaProvider<ClaudeQuota>() {
                override val type = QuotaProviderType.CLAUDE

                override fun refresh() {
                    when (step++) {
                        0 ->
                            storeFetchFailure(
                                429,
                                "Rate limited",
                                """{"private_error":"limit body"}""",
                            )
                        1 -> storeQuota(ClaudeQuota(fetchedAt = fetchedAt), good)
                        2 ->
                            storeFetchFailure(
                                429,
                                "Claude usage API rate limited. Next try at 15:42.",
                                """{"type":"error","error":{"type":"rate_limit_error"}}""",
                            )
                        else -> storeQuota(ClaudeQuota(), """{"five_hour":{"utilization":5}}""")
                    }
                }
            }
        val service =
            QuotaUsageService(
                providers = listOf(provider),
                settingsProvider = { settings },
                updatePublisher = {},
                scheduleOnInit = false,
            )
        val disposable = Disposer.newDisposable()
        val app = MockApplication.setUp(disposable)
        app.registerService(QuotaSettingsState::class.java, settings)
        app.registerService(QuotaUsageService::class.java, service)
        val operations = SubscriptionOperations()
        try {
            val first =
                JsonSupport.json
                    .parseToJsonElement(operations.quotaResult(provider.type))
                    .jsonObject
            assertEquals(setOf("error"), first.keys)
            assertEquals("Rate limited", first.getValue("error").jsonPrimitive.content)
            assertEquals("""{"private_error":"limit body"}""", provider.getLastRawJson())
            operations.quotaResult(provider.type)

            val stale =
                JsonSupport.json
                    .parseToJsonElement(operations.quotaResult(provider.type))
                    .jsonObject
            val marker = stale.getValue("stale").jsonObject
            assertEquals("rate_limited", marker.getValue("reason").jsonPrimitive.content)
            assertEquals(
                "Claude usage API rate limited. Next try at 15:42.",
                marker.getValue("error").jsonPrimitive.content,
            )
            assertEquals(fetchedAt.toString(), marker.getValue("fetched_at").jsonPrimitive.content)
            val response = stale.getValue("response").jsonObject
            assertEquals(
                "40",
                response
                    .getValue("five_hour")
                    .jsonObject
                    .getValue("utilization")
                    .jsonPrimitive
                    .content,
            )
            assertFalse("secret-token" in stale.toString(), "credentials stay redacted")

            assertEquals(
                """{"five_hour":{"utilization":5}}""",
                operations.quotaResult(provider.type),
            )
        } finally {
            service.dispose()
            Disposer.dispose(disposable)
        }
    }

    @Test
    fun mcpKeepsFreshResponsesWhenUiParsingFailsButDoesNotMistakeOldDataForAFreshResponse() {
        val settings = QuotaSettingsState()
        settings.addAccount(QuotaProviderType.CLAUDE)
        var raw: String? =
            """{ "seven_day_fable_5": {"remaining":42}, "future_shape":[1,null,true] }"""
        val provider =
            object : CachedQuotaProvider<ClaudeQuota>() {
                override val type = QuotaProviderType.CLAUDE

                override fun refresh() = storeError("UI could not parse quota", raw)
            }
        val service =
            QuotaUsageService(
                providers = listOf(provider),
                settingsProvider = { settings },
                updatePublisher = {},
                scheduleOnInit = false,
            )
        val disposable = Disposer.newDisposable()
        val app = MockApplication.setUp(disposable)
        app.registerService(QuotaSettingsState::class.java, settings)
        app.registerService(QuotaUsageService::class.java, service)
        val operations = SubscriptionOperations()
        try {
            assertEquals(raw, operations.quotaResult(provider.type))
            assertTrue(provider.hasResponseForLastRefresh())

            raw = "<html>Gateway unavailable</html>"
            val wrapped =
                JsonSupport.json
                    .parseToJsonElement(operations.quotaResult(provider.type))
                    .jsonObject
            assertEquals(
                "Provider response could not be parsed as JSON.",
                wrapped.getValue("error").jsonPrimitive.content,
            )
            assertEquals(raw, provider.getLastRawJson())

            raw = null
            val failure =
                JsonSupport.json
                    .parseToJsonElement(operations.quotaResult(provider.type))
                    .jsonObject
            assertEquals(
                "UI could not parse quota",
                failure.getValue("error").jsonPrimitive.content,
            )
            assertFalse(provider.hasResponseForLastRefresh())
            assertEquals("<html>Gateway unavailable</html>", provider.getLastRawJson())
        } finally {
            service.dispose()
            Disposer.dispose(disposable)
        }
    }
}

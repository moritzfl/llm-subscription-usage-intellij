package de.moritzf.quota.idea.completion

import de.moritzf.proxy.fim.FimContext
import de.moritzf.proxy.fim.FimSchema
import de.moritzf.proxy.server.ProxyCall
import de.moritzf.proxy.subscription.SubscriptionModelCatalog
import de.moritzf.proxy.subscription.SubscriptionProxyModel
import de.moritzf.proxy.subscription.SubscriptionProxyProvider
import de.moritzf.proxy.subscription.SubscriptionProxyRequest
import de.moritzf.proxy.subscription.SubscriptionProxyRoute
import de.moritzf.quota.github.GitHubQuota
import de.moritzf.quota.github.GitHubUsageWindow
import de.moritzf.quota.idea.completion.CompletionUpdate.Issue
import de.moritzf.quota.idea.settings.AccountResolver
import de.moritzf.quota.idea.settings.CompletionProfile
import de.moritzf.quota.idea.settings.InlinePreferences
import de.moritzf.quota.idea.settings.OperationQuota
import de.moritzf.quota.mistral.MistralQuota
import de.moritzf.quota.mistral.MistralUsageWindow
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest

class EditorInferenceTest {
    private val profile = CompletionProfile(true, "pinned", "native")
    private val context = FimContext(FimSchema.UNKNOWN_CHAT, "val sum = ", "\n")
    private val quota =
        GitHubQuota(
            chat = GitHubUsageWindow("chat", usagePercent = 100.0),
            completions = GitHubUsageWindow("completion", unlimited = true),
            fetchedAt = Clock.System.now(),
        )
    private var calls = 0
    private var status = 200
    private var wait = 0L
    private val provider =
        object : SubscriptionProxyProvider {
            override val id = "github"
            override val displayName = "Test"

            override fun isConfigured() = true

            override fun models() =
                listOf(
                    SubscriptionProxyModel(
                        "native",
                        "code",
                        id,
                        displayName,
                        "",
                        setOf(SubscriptionProxyRoute.COMPLETIONS),
                    ),
                    SubscriptionProxyModel(
                        "adapted",
                        "chat",
                        id,
                        displayName,
                        "",
                        setOf(SubscriptionProxyRoute.CHAT_COMPLETIONS),
                    ),
                )

            override suspend fun handle(ctx: ProxyCall, request: SubscriptionProxyRequest) {
                calls++
                delay(wait)
                if (status == -1) throw CancellationException()
                if (status == -2) error("sensitive source")
                ctx.respondText(
                    if (status == 200) """{"choices":[{"text":"a + b"}]}"""
                    else """{"error":"sensitive source"}""",
                    ContentType.Application.Json,
                    HttpStatusCode.fromValue(status),
                )
            }
        }
    private val inference =
        EditorInference(
            catalog = {
                assertEquals("pinned", it.accountId)
                SubscriptionModelCatalog(listOf(provider))
            },
            cachedQuota = {
                assertEquals("pinned", it)
                quota
            },
        )

    private suspend fun request(manual: Boolean = true, canSend: suspend () -> Boolean = { true }) =
        inference.request(
            profile,
            InlinePreferences(),
            context,
            manual,
            CompletionPacing(),
            canSend,
        ) {}

    @Test
    fun staleSnapshotCancelsBeforeSendingOrSpendingRequestBudget() = runTest {
        profile.requestsPerMinute = 1
        assertFailsWith<CancellationException> { request { false } }
        assertEquals(0, calls)
        assertIs<CompletionUpdate.Insert>(request())
        assertEquals(1, calls)
    }

    @Test
    fun exhaustedChatDoesNotSpendAutomaticRequestBudgetOrDisableNativeFim() = runTest {
        profile.requestsPerMinute = 1
        profile.modelId = "adapted"
        assertEquals(Issue.QUOTA, request(manual = false))
        profile.modelId = "native"
        assertEquals("a + b", assertIs<CompletionUpdate.Insert>(request(manual = false)).text)
        assertEquals(Issue.LIMIT, request())
        assertEquals(1, calls)
    }

    @Test
    fun manualRetriesAreExplicitAndRepeated429sOpenCircuit() = runTest {
        try {
            profile.modelId = "adapted"
            assertIs<CompletionUpdate.Insert>(request())
            status = 429
            assertEquals(Issue.QUOTA, request())
            profile.modelId = "native"
            assertEquals(Issue.QUOTA, request(manual = false))
            assertEquals(2, calls)
            repeat(3) { assertEquals(Issue.QUOTA, request()) }
            assertEquals(4, calls)
        } finally {
            AccountResolver.clearRateLimited(profile.accountId)
        }
    }

    @Test
    fun failuresStayGenericAndCancellationPropagates() = runTest {
        status = 401
        assertEquals(Issue.AUTH, request())
        status = 500
        assertEquals(Issue.FAILED, request())
        status = -2
        assertEquals(Issue.FAILED, request())
        status = -1
        assertFailsWith<CancellationException> { request() }
        status = 200
        wait = 11_000
        assertEquals(Issue.TIMEOUT, request())
    }

    @Test
    fun expiredReadingsAndUnrelatedAllowancesDoNotStopTyping() {
        val now = Clock.System.now()
        val full = MistralUsageWindow(usagePercent = 100.0)
        val api = MistralQuota(monthlyUsage = full, fetchedAt = now)
        fun blocked(q: MistralQuota) =
            OperationQuota.blocksAutomaticCompletion(
                q,
                "codestral",
                SubscriptionProxyRoute.COMPLETIONS,
                now,
            )
        assertFalse(blocked(api))
        assertTrue(blocked(api.copy(requestUsage = full)))
        assertFalse(blocked(api.copy(requestUsage = full, fetchedAt = now - 6.minutes)))
        assertFalse(blocked(api.copy(tokenUsage = full.copy(resetsAt = now))))
    }
}

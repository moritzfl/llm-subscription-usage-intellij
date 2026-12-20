package de.moritzf.quota.idea.operations

import com.sun.net.httpserver.HttpServer
import de.moritzf.quota.idea.common.interruptibleOperation
import de.moritzf.quota.idea.settings.AccountCapability
import de.moritzf.quota.idea.settings.ProviderAccount
import de.moritzf.quota.minimax.MiniMaxImageClient
import de.moritzf.quota.minimax.MiniMaxQuotaException
import de.moritzf.quota.minimax.MiniMaxRegion
import de.moritzf.quota.minimax.MiniMaxRegionPreference
import de.moritzf.quota.supergrok.SuperGrokImagineClient
import de.moritzf.quota.supergrok.SuperGrokQuotaException
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.io.TempDir

class AccountOperationsTest {
    @Test
    fun downloadAndPollingRejectionsNeverResubmitPaidJobs(@TempDir dir: Path) = runBlocking {
        val paths = LinkedBlockingQueue<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val host = URI.create("http://127.0.0.1:${server.address.port}/")
        server.createContext("/") { exchange ->
            val path = exchange.requestURI.path
            paths += path
            exchange.requestBody.readBytes()
            val body =
                if (path == "/videos/generations") """{"request_id":"job"}"""
                else """{"data":[{"url":"${host}result.png"}]}"""
            val bytes = body.toByteArray()
            exchange.sendResponseHeaders(
                if (exchange.requestMethod == "GET") 403 else 200,
                bytes.size.toLong(),
            )
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val accounts =
                AccountOperations(
                    resolve = { type, _ -> ProviderAccount("a", type.id) },
                    token = { "test" },
                    refresh = { _, _ -> error("Should not replay a submitted job") },
                    miniMaxKey = { "key" },
                    miniMaxRegion = { MiniMaxRegionPreference.AUTO },
                )
            val minimax = MiniMaxImageClient(globalApiHost = host, cnApiHost = host)
            val grok = SuperGrokImagineClient(baseUri = host)
            assertFailsWith<MiniMaxQuotaException> {
                accounts.withMiniMax(AccountCapability.IMAGE_GENERATION) { key, region ->
                    minimax.generateImage(key, region, "test", "test.png", dir)
                }
            }
            assertFailsWith<SuperGrokQuotaException> {
                accounts.withSuperGrok(AccountCapability.IMAGE_GENERATION) {
                    grok.generateImage(it, "test", targetFile = "grok.png", baseDirectory = dir)
                }
            }
            assertFailsWith<SuperGrokQuotaException> {
                accounts.withSuperGrok(AccountCapability.VIDEO_GENERATION) {
                    grok.generateVideo(it, "test")
                }
            }
            assertEquals(
                listOf(
                    "/v1/images/generations",
                    "/result.png",
                    "/images/generations",
                    "/result.png",
                    "/videos/generations",
                    "/videos/job",
                ),
                paths.toList(),
            )
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun autoRegionOnlyRetriesKeyRejectionAndKeepsTheOriginalFailureOtherwise() = runBlocking {
        val operations =
            AccountOperations(
                resolve = { type, _ -> ProviderAccount("a", type.id) },
                miniMaxKey = { "key" },
                miniMaxRegion = { MiniMaxRegionPreference.AUTO },
            )
        for (code in listOf(401, 403, 1004, 2049)) {
            val result =
                operations.withMiniMax(AccountCapability.LIST_VOICES) { _, region ->
                    if (region == MiniMaxRegion.GLOBAL)
                        throw MiniMaxQuotaException("rejected", code)
                    region
                }
            assertEquals(MiniMaxRegion.CN, result)
        }
        for (code in listOf(0, 400, 402, 429, 503, 2013, 2056)) {
            val calls = mutableListOf<MiniMaxRegion>()
            val failure =
                assertFailsWith<MiniMaxQuotaException> {
                    operations.withMiniMax(AccountCapability.IMAGE_GENERATION) { _, region ->
                        calls += region
                        throw MiniMaxQuotaException("failed", code)
                    }
                }
            assertEquals(code, failure.statusCode)
            assertEquals(listOf(MiniMaxRegion.GLOBAL), calls)
        }
    }

    @Test
    fun oauthRetryKeepsAccountAndOperationCapability() = runBlocking {
        var account = "a"
        val selected = mutableListOf<AccountCapability>()
        val refreshes = mutableListOf<String>()
        val operations =
            AccountOperations(
                resolve = { type, capability ->
                    selected += capability
                    ProviderAccount(account, type.id)
                },
                token = { "old-$it" },
                refresh = { id, stale ->
                    refreshes += "$id:$stale"
                    "new-$id"
                },
            )
        val result =
            operations.withSuperGrok(AccountCapability.IMAGE_GENERATION) { token ->
                account = "b"
                if (token.startsWith("old")) throw SuperGrokQuotaException("expired", 401)
                token
            }
        assertEquals("new-a", result)
        assertEquals(listOf("a:old-a"), refreshes)
        assertEquals(listOf(AccountCapability.IMAGE_GENERATION), selected)
    }

    @Test
    fun wrappedInterruptionNeverRetriesAnotherRegion() = runBlocking {
        var calls = 0
        val operations =
            AccountOperations(
                resolve = { type, _ -> ProviderAccount("a", type.id) },
                miniMaxKey = { "key" },
                miniMaxRegion = { MiniMaxRegionPreference.AUTO },
            )
        try {
            assertFailsWith<kotlinx.coroutines.CancellationException> {
                operations.withMiniMax(AccountCapability.WEB_SEARCH) { _, _ ->
                    calls++
                    throw MiniMaxQuotaException("interrupted", 0, null, InterruptedException())
                }
            }
            assertEquals(1, calls)
        } finally {
            Thread.interrupted()
        }
    }

    @Test
    fun cancelledOperationInterruptsBlockingTransport() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val interrupted = CountDownLatch(1)
        val job =
            launch(Dispatchers.Default) {
                interruptibleOperation {
                    entered.complete(Unit)
                    try {
                        CountDownLatch(1).await()
                    } catch (failure: InterruptedException) {
                        interrupted.countDown()
                        throw failure
                    }
                }
            }
        withTimeout(5.seconds) { entered.await() }
        job.cancel()
        withTimeout(5.seconds) { job.join() }
        assertTrue(interrupted.await(5, TimeUnit.SECONDS))
    }
}

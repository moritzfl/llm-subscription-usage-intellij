package de.moritzf.quota.idea.common

import de.moritzf.quota.idea.auth.OAuthConnectionState
import de.moritzf.quota.idea.settings.ProviderAccount
import de.moritzf.quota.jetbrains.JetBrainsCreditPool
import de.moritzf.quota.jetbrains.JetBrainsQuota
import de.moritzf.quota.jetbrains.JetBrainsQuotaException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import org.junit.jupiter.api.Timeout

class JetBrainsQuotaProviderTest {
    @Test
    fun temporaryBrowserRefreshFailureKeepsTheReadingAndDoesNotAskForLogin() {
        val account =
            ProviderAccount("work", "jetbrains", "Work").apply {
                setExtra(ProviderAccount.EXTRA_JETBRAINS_METHOD, "login")
                setExtra(ProviderAccount.EXTRA_JETBRAINS_SOURCE, "workspace:one")
            }
        var connection = OAuthConnectionState.CONNECTED
        val provider =
            JetBrainsQuotaProvider(
                accountId = account.id,
                account = { account },
                login = { source ->
                    assertEquals("workspace:one", source)
                    if (connection == OAuthConnectionState.CONNECTED) quota("work") else null
                },
                connectionState = { connection },
            )
        provider.refresh()
        connection = OAuthConnectionState.TEMPORARY_FAILURE
        provider.refresh()
        assertTrue(provider.isLastErrorTransient())
        assertFalse(provider.getLastError().orEmpty().contains("Log in"))
        assertEquals("work", provider.getLastQuota()?.source)
        connection = OAuthConnectionState.CONNECTED
        provider.refresh()
        assertNull(provider.getLastError())
        connection = OAuthConnectionState.RECONNECT_REQUIRED
        provider.refresh()
        assertFalse(provider.isLastErrorTransient())
        assertTrue(provider.getLastError().orEmpty().contains("Log in again"))
        connection = OAuthConnectionState.LOGGED_OUT
        provider.refresh()
        assertNull(provider.getLastQuota())
    }

    @Test
    fun interruptionRemainsCancellation() {
        val provider =
            JetBrainsQuotaProvider(
                accountId = "j",
                account = { ProviderAccount("j", "jetbrains", "JetBrains") },
                cli = { throw InterruptedException() },
            )
        try {
            assertFailsWith<CancellationException> { provider.refresh() }
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }
    }

    @Test
    @Timeout(10)
    fun lateCliResultCannotOverwriteSwitchedAccount() {
        val account = AtomicReference(ProviderAccount("j", "jetbrains", "JetBrains"))
        val started = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val provider =
            JetBrainsQuotaProvider(
                accountId = "j",
                account = { account.get().snapshot() },
                cli = {
                    started.countDown()
                    check(finish.await(3, TimeUnit.SECONDS))
                    quota("cli")
                },
                login = { quota("login") },
            )
        val worker = thread { provider.refresh() }
        try {
            assertTrue(started.await(3, TimeUnit.SECONDS))
            account.set(
                account.get().snapshot().apply {
                    setExtra(ProviderAccount.EXTRA_JETBRAINS_METHOD, "login")
                },
            )
            provider.clearData("switched")
        } finally {
            finish.countDown()
            worker.join(3000)
        }
        assertFalse(worker.isAlive)
        assertNull(provider.getLastQuota())
        assertEquals("switched", provider.getLastError())
        provider.refresh()
        assertEquals("login", provider.getLastQuota()?.source)
    }

    @Test
    fun rateLimitKeepsGoodResponseButDoesNotExposeErrorAsQuota() {
        val account =
            ProviderAccount("j", "jetbrains", "JetBrains").apply {
                setExtra(ProviderAccount.EXTRA_JETBRAINS_METHOD, "login")
            }
        var limited = false
        val provider =
            JetBrainsQuotaProvider(
                accountId = "j",
                account = { account },
                login = {
                    if (limited)
                        throw JetBrainsQuotaException(
                            "rate limited",
                            429,
                            """{"error":"slow down"}""",
                        )
                    quota("login")
                },
            )
        provider.refresh()
        limited = true
        provider.refresh()
        assertEquals("""{"source":"login"}""", provider.getLastGoodRawJsonWhileRateLimited())
        assertEquals("""{"error":"slow down"}""", provider.getLastRawJson())
        assertTrue(provider.isLastRefreshRateLimited())
        assertTrue(provider.hasResponseForLastRefresh())
        provider.clearData(null)
        assertFalse(provider.isLastRefreshRateLimited())
        provider.refresh()
        assertNull(provider.getLastGoodRawJsonWhileRateLimited())
        assertTrue(provider.isLastRefreshRateLimited())
        assertTrue(provider.hasResponseForLastRefresh())
    }

    @Test
    fun cliFailureDoesNotKeepAReportFromAnUnknownPreviousLogin() {
        var fail = false
        val provider =
            JetBrainsQuotaProvider(
                accountId = "j",
                account = { ProviderAccount("j", "jetbrains", "JetBrains") },
                cli = {
                    if (fail) throw JetBrainsQuotaException("login required", rawBody = "details")
                    quota("cli")
                },
            )
        provider.refresh()
        fail = true
        provider.refresh()
        assertNull(provider.getLastQuota())
        assertEquals("details", provider.getLastRawJson())
        assertEquals("login required", provider.getLastError())
    }

    private fun quota(source: String) =
        JetBrainsQuota(
            source,
            period = JetBrainsCreditPool(1.0, 10.0, 9.0),
            rawJson = """{"source":"$source"}""",
        )
}

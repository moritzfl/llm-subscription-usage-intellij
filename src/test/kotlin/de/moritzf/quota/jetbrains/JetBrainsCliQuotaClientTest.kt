package de.moritzf.quota.jetbrains

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS
import org.junit.jupiter.api.io.TempDir

class JetBrainsCliQuotaClientTest {
    @TempDir lateinit var directory: Path

    @Test
    @Timeout(10)
    @EnabledOnOs(OS.MAC, OS.LINUX)
    fun terminatesACommandThatDoesNotReturn() {
        val binary =
            executable(
                """
                if [ "${'$'}1" = --version ]; then echo 'air 1.0.0'; exit 0; fi
                sleep 30
                """
                    .trimIndent(),
            )
        val failure =
            assertFailsWith<JetBrainsQuotaException> {
                JetBrainsCliQuotaClient({ binary }, timeoutMillis = 100).fetchQuota()
            }
        assertTrue(failure.message!!.contains("timed out"))
    }

    @Test
    @EnabledOnOs(OS.MAC, OS.LINUX)
    fun readsOnlyVersionAndLimitJsonWithoutInteractiveInput() {
        val binary =
            executable(
                """
                if read -r ignored; then exit 2; fi
                printf '%s\n' "${'$'}@" >> '${directory.resolve("args")}'
                if [ "${'$'}1" = --version ]; then echo 'air 3.1.0'; exit 0; fi
                echo '{"tariff_quota":{"current":2,"maximum":10,"available":8},"new_field":true}'
                """
                    .trimIndent(),
            )
        val quota = JetBrainsCliQuotaClient({ binary }).fetchQuota()
        assertEquals(
            listOf("--version", "limit", "--json"),
            Files.readAllLines(directory.resolve("args")),
        )
        assertEquals(8.0, quota.period?.remaining)
        assertTrue(quota.rawJson!!.contains("new_field"))
    }

    @Test
    @EnabledOnOs(OS.MAC, OS.LINUX)
    fun refusesOtherExecutablesBeforeRunningLimit() {
        val binary = executable("echo 'unrelated program 1.0.0'")
        val error =
            assertFailsWith<JetBrainsQuotaException> {
                JetBrainsCliQuotaClient({ binary }).fetchQuota()
            }
        assertTrue(error.message!!.contains("not a recognized"))
    }

    @Test
    @EnabledOnOs(OS.MAC, OS.LINUX)
    fun preservesSanitizedDiagnosticsOnFailure() {
        val binary =
            executable(
                """
                if [ "${'$'}1" = --version ]; then echo 'central 2.11.0'; exit 0; fi
                echo 'login required' >&2
                echo 'access_token=[REDACTED:credential:e7d087bff934]'
                exit 1
                """
                    .trimIndent(),
            )
        val error =
            assertFailsWith<JetBrainsQuotaException> {
                JetBrainsCliQuotaClient({ binary }).fetchQuota()
            }
        assertTrue(error.rawBody!!.contains("login required"))
        assertFalse(error.rawBody!!.contains("private-value"))
    }

    private fun executable(body: String): Path {
        val path = directory.resolve("air executable")
        Files.writeString(path, "#!/bin/sh\n$body\n")
        assertTrue(path.toFile().setExecutable(true))
        return path
    }
}

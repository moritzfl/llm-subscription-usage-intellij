package de.moritzf.quota.jetbrains

import de.moritzf.quota.shared.RawResponseRedactor
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Quota-only boundary: Air owns its login; no CLI credentials or other commands are read. */
class JetBrainsCliQuotaClient(
    private val executableProvider: () -> Path? = { findExecutable() },
    private val timeoutMillis: Long = 30_000,
) {
    fun fetchQuota(): JetBrainsQuota {
        val executable =
            executableProvider()
                ?: throw JetBrainsQuotaException(
                    "JetBrains Air CLI was not found. Install it or select its executable.",
                )
        val version = run(executable, listOf("--version"), 5_000)
        if (!VERSION.matches(version.trim())) {
            throw JetBrainsQuotaException(
                "The selected executable is not a recognized JetBrains Air or Central CLI.",
            )
        }
        val raw = run(executable, listOf("limit", "--json"), timeoutMillis)
        return parseJetBrainsCliQuota(RawResponseRedactor.redactText(raw))
    }

    private fun run(executable: Path, args: List<String>, timeout: Long): String {
        val process =
            try {
                ProcessBuilder(listOf(executable.toString()) + args).start()
            } catch (exception: IOException) {
                throw JetBrainsQuotaException(
                    "Could not start JetBrains Air CLI.",
                    cause = exception,
                )
            }
        val out = FutureTask { process.inputStream.readNBytes(MAX_OUTPUT_BYTES + 1) }
        val err = FutureTask { process.errorStream.readNBytes(MAX_OUTPUT_BYTES + 1) }
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeout)
        try {
            process.outputStream.close()
            Thread(out, "jetbrains-cli-stdout").apply { isDaemon = true }.start()
            Thread(err, "jetbrains-cli-stderr").apply { isDaemon = true }.start()
            if (!process.waitFor(timeout, TimeUnit.MILLISECONDS)) throw TimeoutException()
            fun read(task: FutureTask<ByteArray>): String {
                val remaining = deadline - System.nanoTime()
                if (remaining <= 0) throw TimeoutException()
                val bytes = task.get(remaining, TimeUnit.NANOSECONDS)
                if (bytes.size > MAX_OUTPUT_BYTES)
                    throw JetBrainsQuotaException(
                        "JetBrains Air CLI output exceeded the size limit.",
                    )
                return bytes.toString(Charsets.UTF_8)
            }
            val stdout = read(out)
            val stderr = read(err)
            if (process.exitValue() != 0) {
                val diagnostics =
                    listOf(stdout, stderr)
                        .filter { it.isNotBlank() }
                        .joinToString("\n")
                        .ifBlank {
                            null
                        }
                throw JetBrainsQuotaException(
                    "JetBrains Air CLI quota command failed. Check its login and selected access source.",
                    rawBody = diagnostics?.let(RawResponseRedactor::redactText),
                )
            }
            return stdout
        } catch (_: TimeoutException) {
            throw JetBrainsQuotaException("JetBrains Air CLI quota command timed out.")
        } catch (_: ExecutionException) {
            throw JetBrainsQuotaException("Could not read JetBrains Air CLI output.")
        } finally {
            if (process.isAlive) {
                process.descendants().use { children -> children.forEach { it.destroyForcibly() } }
                process.destroyForcibly()
            }
            out.cancel(true)
            err.cancel(true)
            runCatching { process.inputStream.close() }
            runCatching { process.errorStream.close() }
        }
    }

    companion object {
        private const val MAX_OUTPUT_BYTES = 1_048_576
        private val VERSION = Regex("(?is)(?:air|central)\\s+v?\\d+\\.\\d+\\.\\d+.*")

        fun findExecutable(
            configuredPath: String? = null,
            environment: Map<String, String> = System.getenv(),
            home: String = System.getProperty("user.home"),
            windows: Boolean =
                System.getProperty("os.name").startsWith("Windows", ignoreCase = true),
        ): Path? {
            fun executable(value: String): Path? = runCatching {
                Path.of(value).takeIf {
                    it.isAbsolute && Files.isRegularFile(it) && Files.isExecutable(it)
                }
            }
                .getOrNull()
            if (!configuredPath.isNullOrBlank()) return executable(configuredPath.trim())
            val path =
                environment.entries
                    .firstOrNull { it.key.equals("PATH", ignoreCase = windows) }
                    ?.value
                    .orEmpty()
            val names = if (windows) listOf("air.exe", "central.exe") else listOf("air", "central")
            val directories =
                path.split(if (windows) ';' else File.pathSeparatorChar).filter {
                    it.isNotBlank()
                } + "$home/.local/bin"
            return names.firstNotNullOfOrNull { name ->
                directories.firstNotNullOfOrNull { directory -> executable("$directory/$name") }
            }
        }
    }
}

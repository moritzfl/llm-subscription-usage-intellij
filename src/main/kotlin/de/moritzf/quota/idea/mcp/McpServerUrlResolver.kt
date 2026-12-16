package de.moritzf.quota.idea.mcp

import com.intellij.openapi.diagnostic.Logger
import de.moritzf.quota.idea.common.QuotaBundle

internal object McpServerUrlResolver {
    private val logger = Logger.getInstance(McpServerUrlResolver::class.java)

    fun currentUrl(): String? = currentStatus().url

    fun currentStatus(): McpServerStatus {
        return runCatching {
            val serviceClass = Class.forName("com.intellij.mcpserver.impl.McpServerService")
            val companion = serviceClass.getField("Companion").get(null)
            val service = companion.javaClass.getMethod("getInstance").invoke(companion)
            val isRunning = serviceClass.getMethod("isRunning").invoke(service) as? Boolean ?: false
            if (!isRunning) {
                return McpServerStatus(
                    McpServerStatusState.NOT_RUNNING,
                    QuotaBundle.message("settings.mcp.status.stopped"),
                )
            }

            val streamUrl =
                runCatching {
                    serviceClass.getMethod("getServerStreamUrl").invoke(service) as? String
                }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?: run {
                        val port = serviceClass.getMethod("getPort").invoke(service) as Int
                        // JetBrains mounts Streamable HTTP at /stream.
                        "http://localhost:$port/stream"
                    }
            McpServerStatus(
                state = McpServerStatusState.RUNNING,
                message = QuotaBundle.message("settings.mcp.status.running", streamUrl),
                url = streamUrl,
            )
        }
            .getOrElse { error ->
                statusForError(error).also { status ->
                    if (status.state == McpServerStatusState.UNAVAILABLE) {
                        logger.debug("IntelliJ MCP server URL is not available", error)
                    }
                }
            }
    }

    private fun statusForError(error: Throwable): McpServerStatus {
        return if (error.isMissingMcpServer()) {
            McpServerStatus(
                state = McpServerStatusState.NOT_INSTALLED_OR_DISABLED,
                message = QuotaBundle.message("settings.mcp.status.disabled"),
            )
        } else {
            McpServerStatus(
                state = McpServerStatusState.UNAVAILABLE,
                message = QuotaBundle.message("settings.mcp.status.unavailable"),
            )
        }
    }

    private fun Throwable.isMissingMcpServer(): Boolean {
        var current: Throwable? = this
        while (current != null) {
            if (current is ClassNotFoundException || current is NoClassDefFoundError) {
                return true
            }
            current = current.cause
        }
        return false
    }
}

internal data class McpServerStatus(
    val state: McpServerStatusState,
    val message: String,
    val url: String? = null,
)

internal enum class McpServerStatusState {
    RUNNING,
    NOT_RUNNING,
    NOT_INSTALLED_OR_DISABLED,
    UNAVAILABLE,
}

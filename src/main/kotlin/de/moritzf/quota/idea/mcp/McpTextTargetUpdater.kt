package de.moritzf.quota.idea.mcp

import java.nio.charset.StandardCharsets
import java.nio.file.Files

/** Replaces a plain text target with exactly the given value. */
class McpTextTargetUpdater {
    fun updateFile(textFilePath: String, value: String): Boolean {
        val file = McpJsonTargetUpdater.resolveJsonFilePath(textFilePath)
        require(!Files.isDirectory(file)) { "Plain text target is a directory: $file" }
        val updated = value.toByteArray(StandardCharsets.UTF_8)
        val existing = if (Files.exists(file)) Files.readAllBytes(file) else null
        if (existing != null && existing.contentEquals(updated)) {
            return false
        }

        file.parent?.let { Files.createDirectories(it) }
        Files.write(file, updated)
        return true
    }

    companion object {
        fun validateTargetFile(textFilePath: String): McpJsonTargetValidationError? {
            val file = McpJsonTargetUpdater.resolveJsonFilePath(textFilePath)
            if (Files.isDirectory(file)) {
                return McpJsonTargetValidationError(
                    McpJsonTargetValidationProblem.FILE,
                    "Plain text target is a directory: $file",
                )
            }
            return null
        }
    }
}

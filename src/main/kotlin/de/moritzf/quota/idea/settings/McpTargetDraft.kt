package de.moritzf.quota.idea.settings

import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.mcp.McpJsonTargetUpdater
import de.moritzf.quota.idea.mcp.McpJsonTargetValidationError
import de.moritzf.quota.idea.mcp.McpJsonTargetValidationProblem.FILE
import de.moritzf.quota.idea.mcp.McpJsonTargetValidationProblem.PROPERTY
import de.moritzf.quota.idea.mcp.McpServerSyncFormat
import de.moritzf.quota.idea.mcp.McpServerSyncTarget
import java.nio.file.InvalidPathException

/** Only an untouched Add row can be ignored. An unfinished edit must still enable Apply. */
internal fun McpServerSyncTarget.isEmptyRow(): Boolean =
    jsonFilePath.isBlank() && jsonPropertyPath.isBlank() && format() == McpServerSyncFormat.AUTO

internal fun McpServerSyncTarget.validationError(
    checkFile: Boolean,
): McpJsonTargetValidationError? {
    if (isEmptyRow()) return null
    if (jsonFilePath.isBlank())
        return McpJsonTargetValidationError(FILE, message("settings.mcp.file.required"))
    if (!isConfigured())
        return McpJsonTargetValidationError(PROPERTY, message("settings.mcp.property.required"))
    if (!checkFile) return null
    return try {
        McpJsonTargetUpdater.validateTargetFile(jsonFilePath, jsonPropertyPath, format())
    } catch (_: InvalidPathException) {
        McpJsonTargetValidationError(FILE, message("settings.mcp.file.invalid"))
    }
}

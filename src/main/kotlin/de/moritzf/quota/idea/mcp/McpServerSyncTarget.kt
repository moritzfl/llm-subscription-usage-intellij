package de.moritzf.quota.idea.mcp

data class McpServerSyncTarget(
    var jsonFilePath: String = "",
    var jsonPropertyPath: String = "",
    var transportType: String = McpServerTransport.SSE.name,
    var formatType: String = McpServerSyncFormat.AUTO.name,
) {
    fun isConfigured(): Boolean =
        jsonFilePath.isNotBlank() &&
            (effectiveFormat() == McpServerSyncFormat.TEXT || jsonPropertyPath.isNotBlank())

    fun transport(): McpServerTransport = McpServerTransport.fromStorageValue(transportType)

    fun format(): McpServerSyncFormat = McpServerSyncFormat.fromStorageValue(formatType)

    fun effectiveFormat(): McpServerSyncFormat = McpServerSyncFormat.resolve(jsonFilePath, format())

    fun normalized(): McpServerSyncTarget {
        return copy(
            jsonFilePath = jsonFilePath.trim(),
            jsonPropertyPath = jsonPropertyPath.trim(),
            transportType = transport().name,
            formatType = format().name,
        )
    }
}

/** How a sync target stores the IntelliJ MCP server URL. */
enum class McpServerSyncFormat(val displayName: String) {
    AUTO("Auto (by extension)"),
    JSON("JSON"),
    TOML("TOML"),
    YAML("YAML"),
    TEXT("Plain text (URL only)");

    override fun toString(): String = displayName

    companion object {
        /** Resolves [AUTO] from the file extension; explicit choices always win. */
        fun resolve(
            filePath: String,
            requested: McpServerSyncFormat,
        ): McpServerSyncFormat {
            if (requested != AUTO) {
                return requested
            }
            val fileName = filePath.trim().substringAfterLast('/').substringAfterLast('\\')
            return when (fileName.substringAfterLast('.', missingDelimiterValue = "").lowercase()) {
                "toml" -> TOML
                "yaml",
                "yml" -> YAML
                "txt",
                "text",
                "config",
                "setting" -> TEXT
                else -> JSON
            }
        }

        fun fromStorageValue(value: String?): McpServerSyncFormat {
            if (value.isNullOrBlank()) {
                return AUTO
            }
            val normalized = value.trim()
            return entries.firstOrNull { format ->
                format.name.equals(normalized, ignoreCase = true) ||
                    format.displayName.equals(normalized, ignoreCase = true)
            } ?: AUTO
        }
    }
}

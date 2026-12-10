package de.moritzf.quota.idea.mcp

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class McpJsonTargetUpdater(
    private val json: Json = Json {
        allowComments = true
        allowTrailingComma = true
        prettyPrint = true
        prettyPrintIndent = "  "
    },
) {
    private val tomlUpdater = McpTomlTargetUpdater()
    private val yamlUpdater = McpYamlTargetUpdater()
    private val textUpdater = McpTextTargetUpdater()

    fun updateFile(
        jsonFilePath: String,
        propertyPath: String,
        value: String,
        format: McpServerSyncFormat = McpServerSyncFormat.AUTO,
    ): Boolean {
        val targetFormat = McpServerSyncFormat.resolve(jsonFilePath, format)
        if (targetFormat == McpServerSyncFormat.TEXT) {
            return textUpdater.updateFile(jsonFilePath, value)
        }
        val file = resolveJsonFilePath(jsonFilePath)
        require(Files.exists(file)) { "MCP sync target file does not exist: $file" }
        val config = McpConfigFile.read(file)
        val updated =
            when (targetFormat) {
                McpServerSyncFormat.TOML ->
                    tomlUpdater.updateContent(config.content, propertyPath, value)
                McpServerSyncFormat.YAML ->
                    yamlUpdater.updateContent(config.content, propertyPath, value)
                else -> updateContent(config.content, propertyPath, value)
            }
        return config.update(updated)
    }

    fun updateContent(content: String, propertyPath: String, value: String): String {
        val segments = parsePropertyPath(propertyPath)
        val root = parseRootObject(content, json)
        requireExistingTargetValue(root, segments)
        val targetRange =
            findTargetValueRange(content, segments)
                ?: error("JSON property path does not exist: ${formatDotPath(segments)}")
        return content.replaceRange(targetRange, quoteJsonString(value))
    }

    companion object {
        private val validationJson = Json {
            allowComments = true
            allowTrailingComma = true
        }

        fun validateTargetFile(
            jsonFilePath: String,
            propertyPath: String,
            format: McpServerSyncFormat = McpServerSyncFormat.AUTO,
        ): McpJsonTargetValidationError? {
            val targetFormat = McpServerSyncFormat.resolve(jsonFilePath, format)
            if (targetFormat == McpServerSyncFormat.TEXT) {
                return McpTextTargetUpdater.validateTargetFile(jsonFilePath)
            }
            val file = resolveJsonFilePath(jsonFilePath)
            if (!Files.exists(file)) {
                return McpJsonTargetValidationError(
                    McpJsonTargetValidationProblem.FILE,
                    "MCP sync target file does not exist: $file",
                )
            }

            val content = runCatching {
                McpConfigFile.read(file).content
            }
                .getOrElse { error ->
                    return McpJsonTargetValidationError(
                        McpJsonTargetValidationProblem.FILE,
                        error.message ?: "Could not read MCP sync target file: $file",
                    )
                }
            return when (targetFormat) {
                McpServerSyncFormat.TOML ->
                    McpTomlTargetUpdater.validateTargetContent(content, propertyPath)
                McpServerSyncFormat.YAML ->
                    McpYamlTargetUpdater.validateTargetContent(content, propertyPath)
                else -> validateTargetContent(content, propertyPath)
            }
        }

        fun validateTargetContent(
            content: String,
            propertyPath: String,
        ): McpJsonTargetValidationError? =
            validateStructuredContent(
                content,
                propertyPath,
                { parseRootObject(it) },
                ::requireExistingTargetValue,
            )

        internal fun <T> validateStructuredContent(
            content: String,
            propertyPath: String,
            parseRoot: (String) -> T,
            findTarget: (T, List<String>) -> Any,
        ): McpJsonTargetValidationError? {
            val segments = runCatching {
                parsePropertyPath(propertyPath)
            }
                .getOrElse { error ->
                    return McpJsonTargetValidationError(
                        McpJsonTargetValidationProblem.PROPERTY,
                        error.message ?: "Property path is invalid.",
                    )
                }
            val root = runCatching {
                parseRoot(content)
            }
                .getOrElse { error ->
                    return McpJsonTargetValidationError(
                        McpJsonTargetValidationProblem.FILE,
                        error.message ?: "Could not parse MCP sync target file.",
                    )
                }
            return runCatching { findTarget(root, segments) }
                .fold(
                    onSuccess = { null },
                    onFailure = { error ->
                        McpJsonTargetValidationError(
                            McpJsonTargetValidationProblem.PROPERTY,
                            error.message ?: "Property path is invalid.",
                        )
                    },
                )
        }

        fun isSupportedTargetValue(value: JsonElement): Boolean {
            return value is JsonNull || value is JsonPrimitive && value.isString
        }

        fun resolveJsonFilePath(rawPath: String): Path {
            val trimmed = rawPath.trim()
            val expanded =
                when {
                    trimmed == "~" -> System.getProperty("user.home")
                    trimmed.startsWith("~/") ->
                        System.getProperty("user.home") + trimmed.substring(1)
                    else -> trimmed
                }
            return Paths.get(expanded).toAbsolutePath().normalize()
        }

        internal fun parseRootObject(content: String, parser: Json = validationJson): JsonObject {
            val jsonContent = content.removePrefix("\uFEFF")
            require(jsonContent.isNotBlank()) { "JSON file is empty." }
            val root = parser.parseToJsonElement(jsonContent)
            require(root is JsonObject) { "Top-level JSON value must be an object." }
            return root
        }

        private fun findTargetValueRange(content: String, path: List<String>): IntRange? {
            var cursor = skipWhitespace(content, if (content.startsWith('\uFEFF')) 1 else 0)
            path.forEachIndexed { index, segment ->
                cursor = findObjectPropertyValueStart(content, cursor, segment) ?: return null
                if (index < path.lastIndex) {
                    cursor = skipWhitespace(content, cursor)
                }
            }

            val start = skipWhitespace(content, cursor)
            val endExclusive =
                when {
                    content.startsWith("null", start) -> start + 4
                    start < content.length && content[start] == '"' ->
                        findStringEnd(content, start) + 1
                    else -> return null
                }
            return start until endExclusive
        }

        private fun findObjectPropertyValueStart(
            content: String,
            objectStart: Int,
            key: String,
        ): Int? {
            var cursor = skipWhitespace(content, objectStart)
            if (cursor >= content.length || content[cursor] != '{') {
                return null
            }
            cursor++
            var matchingValue: Int? = null
            while (cursor < content.length) {
                cursor = skipWhitespace(content, cursor)
                if (cursor < content.length && content[cursor] == '}') {
                    return matchingValue
                }
                if (cursor >= content.length || content[cursor] != '"') {
                    return null
                }

                val keyEnd = findStringEnd(content, cursor)
                val propertyKey = unescapeJsonString(content.substring(cursor + 1, keyEnd))
                cursor = skipWhitespace(content, keyEnd + 1)
                if (cursor >= content.length || content[cursor] != ':') {
                    return null
                }
                val valueStart = skipWhitespace(content, cursor + 1)
                if (propertyKey == key) {
                    matchingValue = valueStart
                }
                cursor = skipJsonValue(content, valueStart)
                cursor = skipWhitespace(content, cursor)
                if (cursor < content.length && content[cursor] == ',') {
                    cursor++
                }
            }
            return matchingValue
        }

        private fun skipJsonValue(content: String, start: Int): Int {
            var cursor = skipWhitespace(content, start)
            if (cursor >= content.length) {
                return cursor
            }
            return when (content[cursor]) {
                '"' -> findStringEnd(content, cursor) + 1
                '{' -> skipBalanced(content, cursor, '{', '}')
                '[' -> skipBalanced(content, cursor, '[', ']')
                else -> {
                    while (
                        cursor < content.length &&
                            !content[cursor].isWhitespace() &&
                            content[cursor] != '/' &&
                            content[cursor] != ',' &&
                            content[cursor] != '}' &&
                            content[cursor] != ']'
                    ) {
                        cursor++
                    }
                    cursor
                }
            }
        }

        private fun skipBalanced(content: String, start: Int, open: Char, close: Char): Int {
            var depth = 0
            var cursor = start
            while (cursor < content.length) {
                cursor = skipWhitespace(content, cursor)
                if (cursor >= content.length) break
                when (content[cursor]) {
                    '"' -> cursor = findStringEnd(content, cursor)
                    open -> depth++
                    close -> {
                        depth--
                        if (depth == 0) {
                            return cursor + 1
                        }
                    }
                }
                cursor++
            }
            return cursor
        }

        private fun findStringEnd(content: String, startQuote: Int): Int {
            var cursor = startQuote + 1
            var escaping = false
            while (cursor < content.length) {
                val char = content[cursor]
                when {
                    escaping -> escaping = false
                    char == '\\' -> escaping = true
                    char == '"' -> return cursor
                }
                cursor++
            }
            error("JSON string is not terminated.")
        }

        private fun skipWhitespace(content: String, start: Int): Int {
            var cursor = start
            while (cursor < content.length) {
                when {
                    content[cursor].isWhitespace() -> cursor++
                    content.startsWith("//", cursor) -> {
                        cursor += 2
                        while (cursor < content.length && content[cursor] !in "\r\n") {
                            cursor++
                        }
                    }
                    content.startsWith("/*", cursor) -> {
                        val end = content.indexOf("*/", cursor + 2)
                        if (end < 0) {
                            error("JSON comment is not terminated.")
                        }
                        cursor = end + 2
                    }
                    else -> return cursor
                }
            }
            return cursor
        }

        internal fun quoteJsonString(value: String): String {
            return Json.encodeToString(JsonPrimitive(value))
        }

        private fun unescapeJsonString(value: String): String {
            return Json.decodeFromString<JsonPrimitive>("\"$value\"").content
        }

        private fun requireExistingTargetValue(root: JsonObject, path: List<String>): JsonElement {
            var current: JsonElement = root
            path.forEachIndexed { index, segment ->
                val currentObject =
                    current as? JsonObject
                        ?: error(
                            "JSON property path does not exist: ${formatDotPath(path.take(index))} is not an object",
                        )
                current =
                    currentObject[segment]
                        ?: error("JSON property path does not exist: ${formatDotPath(path)}")
            }
            require(isSupportedTargetValue(current)) {
                "JSON property path must point to a string or null value."
            }
            return current
        }

        fun parsePropertyPath(rawPath: String): List<String> {
            val trimmed = rawPath.trim()
            require(trimmed.isNotEmpty()) { "JSON property path must not be blank" }

            val segments =
                if (trimmed.startsWith('/')) {
                    trimmed.drop(1).split('/').map { segment ->
                        segment.replace("~1", "/").replace("~0", "~")
                    }
                } else {
                    parseDotPath(trimmed)
                }

            require(segments.all { it.isNotBlank() }) {
                "JSON property path contains an empty segment"
            }
            return segments
        }

        fun formatDotPath(segments: List<String>): String {
            require(segments.isNotEmpty()) { "JSON property path must not be blank" }
            require(segments.all { it.isNotBlank() }) {
                "JSON property path contains an empty segment"
            }
            return segments.joinToString(".") { segment ->
                buildString {
                    segment.forEach { char ->
                        if (char == '.' || char == '\\') {
                            append('\\')
                        }
                        append(char)
                    }
                }
            }
        }

        fun findLikelyMcpServerPath(paths: Iterable<String>): String? {
            var bestPath: String? = null
            var bestScore = Int.MIN_VALUE
            paths.forEach { path ->
                val score = scoreLikelyMcpServerPath(path) ?: return@forEach
                if (score > bestScore) {
                    bestPath = path
                    bestScore = score
                }
            }
            return bestPath
        }

        private fun scoreLikelyMcpServerPath(path: String): Int? {
            val lowerPath = path.lowercase()
            if (
                (!lowerPath.contains("mcp") &&
                    !lowerPath.startsWith("servers.") &&
                    !lowerPath.startsWith("context_servers.") &&
                    !lowerPath.startsWith("extensions.")) ||
                    (!lowerPath.contains("intellij") &&
                        !lowerPath.contains("jetbrains") &&
                        !lowerPath.contains("idea"))
            ) {
                return null
            }

            val segments = runCatching { parsePropertyPath(path) }.getOrDefault(path.split('.'))
            val lastSegment = segments.lastOrNull()?.lowercase().orEmpty()
            return segments.size +
                when {
                    lastSegment == "url" -> 100
                    lastSegment.contains("url") || lastSegment == "uri" -> 80
                    lastSegment.contains("endpoint") -> 60
                    else -> 0
                }
        }

        private fun parseDotPath(path: String): List<String> {
            val segments = mutableListOf<String>()
            val current = StringBuilder()
            var escaping = false

            path.forEach { char ->
                when {
                    escaping -> {
                        current.append(char)
                        escaping = false
                    }

                    char == '\\' -> escaping = true
                    char == '.' -> {
                        segments += current.toString()
                        current.clear()
                    }

                    else -> current.append(char)
                }
            }
            if (escaping) {
                current.append('\\')
            }
            segments += current.toString()
            return segments
        }
    }
}

data class McpJsonTargetValidationError(
    val problem: McpJsonTargetValidationProblem,
    val message: String,
)

enum class McpJsonTargetValidationProblem {
    FILE,
    PROPERTY,
}

package de.moritzf.quota.idea.mcp

import org.tomlj.MutableTomlArray
import org.tomlj.MutableTomlEntry
import org.tomlj.MutableTomlTable
import org.tomlj.Toml
import org.tomlj.TomlArray
import org.tomlj.TomlParseResult
import org.tomlj.TomlTable
import org.tomlj.TomlWriteOptions

class McpTomlTargetUpdater {
    fun updateContent(content: String, propertyPath: String, value: String): String {
        val root = parseRoot(content)
        val target = findTarget(root, McpJsonTargetUpdater.parsePropertyPath(propertyPath))
        if (target.value().getString() == value) return content
        target.setValue(value)
        return root.toToml(TomlWriteOptions.defaults().keep(TomlWriteOptions.Keep.LAYOUT))
    }

    companion object {
        fun validateTargetContent(
            content: String,
            propertyPath: String,
        ): McpJsonTargetValidationError? =
            McpJsonTargetUpdater.validateStructuredContent(
                content,
                propertyPath,
                ::parseRoot,
                ::findTarget,
            )

        fun collectStringPropertyPaths(content: String): List<String> = buildList {
            collectPaths(parseRoot(content), emptyList(), this)
        }

        private fun collectPaths(value: Any?, path: List<String>, paths: MutableList<String>) {
            when (value) {
                is String -> paths += McpJsonTargetUpdater.formatDotPath(path)
                is TomlTable ->
                    value.keySet().forEach { key ->
                        collectPaths(value.get(listOf(key)), path + key, paths)
                    }
                is TomlArray ->
                    repeat(value.size()) { index ->
                        collectPaths(value.get(index), path + index.toString(), paths)
                    }
            }
        }

        private fun parseRoot(content: String): TomlParseResult {
            require(content.isNotBlank()) { "TOML file is empty." }
            val root = Toml.parse(content)
            require(!root.hasErrors()) {
                root.errors().joinToString("; ") { it.message ?: "Could not parse TOML file." }
            }
            return root
        }

        private fun findTarget(root: MutableTomlTable, path: List<String>): MutableTomlEntry {
            var container: Any? = root
            var entry: MutableTomlEntry? = null
            for (segment in path) {
                entry =
                    when (val current = container) {
                        is MutableTomlTable -> current.entry(listOf(segment))
                        is MutableTomlArray ->
                            segment
                                .toIntOrNull()
                                ?.takeIf { it in 0 until current.size() }
                                ?.let(current::entry)
                        else -> null
                    }
                        ?: error(
                            "TOML property path does not exist: ${McpJsonTargetUpdater.formatDotPath(path)}",
                        )
                container = entry.value().get()
            }
            require(container is String) { "TOML property path must point to a string value." }
            return checkNotNull(entry)
        }
    }
}

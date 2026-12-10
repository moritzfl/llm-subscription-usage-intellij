package de.moritzf.quota.idea.mcp

import org.snakeyaml.engine.v2.api.LoadSettings
import org.snakeyaml.engine.v2.api.lowlevel.Compose
import org.snakeyaml.engine.v2.nodes.MappingNode
import org.snakeyaml.engine.v2.nodes.Node
import org.snakeyaml.engine.v2.nodes.ScalarNode
import org.snakeyaml.engine.v2.nodes.SequenceNode
import org.snakeyaml.engine.v2.nodes.Tag

class McpYamlTargetUpdater {
    fun updateContent(content: String, propertyPath: String, value: String): String {
        val target =
            findTarget(parseRoot(content), McpJsonTargetUpdater.parsePropertyPath(propertyPath))
        if (target.value == value) return content
        val start = content.offsetByCodePoints(0, target.startMark.orElseThrow().index)
        val end = content.offsetByCodePoints(0, target.endMark.orElseThrow().index)
        return content.replaceRange(start, end, McpJsonTargetUpdater.quoteJsonString(value))
    }

    companion object {
        private val composer = Compose(LoadSettings.builder().build())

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

        private fun collectPaths(node: Node, path: List<String>, paths: MutableList<String>) {
            // An alias resolves to its anchored node. Don't offer edits that would change other
            // paths.
            if (node.anchor.isPresent) return
            when (node) {
                is ScalarNode ->
                    if (path.isNotEmpty() && node.isInlineString()) {
                        paths += McpJsonTargetUpdater.formatDotPath(path)
                    }
                is MappingNode ->
                    node.value.forEach { entry ->
                        val key =
                            (entry.keyNode as? ScalarNode)?.takeIf { it.tag == Tag.STR }?.value
                        if (!key.isNullOrBlank()) collectPaths(entry.valueNode, path + key, paths)
                    }
                is SequenceNode ->
                    node.value.forEachIndexed { index, child ->
                        collectPaths(child, path + index.toString(), paths)
                    }
            }
        }

        private fun parseRoot(content: String): Node =
            composer.composeString(content).orElseThrow {
                IllegalArgumentException("YAML file is empty.")
            }

        private fun findTarget(root: Node, path: List<String>): ScalarNode {
            var node = root
            for (segment in path) {
                require(node.anchor.isEmpty) {
                    "YAML property path must not use an anchor or alias."
                }
                node =
                    when (val current = node) {
                        is MappingNode ->
                            current.value
                                .singleOrNull { entry ->
                                    (entry.keyNode as? ScalarNode)?.let {
                                        it.tag == Tag.STR && it.value == segment
                                    } == true
                                }
                                ?.valueNode
                        is SequenceNode -> segment.toIntOrNull()?.let(current.value::getOrNull)
                        else -> null
                    }
                        ?: error(
                            "YAML property path is missing or ambiguous: ${McpJsonTargetUpdater.formatDotPath(path)}",
                        )
            }
            require(node.anchor.isEmpty) { "YAML property path must not use an anchor or alias." }
            require(node is ScalarNode && node.tag == Tag.STR) {
                "YAML property path must point to a string value."
            }
            require(node.isInlineString()) {
                "YAML property path must point to a single-line string."
            }
            return node
        }

        private fun ScalarNode.isInlineString(): Boolean =
            tag == Tag.STR &&
                startMark.isPresent &&
                endMark.isPresent &&
                startMark.orElseThrow().line == endMark.orElseThrow().line
    }
}

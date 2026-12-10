package de.moritzf.quota.idea.mcp

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.io.TempDir

@OptIn(ExperimentalSerializationApi::class)
class McpJsonTargetUpdaterTest {
    private val json = Json {
        ignoreUnknownKeys = true
        allowComments = true
    }

    @Test
    fun jsoncSyncPreservesBomCrlfAndComments(@TempDir dir: Path) {
        val original =
            """
            // OpenCode 🚀
            {
              "extra": [1 /* }, ] */, {"enabled": true /* } */}],
              "mcp": {
                "servers": { "intellij": { "type": "remote", "oauth": false, "url": "http://localhost:1/stream", }, },
              },
            }
            """
                .trimIndent()
                .replace("\n", "\r\n")
        val file = dir.resolve("opencode.jsonc")
        val path = "mcp.servers.intellij.url"
        val updater = McpJsonTargetUpdater()
        for (charset in
            listOf(StandardCharsets.UTF_8, StandardCharsets.UTF_16LE, StandardCharsets.UTF_16BE)) {
            Files.write(file, ("\uFEFF" + original).toByteArray(charset))
            assertNull(McpJsonTargetUpdater.validateTargetFile(file.toString(), path))
            assertTrue(updater.updateFile(file.toString(), path, "http://localhost:42/stream"))
            val expected = original.replace("localhost:1", "localhost:42")
            assertContentEquals(
                ("\uFEFF" + expected).toByteArray(charset),
                Files.readAllBytes(file),
            )
            assertEquals(expected, McpConfigFile.read(file).content)
            assertEquals(
                false,
                updater.updateFile(file.toString(), path, "http://localhost:42/stream"),
            )
        }
    }

    @Test
    fun updatesDocumentedJsonUrlFieldsWithoutChangingClientTransport() {
        val configs =
            mapOf(
                "mcpServers.intellij.url" to
                    """{"mcpServers":{"intellij":{"type":"http","url":"OLD"}}}""",
                "mcpServers.intellij.serverUrl" to
                    """{"mcpServers":{"intellij":{"serverUrl":"OLD"}}}""",
                "mcpServers.intellij.httpUrl" to
                    """{"mcpServers":{"intellij":{"httpUrl":"OLD"}}}""",
                "mcp.intellij.url" to """{"mcp":{"intellij":{"type":"remote","url":"OLD"}}}""",
                "servers.intellij.url" to
                    """{"servers":{"intellij":{"type":"http","url":"OLD"}}}""",
                "context_servers.intellij.url" to
                    """{"context_servers":{"intellij":{"url":"OLD"}}}""",
                "/amp.mcpServers/intellij/url" to
                    """{"amp.mcpServers":{"intellij":{"url":"OLD"}}}""",
            )
        val updater = McpJsonTargetUpdater()
        val stream = "http://localhost:42/stream"
        for ((path, config) in configs) {
            assertNull(McpJsonTargetUpdater.validateTargetContent(config, path), path)
            assertEquals(
                config.replace("OLD", stream),
                updater.updateContent(config, path, stream),
                path,
            )
        }
    }

    @Test
    fun updatesVibeArrayOfTablesAndContinueYamlSequence(@TempDir dir: Path) {
        val fixtures =
            listOf(
                Triple(
                    "config.toml",
                    "mcp_servers.1.url",
                    """
                    [[mcp_servers]]
                    name = "other"
                    transport = "streamable-http"
                    url = "https://example.com/mcp"

                    [[mcp_servers]] # IntelliJ
                    name = "intellij"
                    transport = "streamable-http"
                    url = "http://localhost:1/stream" # keep me
                    """
                        .trimIndent(),
                ),
                Triple(
                    "intellij.yaml",
                    "mcpServers.1.url",
                    """
                    name: Continue 🚀
                    version: 1.0.0
                    schema: v1
                    mcpServers:
                      - name: other
                        type: streamable-http
                        url: https://example.com/mcp
                      - name: intellij
                        type: streamable-http
                        url: "http://localhost:1/stream" # keep me
                    """
                        .trimIndent(),
                ),
            )
        for ((filename, path, body) in fixtures) {
            val original = "\uFEFF" + body.replace("\n", "\r\n")
            val file = Files.writeString(dir.resolve(filename), original)
            assertNull(McpJsonTargetUpdater.validateTargetFile(file.toString(), path), filename)
            assertTrue(
                McpJsonTargetUpdater()
                    .updateFile(file.toString(), path, "http://localhost:42/stream"),
            )
            assertEquals(
                original.replace("localhost:1", "localhost:42"),
                Files.readString(file),
                filename,
            )
            val config = McpConfigFile.read(file).content
            val paths =
                if (filename.endsWith(".toml"))
                    McpTomlTargetUpdater.collectStringPropertyPaths(config)
                else McpYamlTargetUpdater.collectStringPropertyPaths(config)
            assertTrue(path in paths, filename)
        }
    }

    @Test
    fun dotPathUpdatesNestedValueAndPreservesSiblings() {
        val updated =
            McpJsonTargetUpdater()
                .updateContent(
                    """
                    {
                      "mcpServers": {
                        "jetbrains": {
                          "url": "http://localhost:1/sse",
                          "name": "IntelliJ"
                        }
                      },
                      "enabled": true
                    }
                    """
                        .trimIndent(),
                    "mcpServers.jetbrains.url",
                    "http://localhost:63342/sse",
                )

        val root = json.parseToJsonElement(updated).jsonObject
        val jetbrains = root["mcpServers"]!!.jsonObject["jetbrains"]!!.jsonObject
        assertEquals("http://localhost:63342/sse", jetbrains["url"]!!.jsonPrimitive.content)
        assertEquals("IntelliJ", jetbrains["name"]!!.jsonPrimitive.content)
        assertEquals(true, root["enabled"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun jsonUpdatePreservesExistingFormattingOutsideTargetValue() {
        val updated =
            McpJsonTargetUpdater()
                .updateContent(
                    """
                    {
                        "model":"gpt-5.4",
                        "mcpServers": { "jetbrains": { "url" : null, "name":"IntelliJ" } },
                        "enabled":true
                    }
                    """
                        .trimIndent(),
                    "mcpServers.jetbrains.url",
                    "http://localhost:63342/sse",
                )

        assertEquals(
            """
            {
                "model":"gpt-5.4",
                "mcpServers": { "jetbrains": { "url" : "http://localhost:63342/sse", "name":"IntelliJ" } },
                "enabled":true
            }
            """
                .trimIndent(),
            updated,
        )
    }

    @Test
    fun jsoncCommentsDoNotBreakRangeFinder() {
        val updated =
            McpJsonTargetUpdater()
                .updateContent(
                    """
                    {
                      // jetbrains MCP
                      "mcpServers": {
                        /* nested */
                        "jetbrains": {
                          "url": "http://localhost:1/sse"
                        }
                      }
                    }
                    """
                        .trimIndent(),
                    "mcpServers.jetbrains.url",
                    "http://localhost:63342/sse",
                )
        val parsed = json.parseToJsonElement(updated).jsonObject
        assertEquals(
            "http://localhost:63342/sse",
            parsed["mcpServers"]!!
                .jsonObject["jetbrains"]!!
                .jsonObject["url"]!!
                .jsonPrimitive
                .content,
        )
        assertTrue(updated.contains("// jetbrains MCP"))
        assertTrue(updated.contains("/* nested */"))
    }

    @Test
    fun jsonPointerUpdatesExistingNullValue() {
        val updated =
            McpJsonTargetUpdater()
                .updateContent(
                    """
                    {
                      "mcpServers": {
                        "jetbrains": {
                          "url": null
                        }
                      }
                    }
                    """
                        .trimIndent(),
                    "/mcpServers/jetbrains/url",
                    "http://localhost:63342/sse",
                )

        val root = json.parseToJsonElement(updated).jsonObject
        assertEquals(
            "http://localhost:63342/sse",
            root["mcpServers"]!!
                .jsonObject["jetbrains"]!!
                .jsonObject["url"]!!
                .jsonPrimitive
                .content,
        )
    }

    @Test
    fun escapedDotKeepsLiteralDotInPropertyName() {
        val updated =
            McpJsonTargetUpdater()
                .updateContent(
                    """
                    {
                      "mcpServers": {
                        "jetbrains.url": "http://localhost:1/sse"
                      }
                    }
                    """
                        .trimIndent(),
                    "mcpServers.jetbrains\\.url",
                    "http://localhost:63342/sse",
                )

        val root = json.parseToJsonElement(updated).jsonObject
        assertEquals(
            "http://localhost:63342/sse",
            root["mcpServers"]!!.jsonObject["jetbrains.url"]!!.jsonPrimitive.content,
        )
    }

    @Test
    fun missingPathIsRejected() {
        val error =
            assertFailsWith<IllegalStateException> {
                McpJsonTargetUpdater()
                    .updateContent(
                        "{}",
                        "mcpServers.jetbrains.url",
                        "http://localhost:63342/sse",
                    )
            }

        assertEquals("JSON property path does not exist: mcpServers.jetbrains.url", error.message)
    }

    @Test
    fun nonStringPathIsRejected() {
        val error =
            assertFailsWith<IllegalArgumentException> {
                McpJsonTargetUpdater()
                    .updateContent(
                        """
                        {
                          "mcpServers": {
                            "jetbrains": {
                              "url": true
                            }
                          }
                        }
                        """
                            .trimIndent(),
                        "mcpServers.jetbrains.url",
                        "http://localhost:63342/sse",
                    )
            }

        assertEquals("JSON property path must point to a string or null value.", error.message)
    }

    @Test
    fun targetValidationAcceptsStringAndNullOnly() {
        assertNull(
            McpJsonTargetUpdater.validateTargetContent(
                """
                {
                  "mcpServers": {
                    "jetbrains": {
                      "url": "http://localhost:1/sse",
                      "nextUrl": null
                    }
                  }
                }
                """
                    .trimIndent(),
                "mcpServers.jetbrains.url",
            ),
        )
        assertNull(
            McpJsonTargetUpdater.validateTargetContent(
                """
                {
                  "mcpServers": {
                    "jetbrains": {
                      "url": "http://localhost:1/sse",
                      "nextUrl": null
                    }
                  }
                }
                """
                    .trimIndent(),
                "mcpServers.jetbrains.nextUrl",
            ),
        )

        val missingPath =
            assertNotNull(
                McpJsonTargetUpdater.validateTargetContent("{}", "mcpServers.jetbrains.url"),
            )
        assertEquals(McpJsonTargetValidationProblem.PROPERTY, missingPath.problem)

        val nonStringPath =
            assertNotNull(
                McpJsonTargetUpdater.validateTargetContent(
                    """
                    {
                      "mcpServers": {
                        "jetbrains": {
                          "url": 63342
                        }
                      }
                    }
                    """
                        .trimIndent(),
                    "mcpServers.jetbrains.url",
                ),
            )
        assertEquals(McpJsonTargetValidationProblem.PROPERTY, nonStringPath.problem)
    }

    @Test
    fun formatDotPathEscapesSegments() {
        val formatted =
            McpJsonTargetUpdater.formatDotPath(listOf("mcpServers", "jetbrains.url", "slash\\key"))

        assertEquals("mcpServers.jetbrains\\.url.slash\\\\key", formatted)
        assertEquals(
            listOf("mcpServers", "jetbrains.url", "slash\\key"),
            McpJsonTargetUpdater.parsePropertyPath(formatted),
        )
    }

    @Test
    fun likelyMcpServerPathPrefersUrlLeaf() {
        val likelyPath =
            McpJsonTargetUpdater.findLikelyMcpServerPath(
                listOf(
                    "mcpServers.jetbrains",
                    "mcpServers.jetbrains.command",
                    "mcpServers.jetbrains.url",
                    "servers.other.url",
                ),
            )

        assertEquals("mcpServers.jetbrains.url", likelyPath)
    }

    @Test
    fun likelyMcpServerPathRecognizesVsCodeAndZed() {
        val likelyPath =
            McpJsonTargetUpdater.findLikelyMcpServerPath(
                listOf(
                    "mcpServers.github.url",
                    "servers.jetbrains.url",
                    "tooling.intellijMcp.endpoint",
                ),
            )

        assertEquals("servers.jetbrains.url", likelyPath)
        assertEquals(
            "context_servers.intellij.url",
            McpJsonTargetUpdater.findLikelyMcpServerPath(
                listOf("context_servers.intellij.url", "misc.intellij.url"),
            ),
        )
    }

    @Test
    fun likelyMcpServerPathAcceptsIdea() {
        val likelyPath =
            McpJsonTargetUpdater.findLikelyMcpServerPath(
                listOf(
                    "mcp_servers.github.url",
                    "mcp_servers.idea.url",
                ),
            )

        assertEquals("mcp_servers.idea.url", likelyPath)
    }

    @Test
    fun tomlDotPathUpdatesNestedValueAndPreservesSiblings() {
        val updated =
            McpTomlTargetUpdater()
                .updateContent(
                    """
                    model = "gpt-5.4"
                    [mcp_servers.idea]
                    url = "http://127.0.0.1:1/stream"

                    [projects."/Users/moritz/Desktop/git/pebble"]
                    trust_level = "trusted"
                    """
                        .trimIndent(),
                    "mcp_servers.idea.url",
                    "http://127.0.0.1:64342/stream",
                )

        assertEquals(
            """
            model = "gpt-5.4"
            [mcp_servers.idea]
            url = "http://127.0.0.1:64342/stream"

            [projects."/Users/moritz/Desktop/git/pebble"]
            trust_level = "trusted"
            """
                .trimIndent(),
            updated,
        )
    }

    @Test
    fun tomlUpdatePreservesExistingFormattingOutsideTargetValue() {
        val updated =
            McpTomlTargetUpdater()
                .updateContent(
                    """
                    model = "gpt-5.4"
                    [mcp_servers.idea]
                    url    = "http://127.0.0.1:1/stream" # keep comment
                    name = "IntelliJ"
                    """
                        .trimIndent(),
                    "mcp_servers.idea.url",
                    "http://127.0.0.1:64342/stream",
                )

        assertEquals(
            """
            model = "gpt-5.4"
            [mcp_servers.idea]
            url    = "http://127.0.0.1:64342/stream" # keep comment
            name = "IntelliJ"
            """
                .trimIndent(),
            updated,
        )
    }

    @Test
    fun tomlNonStringPathIsRejected() {
        val error =
            assertFailsWith<IllegalArgumentException> {
                McpTomlTargetUpdater()
                    .updateContent(
                        """
                        [mcp_servers.idea]
                        url = true
                        """
                            .trimIndent(),
                        "mcp_servers.idea.url",
                        "http://127.0.0.1:64342/stream",
                    )
            }

        assertEquals("TOML property path must point to a string value.", error.message)
    }

    @Test
    fun tomlStringPropertyPathsAreCollectedForChooser() {
        val paths =
            McpTomlTargetUpdater.collectStringPropertyPaths(
                """
                model = "gpt-5.4"
                [mcp_servers.idea]
                url = "http://127.0.0.1:1/stream"
                enabled = true
                """
                    .trimIndent(),
            )

        assertEquals(listOf("mcp_servers.idea.url", "model"), paths.sorted())
    }

    @Test
    fun yamlDotPathUpdatesNestedValueAndPreservesSiblings() {
        val updated =
            McpYamlTargetUpdater()
                .updateContent(
                    """
                    model: gpt-5.4
                    mcp_servers:
                      idea:
                        url: http://127.0.0.1:1/stream
                    projects:
                      /Users/moritz/Desktop/git/pebble:
                        trust_level: trusted
                    """
                        .trimIndent(),
                    "mcp_servers.idea.url",
                    "http://127.0.0.1:64342/stream",
                )

        assertEquals(
            """
            model: gpt-5.4
            mcp_servers:
              idea:
                url: "http://127.0.0.1:64342/stream"
            projects:
              /Users/moritz/Desktop/git/pebble:
                trust_level: trusted
            """
                .trimIndent(),
            updated,
        )
    }

    @Test
    fun yamlUpdatePreservesExistingFormattingOutsideTargetValue() {
        val updated =
            McpYamlTargetUpdater()
                .updateContent(
                    """
                    model: gpt-5.4
                    mcp_servers:
                      idea:
                        url: http://127.0.0.1:1/stream # keep comment
                        name: IntelliJ
                    """
                        .trimIndent(),
                    "mcp_servers.idea.url",
                    "http://127.0.0.1:64342/stream",
                )

        assertEquals(
            """
            model: gpt-5.4
            mcp_servers:
              idea:
                url: "http://127.0.0.1:64342/stream" # keep comment
                name: IntelliJ
            """
                .trimIndent(),
            updated,
        )
    }

    @Test
    fun yamlUpdatePreservesCrlfLineEndings() {
        val updated =
            McpYamlTargetUpdater()
                .updateContent(
                    "mcp_servers:\r\n  idea:\r\n    url: http://127.0.0.1:1/stream\r\n",
                    "mcp_servers.idea.url",
                    "http://127.0.0.1:64342/stream",
                )

        assertTrue(updated.contains("\r\n"))
        assertTrue(updated.contains("http://127.0.0.1:64342/stream"))
        assertEquals(false, updated.replace("\r\n", "").contains("\n"))
    }

    @Test
    fun yamlNonStringPathIsRejected() {
        val error =
            assertFailsWith<IllegalArgumentException> {
                McpYamlTargetUpdater()
                    .updateContent(
                        """
                        mcp_servers:
                          idea:
                            url: true
                        """
                            .trimIndent(),
                        "mcp_servers.idea.url",
                        "http://127.0.0.1:64342/stream",
                    )
            }

        assertEquals("YAML property path must point to a string value.", error.message)
    }

    @Test
    fun plainTextTargetIsConfiguredWithoutPropertyPath() {
        val textTarget =
            McpServerSyncTarget(
                jsonFilePath = "/tmp/intellij-mcp-url.txt",
                formatType = McpServerSyncFormat.TEXT.name,
            )
        val configTarget = McpServerSyncTarget(jsonFilePath = "/tmp/config.json")

        assertTrue(textTarget.isConfigured())
        assertEquals(McpServerSyncFormat.TEXT, textTarget.normalized().format())
        assertEquals(false, configTarget.isConfigured())
    }

    @Test
    fun autoFormatTreatsPlainTextExtensionsAsText() {
        listOf(
                "intellij-mcp-url.txt",
                "intellij-mcp-url.text",
                "intellij-mcp-url.config",
                "intellij-mcp-url.setting",
                "INTELLIJ-MCP-URL.TXT",
            )
            .forEach { fileName ->
                val target = McpServerSyncTarget(jsonFilePath = "/tmp/$fileName")
                assertEquals(McpServerSyncFormat.TEXT, target.effectiveFormat(), fileName)
                assertTrue(target.isConfigured(), fileName)
            }

        val multiLineConfig = McpServerSyncTarget(jsonFilePath = "/tmp/app.conf")
        assertEquals(McpServerSyncFormat.JSON, multiLineConfig.effectiveFormat())

        val directory = Files.createTempDirectory("mcp-text-target")
        try {
            val file = directory.resolve("intellij-mcp-url.config")
            McpJsonTargetUpdater().updateFile(file.toString(), "", "http://127.0.0.1:64342/stream")

            assertEquals("http://127.0.0.1:64342/stream", Files.readString(file))
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun plainTextUpdateWritesOnlyUrlAndCreatesMissingFile() {
        val directory = Files.createTempDirectory("mcp-text-target")
        try {
            val file = directory.resolve("nested/intellij.url")
            val updater = McpJsonTargetUpdater()

            assertTrue(
                updater.updateFile(
                    file.toString(),
                    "",
                    "http://127.0.0.1:64342/stream",
                    McpServerSyncFormat.TEXT,
                ),
            )
            assertEquals("http://127.0.0.1:64342/stream", Files.readString(file))

            assertEquals(
                false,
                updater.updateFile(
                    file.toString(),
                    "",
                    "http://127.0.0.1:64342/stream",
                    McpServerSyncFormat.TEXT,
                ),
            )
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun explicitPlainTextFormatIgnoresExistingConfigContent() {
        val directory = Files.createTempDirectory("mcp-text-target")
        try {
            val file = directory.resolve("target.json")
            Files.writeString(file, """{"mcpServers": {}}""")

            McpJsonTargetUpdater()
                .updateFile(
                    file.toString(),
                    "",
                    "http://127.0.0.1:64342/sse",
                    McpServerSyncFormat.TEXT,
                )

            assertEquals("http://127.0.0.1:64342/sse", Files.readString(file))
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun plainTextTargetValidationAcceptsMissingFileAndRejectsDirectory() {
        val directory = Files.createTempDirectory("mcp-text-target")
        try {
            assertNull(
                McpJsonTargetUpdater.validateTargetFile(
                    directory.resolve("missing/url.txt").toString(),
                    "",
                    McpServerSyncFormat.TEXT,
                ),
            )
            assertNotNull(
                McpJsonTargetUpdater.validateTargetFile(
                    directory.toString(),
                    "",
                    McpServerSyncFormat.TEXT,
                ),
            )
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun yamlStringPropertyPathsAreCollectedForChooser() {
        val paths =
            McpYamlTargetUpdater.collectStringPropertyPaths(
                """
                model: gpt-5.4
                mcp_servers:
                  idea:
                    url: http://127.0.0.1:1/stream
                    enabled: true
                """
                    .trimIndent(),
            )

        assertEquals(listOf("mcp_servers.idea.url", "model"), paths.sorted())
    }
}

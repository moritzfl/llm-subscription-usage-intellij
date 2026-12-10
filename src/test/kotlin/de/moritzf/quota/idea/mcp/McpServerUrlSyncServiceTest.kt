package de.moritzf.quota.idea.mcp

import com.intellij.openapi.util.JDOMUtil
import com.intellij.util.xmlb.XmlSerializer
import de.moritzf.quota.idea.settings.QuotaSettingsState
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.jupiter.api.io.TempDir

class McpServerUrlSyncServiceTest {
    @Test
    fun savedSseTargetReceivesStreamableHttpWithoutRecreatingTheTarget(@TempDir dir: Path) {
        val xml =
            """
            <component name="OpenAiUsageQuotaSettings">
              <option name="syncIntellijMcpServerUrl" value="true" />
              <option name="mcpServerSyncTargets">
                <list>
                  <McpServerSyncTarget>
                    <option name="jsonFilePath" value="client.jsonc" />
                    <option name="jsonPropertyPath" value="mcpServers.intellij.url" />
                    <option name="transportType" value="SSE" />
                  </McpServerSyncTarget>
                </list>
              </option>
            </component>
            """
                .trimIndent()
        val oldUrl = "http://localhost:63342/sse"
        val newUrl = "http://127.0.0.1:64342/stream"
        val original = """{"mcpServers":{"intellij":{"type":"http","url":"$oldUrl"}}}"""
        val file = Files.writeString(dir.resolve("client.jsonc"), original)
        val settings =
            QuotaSettingsState().apply {
                loadState(
                    XmlSerializer.deserialize(JDOMUtil.load(xml), QuotaSettingsState::class.java),
                )
                val target = mcpServerSyncTargets.single()
                assertEquals("client.jsonc", target.jsonFilePath)
                target.jsonFilePath = file.toString()
            }
        val scheduler = Executors.newSingleThreadScheduledExecutor()
        val sync =
            McpServerUrlSyncService(
                settingsProvider = { settings },
                urlProvider = { newUrl },
                scheduler = scheduler,
            )
        try {
            sync.syncNowAsync()
            scheduler.submit {}.get(5, TimeUnit.SECONDS)
            assertEquals(original.replace(oldUrl, newUrl), Files.readString(file))
        } finally {
            sync.dispose()
            scheduler.shutdownNow()
        }
    }
}

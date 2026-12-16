package de.moritzf.quota.idea.settings

import de.moritzf.quota.idea.mcp.McpJsonTargetValidationProblem.FILE
import de.moritzf.quota.idea.mcp.McpJsonTargetValidationProblem.PROPERTY
import de.moritzf.quota.idea.mcp.McpServerSyncTarget
import java.nio.file.Path
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class McpTargetDraftTest {
    @Test
    fun onlyAnUntouchedRowIsIgnored() {
        assertTrue(McpServerSyncTarget(" ", "").isEmptyRow())
        val drafts =
            listOf(
                McpServerSyncTarget("config.json") to PROPERTY,
                McpServerSyncTarget(" ", "server.url") to FILE,
                McpServerSyncTarget(formatType = "TEXT") to FILE,
                McpServerSyncTarget("client.txt", formatType = "YAML") to PROPERTY,
            )
        for ((target, problem) in drafts) {
            assertFalse(target.isEmptyRow())
            assertEquals(problem, target.validationError(checkFile = false)?.problem)
            assertEquals(problem, target.validationError(checkFile = true)?.problem)
        }
    }

    @Test
    fun pausedSyncCanKeepAnOfflineFileAndTextNeedsNoProperty(@TempDir dir: Path) {
        val file = dir.resolve("client.json")
        val target = McpServerSyncTarget(file.toString(), "server.url")
        assertNull(target.validationError(checkFile = false))
        assertEquals(FILE, target.validationError(checkFile = true)?.problem)
        file.writeText("""{"server":{"wrong":"url"}}""")
        assertEquals(PROPERTY, target.validationError(checkFile = true)?.problem)
        file.writeText("""{"server":{"url":"http://localhost:1234/stream"}}""")
        assertNull(target.validationError(checkFile = true))
        val text = McpServerSyncTarget(dir.resolve("endpoint.txt").toString())
        assertFalse(text.isEmptyRow())
        assertNull(text.validationError(checkFile = true))
        assertEquals(FILE, text.copy(jsonFilePath = "\u0000.txt").validationError(true)?.problem)
    }
}

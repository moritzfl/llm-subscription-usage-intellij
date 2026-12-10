package de.moritzf.quota.idea.mcp

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/** A structured sync file, with its original byte order mark and encoding. */
internal class McpConfigFile
private constructor(
    private val path: Path,
    private val charset: Charset,
    private val bom: ByteArray,
    val content: String,
) {
    fun update(updated: String): Boolean {
        if (content == updated) return false
        Files.write(path, bom + updated.toByteArray(charset))
        return true
    }

    companion object {
        private val encodings =
            listOf(
                byteArrayOf(0, 0, 0xFE.toByte(), 0xFF.toByte()) to Charset.forName("UTF-32BE"),
                byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0, 0) to Charset.forName("UTF-32LE"),
                byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) to StandardCharsets.UTF_8,
                byteArrayOf(0xFE.toByte(), 0xFF.toByte()) to StandardCharsets.UTF_16BE,
                byteArrayOf(0xFF.toByte(), 0xFE.toByte()) to StandardCharsets.UTF_16LE,
            )

        fun read(path: Path): McpConfigFile {
            val bytes = Files.readAllBytes(path)
            val (bom, charset) =
                encodings.firstOrNull { (prefix) ->
                    bytes.size >= prefix.size && prefix.indices.all { bytes[it] == prefix[it] }
                } ?: (byteArrayOf() to StandardCharsets.UTF_8)
            val data = ByteBuffer.wrap(bytes, bom.size, bytes.size - bom.size)
            return McpConfigFile(path, charset, bom, charset.newDecoder().decode(data).toString())
        }
    }
}

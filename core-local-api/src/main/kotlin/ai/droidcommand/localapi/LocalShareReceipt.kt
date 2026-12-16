package ai.droidcommand.localapi

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

data class LocalShareReceipt(
    val atMs: Long,
    val appName: String,
    val method: String,
    val path: String,
    val status: Int,
    val promptTokens: Int,
    val completionTokens: Int,
    val detail: String,
)

interface LocalShareReceiptStore {
    fun record(receipt: LocalShareReceipt): Boolean

    fun all(): List<LocalShareReceipt>
}

class InMemoryLocalShareReceiptStore(private val capacity: Int = 5_000) : LocalShareReceiptStore {
    private val items = mutableListOf<LocalShareReceipt>()

    @Synchronized
    override fun record(receipt: LocalShareReceipt): Boolean {
        if (items.size >= capacity) return false
        items += receipt
        return true
    }

    @Synchronized
    override fun all(): List<LocalShareReceipt> = items.toList()
}

/**
 * Append-only JSONL receipts. Fields are app name, time, path, status and token counts.
 * Prompt text is never written.
 */
class JsonFileLocalShareReceiptStore(private val file: Path, private val capacity: Int = 5_000) : LocalShareReceiptStore {
    private val lock = Any()

    init {
        file.parent?.let { Files.createDirectories(it) }
        if (!Files.exists(file)) Files.write(file, ByteArray(0), StandardOpenOption.CREATE)
    }

    override fun record(receipt: LocalShareReceipt): Boolean = synchronized(lock) {
        if (lineCount() >= capacity) return false
        val line = buildString {
            append("{\"atMs\":").append(receipt.atMs)
            append(",\"appName\":").append(jsonString(receipt.appName))
            append(",\"method\":").append(jsonString(receipt.method))
            append(",\"path\":").append(jsonString(receipt.path))
            append(",\"status\":").append(receipt.status)
            append(",\"promptTokens\":").append(receipt.promptTokens)
            append(",\"completionTokens\":").append(receipt.completionTokens)
            append(",\"detail\":").append(jsonString(LocalShareLog.redact(receipt.detail)))
            append("}\n")
        }
        Files.write(file, line.toByteArray(), StandardOpenOption.APPEND)
        true
    }

    override fun all(): List<LocalShareReceipt> = synchronized(lock) {
        if (!Files.exists(file)) return emptyList()
        Files.readAllLines(file).mapNotNull { line ->
            if (line.isBlank()) return@mapNotNull null
            runCatching { parseLine(line) }.getOrNull()
        }
    }

    private fun lineCount(): Int =
        if (!Files.exists(file)) 0 else Files.newBufferedReader(file).use { it.lines().filter { line -> line.isNotBlank() }.count().toInt() }

    private fun parseLine(line: String): LocalShareReceipt? {
        fun field(name: String): String? {
            val key = "\"$name\":"
            val i = line.indexOf(key)
            if (i < 0) return null
            var p = i + key.length
            while (p < line.length && line[p].isWhitespace()) p++
            if (p >= line.length) return null
            return if (line[p] == '"') {
                val end = line.indexOf('"', p + 1)
                if (end < 0) null else line.substring(p + 1, end)
            } else {
                val end = line.indexOfAny(charArrayOf(',', '}'), p).let { if (it < 0) line.length else it }
                line.substring(p, end).trim()
            }
        }
        return LocalShareReceipt(
            atMs = field("atMs")?.toLongOrNull() ?: return null,
            appName = field("appName") ?: return null,
            method = field("method") ?: "",
            path = field("path") ?: "",
            status = field("status")?.toIntOrNull() ?: 0,
            promptTokens = field("promptTokens")?.toIntOrNull() ?: 0,
            completionTokens = field("completionTokens")?.toIntOrNull() ?: 0,
            detail = field("detail") ?: "",
        )
    }

    private fun jsonString(value: String): String = buildString {
        append('"')
        for (c in value) {
            when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                else -> append(c)
            }
        }
        append('"')
    }
}

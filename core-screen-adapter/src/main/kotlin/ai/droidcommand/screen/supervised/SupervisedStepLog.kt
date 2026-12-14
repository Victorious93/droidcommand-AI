package ai.droidcommand.screen.supervised

import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

data class SupervisedReceipt(
    val runId: String,
    val stepIndex: Int,
    val proposed: String,
    val approval: String,
    val result: String,
    val beforeThumb: String,
    val afterThumb: String,
    val atMs: Long,
) {
    fun line(): String = listOf(
        runId, stepIndex.toString(), escape(proposed), approval, escape(result),
        beforeThumb, afterThumb, atMs.toString(),
    ).joinToString("\t")

    companion object {
        fun parse(line: String): SupervisedReceipt? {
            val parts = line.split('\t')
            if (parts.size < 8) return null
            return SupervisedReceipt(
                runId = parts[0],
                stepIndex = parts[1].toIntOrNull() ?: return null,
                proposed = unescape(parts[2]),
                approval = parts[3],
                result = unescape(parts[4]),
                beforeThumb = parts[5],
                afterThumb = parts[6],
                atMs = parts[7].toLongOrNull() ?: return null,
            )
        }

        private fun escape(text: String): String = text.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n")
        private fun unescape(text: String): String = text.replace("\\n", "\n").replace("\\t", "\t").replace("\\\\", "\\")
    }
}

interface SupervisedStepLog {
    fun append(receipt: SupervisedReceipt): Boolean
    fun all(): List<SupervisedReceipt>
}

class InMemorySupervisedStepLog(private val capacity: Int = 10_000) : SupervisedStepLog {
    private val items = mutableListOf<SupervisedReceipt>()

    @Synchronized
    override fun append(receipt: SupervisedReceipt): Boolean {
        if (items.size >= capacity) return false
        items += receipt
        return true
    }

    @Synchronized
    override fun all(): List<SupervisedReceipt> = items.toList()
}

/** Phone-only JSON-lines-style TSV log. Never uploaded. */
class FileSupervisedStepLog(private val file: Path, private val capacity: Int = 10_000) : SupervisedStepLog {
    init {
        file.parent?.let { Files.createDirectories(it) }
        if (!Files.exists(file)) Files.write(file, ByteArray(0), StandardOpenOption.CREATE)
    }

    @Synchronized
    override fun append(receipt: SupervisedReceipt): Boolean {
        if (count() >= capacity) return false
        Files.write(file, (receipt.line() + "\n").toByteArray(), StandardOpenOption.APPEND)
        return true
    }

    @Synchronized
    override fun all(): List<SupervisedReceipt> =
        Files.readAllLines(file).mapNotNull { it.trim().takeIf(String::isNotEmpty)?.let(SupervisedReceipt::parse) }

    private fun count(): Int = Files.newBufferedReader(file).use { it.lines().filter { line -> line.isNotBlank() }.count().toInt() }

    fun replaceAll(items: List<SupervisedReceipt>) {
        val parent = file.parent
        if (parent != null) Files.createDirectories(parent)
        val tmp = file.resolveSibling("${file.fileName}.tmp")
        Files.write(tmp, items.joinToString("") { it.line() + "\n" }.toByteArray())
        try {
            Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING)
        }
    }
}

package ai.droidcommand.llm.local

import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.readText
import kotlin.io.path.writeText

/**
 * One local speed-test result. Saved on this phone only. Never uploaded.
 * [loadMillis] is set when a cold load was timed; a warm test may leave it null
 * and still report [tokensPerSecond] from tokens that already came out.
 */
data class SavedSpeedTest(
    val modelId: String,
    val tokensPerSecond: Double,
    val backend: String,
    val savedAtMs: Long,
    val loadMillis: Long? = null,
    val firstTextMillis: Double? = null,
    val generatedTokens: Int? = null,
)

interface SpeedTestStore {
    fun load(): List<SavedSpeedTest>

    fun save(sample: SavedSpeedTest)

    fun find(modelId: String): SavedSpeedTest? = load().firstOrNull { it.modelId == modelId }
}

class InMemorySpeedTestStore : SpeedTestStore {
    private val lock = Any()
    private val samples = linkedMapOf<String, SavedSpeedTest>()

    override fun load(): List<SavedSpeedTest> = synchronized(lock) { samples.values.toList() }

    override fun save(sample: SavedSpeedTest) {
        synchronized(lock) { samples[sample.modelId] = sample }
    }
}

/**
 * One properties-style file. Missing or garbled content is an empty list, never a throw.
 * Nothing here is a Hugging Face token or a settings backup.
 */
class FileSpeedTestStore(private val file: Path) : SpeedTestStore {
    override fun load(): List<SavedSpeedTest> {
        if (!Files.isRegularFile(file)) return emptyList()
        val text = runCatching { file.readText() }.getOrElse { return emptyList() }
        return decode(text)
    }

    override fun save(sample: SavedSpeedTest) {
        val next = load().filterNot { it.modelId == sample.modelId } + sample
        val parent = file.parent
        if (parent != null) Files.createDirectories(parent)
        val tmp = file.resolveSibling("${file.fileName}.tmp")
        tmp.writeText(encode(next))
        try {
            Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        fun encode(samples: List<SavedSpeedTest>): String = buildString {
            appendLine("# droidcommand local speed tests — this phone only, never uploaded")
            for (sample in samples) {
                append("id=").append(escape(sample.modelId))
                append(";tps=").append(sample.tokensPerSecond)
                append(";backend=").append(escape(sample.backend))
                append(";at=").append(sample.savedAtMs)
                sample.loadMillis?.let { append(";loadMs=").append(it) }
                sample.firstTextMillis?.let { append(";firstMs=").append(it) }
                sample.generatedTokens?.let { append(";tokens=").append(it) }
                appendLine()
            }
        }

        fun decode(text: String): List<SavedSpeedTest> {
            val out = ArrayList<SavedSpeedTest>()
            for (raw in text.lineSequence()) {
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val map = linkedMapOf<String, String>()
                for (part in line.split(';')) {
                    val eq = part.indexOf('=')
                    if (eq <= 0) continue
                    map[part.substring(0, eq)] = unescape(part.substring(eq + 1))
                }
                val id = map["id"]?.takeIf { it.isNotBlank() } ?: continue
                val tps = map["tps"]?.toDoubleOrNull() ?: continue
                val backend = map["backend"]?.takeIf { it.isNotBlank() } ?: continue
                val at = map["at"]?.toLongOrNull() ?: continue
                out += SavedSpeedTest(
                    modelId = id,
                    tokensPerSecond = tps,
                    backend = backend,
                    savedAtMs = at,
                    loadMillis = map["loadMs"]?.toLongOrNull(),
                    firstTextMillis = map["firstMs"]?.toDoubleOrNull(),
                    generatedTokens = map["tokens"]?.toIntOrNull(),
                )
            }
            return out
        }

        private fun escape(value: String): String =
            value.replace("\\", "\\\\").replace(";", "\\;").replace("\n", " ")

        private fun unescape(value: String): String = buildString(value.length) {
            var i = 0
            while (i < value.length) {
                val ch = value[i]
                if (ch == '\\' && i + 1 < value.length) {
                    append(value[i + 1])
                    i += 2
                } else {
                    append(ch)
                    i++
                }
            }
        }
    }
}

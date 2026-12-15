package ai.droidcommand.llm.litert

import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * A `.litertlm` file the owner picked. [sha256] is "unchanged since import", not a claim about a trusted source.
 * [path] is the absolute file used at load time (a copy under app storage, or the original on disk).
 */
data class LiteRtModelRecord(
    val id: String,
    val displayName: String,
    val fileName: String,
    val sha256: String,
    val sizeBytes: Long,
    val importedAtMillis: Long,
    val path: String,
    val contextTokens: Int = DEFAULT_CONTEXT_TOKENS,
) {
    val label: String get() = displayName

    init {
        require(id.isNotBlank()) { "id must not be blank" }
        require(sha256.matches(SHA256_HEX)) { "sha256 must be 64 lowercase hex characters" }
        require(contextTokens > 0) { "contextTokens must be positive" }
        require(fileName.isNotBlank() && fileName == File(fileName).name) { "fileName must be a bare file name" }
        require(sizeBytes > 0L) { "sizeBytes must be positive" }
        require(path.isNotBlank()) { "path must not be blank" }
    }

    companion object {
        const val DEFAULT_CONTEXT_TOKENS = 4096
        private val SHA256_HEX = Regex("^[0-9a-f]{64}$")
    }
}

/** One registry line per model: percent-encoded fields joined by tabs. Pure, so it is JVM-tested. */
object LiteRtModelCodec {
    private const val SEPARATOR = "\t"
    private const val FIELDS = 8
    private val UTF8 = Charsets.UTF_8.name()

    fun encode(model: LiteRtModelRecord): String {
        val fields = listOf(
            model.id,
            model.displayName,
            model.fileName,
            model.sha256,
            model.sizeBytes.toString(),
            model.importedAtMillis.toString(),
            model.path,
            model.contextTokens.toString(),
        )
        return fields.joinToString(SEPARATOR) { URLEncoder.encode(it, UTF8) }
    }

    fun decode(line: String): LiteRtModelRecord? {
        val fields = line.split(SEPARATOR)
        if (fields.size != FIELDS) return null
        return try {
            val f = fields.map { URLDecoder.decode(it, UTF8) }
            LiteRtModelRecord(
                id = f[0],
                displayName = f[1],
                fileName = f[2],
                sha256 = f[3],
                sizeBytes = f[4].toLong(),
                importedAtMillis = f[5].toLong(),
                path = f[6],
                contextTokens = f[7].toInt(),
            )
        } catch (_: RuntimeException) {
            null
        }
    }
}

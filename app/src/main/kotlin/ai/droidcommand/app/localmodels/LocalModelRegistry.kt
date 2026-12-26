package ai.droidcommand.app.localmodels

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * The imported models, persisted as a text file in [dir]. `ModelRepository` keeps its own registry in memory only, so
 * this file is what survives an app restart. A record is loaded only while its model file is still present.
 */
class LocalModelRegistry(private val dir: File) {
    private val file = File(dir, FILE_NAME)

    fun load(): List<ImportedModel> {
        if (!file.isFile) return emptyList()
        val lines = file.readLines(Charsets.UTF_8)
        // Old readers ignore these short rows. A stale hint cannot follow a replaced file.
        val hints = lines.mapNotNull { line ->
            if (!line.startsWith("kv1\t")) return@mapNotNull null
            val fields = line.split('\t')
            if (fields.size != 3) return@mapNotNull null
            val bytes = fields[2].toLongOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
            fields[1] to bytes
        }.toMap()
        return lines
            .mapNotNull(ImportedModelCodec::decode)
            .filter(::filePresent)
            .map { it.copy(kvBytesPerToken = hints[it.metadata.sha256]) }
    }

    /** A copied model lives under [dir]; a scanned one is the file at [ImportedModel.externalPath]. */
    private fun filePresent(model: ImportedModel): Boolean {
        val external = model.externalPath?.let(::File)
        return if (external != null) external.isFile else File(dir, model.metadata.fileName).isFile
    }

    /** Writes through a temporary file, so an interrupted save leaves the previous registry in place. */
    fun save(models: List<ImportedModel>) {
        dir.mkdirs()
        val temp = File(dir, "$FILE_NAME.tmp")
        val content = models.joinToString(separator = "") { model ->
            val bytes = model.kvBytesPerToken
            val hint = if (bytes != null && bytes > 0) "kv1\t${model.metadata.sha256}\t$bytes\n" else ""
            ImportedModelCodec.encode(model) + "\n" + hint
        }
        temp.writeText(content, Charsets.UTF_8)
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    companion object {
        const val FILE_NAME = "registry.txt"
    }
}

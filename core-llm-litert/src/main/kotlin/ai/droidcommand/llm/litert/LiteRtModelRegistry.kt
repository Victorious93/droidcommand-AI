package ai.droidcommand.llm.litert

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Imported `.litertlm` models, persisted as a text file in [dir]. A record is loaded only while its file is still present. */
class LiteRtModelRegistry(private val dir: File) {
    private val file = File(dir, FILE_NAME)

    fun load(): List<LiteRtModelRecord> {
        if (!file.isFile) return emptyList()
        return file.readLines(Charsets.UTF_8)
            .mapNotNull(LiteRtModelCodec::decode)
            .filter { File(it.path).isFile }
    }

    fun save(models: List<LiteRtModelRecord>) {
        dir.mkdirs()
        val temp = File(dir, "$FILE_NAME.tmp")
        temp.writeText(models.joinToString(separator = "") { LiteRtModelCodec.encode(it) + "\n" }, Charsets.UTF_8)
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    companion object {
        const val FILE_NAME = "litert-registry.txt"
    }
}

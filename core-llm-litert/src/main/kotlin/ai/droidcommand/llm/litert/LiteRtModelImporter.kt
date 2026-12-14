package ai.droidcommand.llm.litert

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

sealed class LiteRtImportOutcome {
    data class Imported(val model: LiteRtModelRecord) : LiteRtImportOutcome()

    data class Duplicate(val id: String) : LiteRtImportOutcome()

    data class Rejected(val reason: String) : LiteRtImportOutcome()

    data class Failed(val reason: String) : LiteRtImportOutcome()
}

/**
 * Copies a user-chosen `.litertlm` into [dir] while hashing it. Nothing is kept unless the outcome is [Imported].
 * There is no download here — the owner already has the file on this phone.
 */
class LiteRtModelImporter(
    private val dir: File,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    fun importFrom(
        originalName: String,
        input: InputStream,
        expectedBytes: Long?,
        existingIds: Set<String>,
        onProgress: (Long) -> Unit = {},
        cancelled: () -> Boolean = { false },
    ): LiteRtImportOutcome {
        if (!dir.isDirectory && !dir.mkdirs()) return LiteRtImportOutcome.Failed("Could not create ${dir.path}.")
        val temp = try {
            File.createTempFile(TEMP_PREFIX, TEMP_SUFFIX, dir)
        } catch (e: IOException) {
            return LiteRtImportOutcome.Failed("Could not create a file for the import: ${e.message ?: "unknown error"}.")
        }
        var kept = false
        try {
            val head = ByteArray(HEAD_BYTES)
            val headRead = readFully(input, head)
            val header = head.copyOf(headRead)
            val early = LiteRtModelFile.check(originalName, header, expectedBytes ?: headRead.toLong())
            if (early is LiteRtFileCheck.Rejected && expectedBytes != null) return LiteRtImportOutcome.Rejected(early.reason)
            if (header.size >= 4 && header.copyOf(4).contentEquals(GGUF_MAGIC)) {
                return LiteRtImportOutcome.Rejected(LiteRtModelFile.IS_GGUF)
            }
            if (!LiteRtFileName.looksLikeLitertlm(originalName) && headRead == 0) {
                return LiteRtImportOutcome.Rejected(LiteRtModelFile.NOT_LITERTLM)
            }
            val digest = MessageDigest.getInstance("SHA-256")
            digest.update(header)
            var size = header.size.toLong()
            temp.outputStream().use { out ->
                out.write(header)
                val buffer = ByteArray(COPY_BUFFER_BYTES)
                while (true) {
                    if (cancelled()) return LiteRtImportOutcome.Failed("Import cancelled. Nothing was kept.")
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    digest.update(buffer, 0, n)
                    size += n
                    onProgress(size)
                }
            }
            when (val check = LiteRtModelFile.check(originalName, header, size)) {
                is LiteRtFileCheck.Rejected -> return LiteRtImportOutcome.Rejected(check.reason)
                LiteRtFileCheck.Ok -> Unit
            }
            val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
            val id = ID_PREFIX + sha256.take(ID_HASH_CHARS)
            if (id in existingIds) return LiteRtImportOutcome.Duplicate(id)
            val target = File(dir, id + LiteRtFileName.EXTENSION)
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            kept = true
            return LiteRtImportOutcome.Imported(
                LiteRtModelRecord(
                    id = id,
                    displayName = LiteRtFileName.displayLabel(LiteRtFileName.resolve(originalName) ?: originalName),
                    fileName = target.name,
                    sha256 = sha256,
                    sizeBytes = size,
                    importedAtMillis = nowMillis(),
                    path = target.absolutePath,
                ),
            )
        } catch (e: IOException) {
            return LiteRtImportOutcome.Failed("The import was interrupted (${e.message ?: e.javaClass.simpleName}). Nothing was kept.")
        } finally {
            if (!kept) temp.delete()
        }
    }

    fun importExisting(file: File, existingIds: Set<String>): LiteRtImportOutcome {
        when (val check = LiteRtModelFile.checkFile(file)) {
            is LiteRtFileCheck.Rejected -> return LiteRtImportOutcome.Rejected(check.reason)
            LiteRtFileCheck.Ok -> Unit
        }
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(COPY_BUFFER_BYTES)
                var size = 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                    size += n
                }
                val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
                val id = ID_PREFIX + sha256.take(ID_HASH_CHARS)
                if (id in existingIds) return LiteRtImportOutcome.Duplicate(id)
                LiteRtImportOutcome.Imported(
                    LiteRtModelRecord(
                        id = id,
                        displayName = LiteRtFileName.displayLabel(file.name),
                        fileName = file.name,
                        sha256 = sha256,
                        sizeBytes = size,
                        importedAtMillis = nowMillis(),
                        path = file.canonicalPath,
                    ),
                )
            }
        } catch (e: IOException) {
            LiteRtImportOutcome.Failed("Import failed: ${e.message ?: e.javaClass.simpleName}.")
        }
    }

    private fun readFully(input: InputStream, dest: ByteArray): Int {
        var offset = 0
        while (offset < dest.size) {
            val n = input.read(dest, offset, dest.size - offset)
            if (n < 0) break
            offset += n
        }
        return offset
    }

    companion object {
        const val ID_PREFIX = "litert-"
        private const val ID_HASH_CHARS = 16
        private const val TEMP_PREFIX = "litert-import-"
        private const val TEMP_SUFFIX = ".part"
        private const val COPY_BUFFER_BYTES = 64 * 1024
        private const val HEAD_BYTES = 8
        private val GGUF_MAGIC = "GGUF".toByteArray(Charsets.US_ASCII)
    }
}

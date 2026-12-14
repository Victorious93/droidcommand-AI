package ai.droidcommand.llm.litert

import java.io.File
import java.io.IOException

sealed class LiteRtFileCheck {
    data object Ok : LiteRtFileCheck()

    data class Rejected(val reason: String) : LiteRtFileCheck()
}

/**
 * Cheap checks before a `.litertlm` file is copied or loaded. This is a sanity check, not a format parser:
 * LiteRT-LM's own loader still has to accept the bytes. A GGUF file is refused here so it cannot be
 * silently fed to the faster engine.
 */
object LiteRtModelFile {
    private val GGUF_MAGIC = "GGUF".toByteArray(Charsets.US_ASCII)

    const val NOT_LITERTLM = "Pick a file whose name ends in .litertlm."
    const val IS_GGUF = "This is a GGUF file. Use Pick a .gguf file for the usual on-phone engine."
    const val EMPTY = "This file is empty, so it cannot be used as a faster-engine model."
    const val UNAVAILABLE =
        "The faster engine is not available on this phone. This build only includes it for arm64 devices. " +
            "GGUF models still work."

    fun check(name: String, head: ByteArray, sizeBytes: Long): LiteRtFileCheck {
        if (sizeBytes <= 0L) return LiteRtFileCheck.Rejected(EMPTY)
        if (head.size >= GGUF_MAGIC.size && head.copyOf(GGUF_MAGIC.size).contentEquals(GGUF_MAGIC)) {
            return LiteRtFileCheck.Rejected(IS_GGUF)
        }
        if (!LiteRtFileName.looksLikeLitertlm(name)) return LiteRtFileCheck.Rejected(NOT_LITERTLM)
        return LiteRtFileCheck.Ok
    }

    fun checkFile(file: File): LiteRtFileCheck {
        if (!file.isFile) return LiteRtFileCheck.Rejected("The file is no longer there.")
        val size = file.length()
        val head = try {
            file.inputStream().use { input ->
                val buf = ByteArray(GGUF_MAGIC.size)
                val n = input.read(buf)
                if (n <= 0) ByteArray(0) else buf.copyOf(n)
            }
        } catch (e: IOException) {
            return LiteRtFileCheck.Rejected("Could not read the file: ${e.message ?: e.javaClass.simpleName}.")
        }
        return check(file.name, head, size)
    }
}

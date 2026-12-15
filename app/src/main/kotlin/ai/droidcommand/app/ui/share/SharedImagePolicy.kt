package ai.droidcommand.app.ui.share

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/** The preview decoder accepts a single bounded snapshot. It never opens a URI itself. */
internal object SharedImagePolicy {
    private const val MAX_BYTES = 4 * 1024 * 1024
    private const val MAX_SIDE = 4096
    private const val MAX_PIXELS = 4_000_000L
    private val pngSignature = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)
    private val jpegSignature = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte())

    fun allowsMime(type: String?): Boolean = type == "image/png" || type == "image/jpeg"

    fun matchesMime(bytes: ByteArray, type: String): Boolean {
        val signature = when (type) {
            "image/png" -> pngSignature
            "image/jpeg" -> jpegSignature
            else -> return false
        }
        return bytes.size in signature.size..MAX_BYTES && signature.indices.all { bytes[it] == signature[it] }
    }

    fun allowsDimensions(width: Int, height: Int): Boolean =
        width in 1..MAX_SIDE && height in 1..MAX_SIDE && width.toLong() * height <= MAX_PIXELS

    /** Caller owns the stream. Cancellation is cooperative; this does not interrupt a blocking source. */
    fun snapshot(input: InputStream, cancelled: () -> Boolean): ByteArray? {
        val result = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        return try {
            while (!cancelled()) {
                val remaining = MAX_BYTES - result.size()
                val count = input.read(buffer, 0, minOf(buffer.size, remaining + 1))
                if (count == -1) return if (cancelled() || result.size() == 0) null else result.toByteArray()
                if (count !in 1..minOf(buffer.size, remaining)) return null
                result.write(buffer, 0, count)
            }
            null
        } catch (_: IOException) {
            null
        }
    }
}

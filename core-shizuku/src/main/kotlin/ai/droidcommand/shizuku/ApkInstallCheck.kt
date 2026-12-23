package ai.droidcommand.shizuku

import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/**
 * Checks shared by the app process and the Shizuku user service before an APK is installed.
 * Pure JVM, so it is tested without a device.
 */
object ApkInstallCheck {
    /** Upper bound on an APK this path will copy and install. */
    const val MAX_APK_BYTES: Long = 512L * 1024 * 1024

    private val SHA256_HEX = Regex("^[0-9a-f]{64}$")
    private val ZIP_MAGIC = byteArrayOf(0x50, 0x4B, 0x03, 0x04)

    /** Lower-case hex SHA-256, exactly 64 characters. Upper case is refused so one value has one spelling. */
    fun isSha256Hex(value: String): Boolean = SHA256_HEX.matches(value)

    /** An APK is a ZIP file: it starts with the local file header magic. */
    fun looksLikeApk(firstBytes: ByteArray): Boolean =
        firstBytes.size >= ZIP_MAGIC.size && ZIP_MAGIC.indices.all { firstBytes[it] == ZIP_MAGIC[it] }

    /** Result of copying an APK while hashing it. */
    sealed class Copy {
        data class Ok(val sha256: String, val bytes: Long) : Copy()
        data class Refused(val reason: String) : Copy()
    }

    /**
     * Copies [input] to [target] while computing its SHA-256, refusing anything over [maxBytes], empty, or not
     * starting like an APK. [target] is deleted on every refusal. The caller compares the returned digest.
     */
    fun copyHashing(input: InputStream, target: File, maxBytes: Long = MAX_APK_BYTES): Copy {
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        val head = ByteArray(4)
        var headFilled = 0
        try {
            target.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (n == 0) continue
                    total += n
                    if (total > maxBytes) {
                        out.close()
                        target.delete()
                        return Copy.Refused("The APK is larger than ${maxBytes / (1024 * 1024)} MiB")
                    }
                    if (headFilled < head.size) {
                        val take = minOf(head.size - headFilled, n)
                        System.arraycopy(buf, 0, head, headFilled, take)
                        headFilled += take
                    }
                    digest.update(buf, 0, n)
                    out.write(buf, 0, n)
                }
            }
        } catch (t: Throwable) {
            target.delete()
            return Copy.Refused("Could not read the APK (${t.javaClass.simpleName})")
        }
        if (total == 0L) {
            target.delete()
            return Copy.Refused("The APK is empty")
        }
        if (!looksLikeApk(head)) {
            target.delete()
            return Copy.Refused("The file is not an APK")
        }
        return Copy.Ok(digest.digest().joinToString("") { "%02x".format(it) }, total)
    }
}

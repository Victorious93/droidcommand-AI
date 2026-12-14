package ai.droidcommand.skills.importing

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipInputStream

/** One regular file taken from a zip after path and size checks. Directories are dropped. */
internal data class SafeZipFile(val relativePath: String, val bytes: ByteArray) {
    override fun equals(other: Any?): Boolean =
        other is SafeZipFile && relativePath == other.relativePath && bytes.contentEquals(other.bytes)

    override fun hashCode(): Int = 31 * relativePath.hashCode() + bytes.contentHashCode()
}

internal sealed class SafeZipResult {
    data class Files(val files: List<SafeZipFile>) : SafeZipResult()

    data class Failure(val reason: String) : SafeZipResult()
}

/**
 * Reads a zip as a flat list of regular files. Rejects path traversal, absolute
 * paths, zip64, nested archives, oversize entries, and Unix symlink entries
 * recorded in the central directory. Never creates filesystem links: callers
 * only receive bytes.
 */
internal object ZipGuard {
    private val LOCAL_SIG = byteArrayOf(0x50, 0x4b, 0x03, 0x04)
    private val ZIP64_LOCATOR_SIG = byteArrayOf(0x50, 0x4b, 0x06, 0x07)

    fun looksLikeZip(bytes: ByteArray, fileName: String): Boolean {
        if (fileName.substringAfterLast('.', "").equals("zip", ignoreCase = true)) return true
        if (bytes.size >= 4 && bytes.copyOfRange(0, 4).contentEquals(LOCAL_SIG)) return true
        if (bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4b.toByte() &&
            bytes[2] == 0x05.toByte() && bytes[3] == 0x06.toByte()
        ) {
            return true
        }
        return false
    }

    fun extract(bytes: ByteArray, limits: SkillImportLimits): SafeZipResult {
        if (bytes.size > limits.maxTotalBytes) {
            return SafeZipResult.Failure("this zip is larger than ${limits.maxTotalBytes} bytes")
        }
        if (contains(bytes, ZIP64_LOCATOR_SIG)) {
            return SafeZipResult.Failure("zip64 archives are not accepted")
        }
        val central = ZipCentralDirectory.parse(bytes)
            ?: return SafeZipResult.Failure("the zip central directory could not be read")
        if (central.any { it.isUnixSymlink }) {
            return SafeZipResult.Failure("symbolic links inside a zip are not accepted")
        }
        val symlinkNames = central.filter { it.isUnixSymlink }.map { it.name }.toSet()

        val out = mutableListOf<SafeZipFile>()
        var total = 0L
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val rawName = entry.name
                if (entry.isDirectory || rawName.endsWith("/")) continue
                if (rawName in symlinkNames || entry.isUnixSymlinkHint()) {
                    return SafeZipResult.Failure("symbolic links inside a zip are not accepted")
                }
                val relative = normalizeZipPath(rawName)
                    ?: return SafeZipResult.Failure("refused zip path '$rawName' (absolute, traversal, or unsafe name)")
                if (isArchiveName(relative)) {
                    return SafeZipResult.Failure("nested archives are not accepted ($relative)")
                }
                if (out.size >= limits.maxFiles) {
                    return SafeZipResult.Failure("a skill zip may contain at most ${limits.maxFiles} files")
                }
                if (entry.size > limits.maxFileBytes) {
                    return SafeZipResult.Failure("$relative is larger than ${limits.maxFileBytes} bytes")
                }
                val fileBytes = readCapped(zip, limits.maxFileBytes)
                    ?: return SafeZipResult.Failure("$relative is larger than ${limits.maxFileBytes} bytes (zip bomb guard)")
                if (looksLikeNestedZip(relative, fileBytes)) {
                    return SafeZipResult.Failure("nested archives are not accepted ($relative)")
                }
                total += fileBytes.size
                if (total > limits.maxTotalBytes) {
                    return SafeZipResult.Failure("uncompressed contents are larger than ${limits.maxTotalBytes} bytes")
                }
                out += SafeZipFile(relative, fileBytes)
            }
        }
        if (out.isEmpty()) {
            return SafeZipResult.Failure("the zip did not contain any files")
        }
        return SafeZipResult.Files(stripSingleRootFolder(out))
    }

    internal fun normalizeZipPath(raw: String): String? {
        if (raw.isEmpty() || raw.contains('\u0000')) return null
        val unified = raw.replace('\\', '/')
        if (unified.startsWith("/") || unified.startsWith("//")) return null
        if (unified.length >= 2 && unified[1] == ':' && unified[0].isLetter()) return null
        val parts = unified.split('/').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        if (parts.any { it == "." || it == ".." }) return null
        val safe = parts.map { sanitizeSegment(it) }
        if (safe.any { it.isEmpty() }) return null
        return safe.joinToString("/")
    }

    internal fun sanitizeSegment(segment: String): String {
        val cleaned = buildString(segment.length) {
            for (ch in segment) {
                when {
                    ch.isLetterOrDigit() || ch == '-' || ch == '_' || ch == '.' -> append(ch)
                    else -> append('_')
                }
            }
        }.trim('.', ' ')
        return cleaned
    }

    private fun stripSingleRootFolder(files: List<SafeZipFile>): List<SafeZipFile> {
        val firstParts = files.map { it.relativePath.substringBefore('/', missingDelimiterValue = "") }
        if (firstParts.any { it.isEmpty() }) return files
        val root = firstParts.first()
        if (firstParts.any { it != root }) return files
        val stripped = files.map { file ->
            val rest = file.relativePath.substringAfter('/', missingDelimiterValue = "")
            if (rest.isEmpty()) return files
            file.copy(relativePath = rest)
        }
        return stripped
    }

    private fun readCapped(zip: ZipInputStream, max: Long): ByteArray? {
        val buffer = ByteArrayOutputStream()
        val chunk = ByteArray(8 * 1024)
        var total = 0L
        while (true) {
            val n = zip.read(chunk)
            if (n < 0) break
            total += n
            if (total > max) return null
            buffer.write(chunk, 0, n)
        }
        return buffer.toByteArray()
    }

    private fun isArchiveName(path: String): Boolean {
        val ext = path.substringAfterLast('.', "").lowercase()
        return ext in ARCHIVE_EXTENSIONS
    }

    private fun looksLikeNestedZip(path: String, bytes: ByteArray): Boolean {
        if (isArchiveName(path)) return true
        if (bytes.size >= 4 && bytes.copyOfRange(0, 4).contentEquals(LOCAL_SIG)) return true
        return false
    }

    private fun contains(haystack: ByteArray, needle: ByteArray): Boolean {
        if (needle.size > haystack.size) return false
        outer@ for (i in 0..haystack.size - needle.size) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return true
        }
        return false
    }

    private fun java.util.zip.ZipEntry.isUnixSymlinkHint(): Boolean {
        val extra = extra ?: return false
        // ASi Unix extra field "un" (0x756e) stores a Unix mode.
        var i = 0
        while (i + 4 <= extra.size) {
            val header = (extra[i].toInt() and 0xff) or ((extra[i + 1].toInt() and 0xff) shl 8)
            val size = (extra[i + 2].toInt() and 0xff) or ((extra[i + 3].toInt() and 0xff) shl 8)
            val start = i + 4
            val end = start + size
            if (end > extra.size) break
            if (header == 0x756e && size >= 6) {
                val mode = (extra[start + 4].toInt() and 0xff) or ((extra[start + 5].toInt() and 0xff) shl 8)
                if (mode and 0xF000 == 0xA000) return true
            }
            i = end
        }
        return false
    }

    private val ARCHIVE_EXTENSIONS = setOf(
        "zip", "jar", "apk", "aab", "aar", "war", "ear", "7z", "rar",
        "tar", "gz", "tgz", "bz2", "xz", "lz", "zst",
    )
}

/** Central-directory records: used to see Unix symlink bits ZipInputStream does not expose. */
internal data class ZipCdEntry(
    val name: String,
    val versionMadeBy: Int,
    val externalAttributes: Long,
) {
    val isUnixSymlink: Boolean
        get() {
            val host = (versionMadeBy shr 8) and 0xff
            if (host != 3) return false // 3 = Unix
            val mode = ((externalAttributes shr 16) and 0xffff).toInt()
            return mode and 0xF000 == 0xA000
        }
}

internal object ZipCentralDirectory {
    private val EOCD = byteArrayOf(0x50, 0x4b, 0x05, 0x06)
    private val CENTRAL = 0x02014b50

    fun parse(bytes: ByteArray): List<ZipCdEntry>? {
        val eocd = findEocd(bytes) ?: return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.position(eocd)
        if (buf.remaining() < 22) return null
        buf.int // sig
        buf.short // disk
        buf.short // cd disk
        buf.short // entries on disk
        val totalEntries = buf.short.toInt() and 0xffff
        val cdSize = buf.int.toLong() and 0xffff_ffffL
        val cdOffset = buf.int.toLong() and 0xffff_ffffL
        if (cdOffset < 0 || cdOffset + cdSize > bytes.size) return null
        buf.position(cdOffset.toInt())
        val entries = ArrayList<ZipCdEntry>(totalEntries)
        repeat(totalEntries) {
            if (buf.remaining() < 46) return null
            val sig = buf.int
            if (sig != CENTRAL) return null
            val versionMadeBy = buf.short.toInt() and 0xffff
            buf.short // needed
            buf.short // flags
            buf.short // method
            buf.short // time
            buf.short // date
            buf.int // crc
            buf.int // compressed
            buf.int // uncompressed size (checked while streaming, not from this header)
            val nameLen = buf.short.toInt() and 0xffff
            val extraLen = buf.short.toInt() and 0xffff
            val commentLen = buf.short.toInt() and 0xffff
            buf.short // disk start
            buf.short // internal attrs
            val extAttr = buf.int.toLong() and 0xffff_ffffL
            buf.int // local header offset
            if (buf.remaining() < nameLen + extraLen + commentLen) return null
            val nameBytes = ByteArray(nameLen)
            buf.get(nameBytes)
            buf.position(buf.position() + extraLen + commentLen)
            val name = String(nameBytes, Charsets.UTF_8)
            entries += ZipCdEntry(name, versionMadeBy, extAttr)
        }
        return entries
    }

    private fun findEocd(bytes: ByteArray): Int? {
        val min = 22
        if (bytes.size < min) return null
        val maxComment = minOf(0xffff, bytes.size - min)
        for (comment in 0..maxComment) {
            val pos = bytes.size - min - comment
            if (pos < 0) return null
            if (bytes[pos] == EOCD[0] && bytes[pos + 1] == EOCD[1] &&
                bytes[pos + 2] == EOCD[2] && bytes[pos + 3] == EOCD[3]
            ) {
                val declaredComment = (bytes[pos + 20].toInt() and 0xff) or
                    ((bytes[pos + 21].toInt() and 0xff) shl 8)
                if (declaredComment == comment) return pos
            }
        }
        return null
    }
}

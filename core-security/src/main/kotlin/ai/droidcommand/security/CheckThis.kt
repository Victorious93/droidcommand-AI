package ai.droidcommand.security

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URI
import java.security.MessageDigest
import java.util.Base64

/** What the bytes of a shared file really are, from their first bytes, whatever the name or type says. */
enum class SharedKind(val label: String) {
    APK("an Android app"),
    ZIP("a zip archive"),
    PDF("a PDF"),
    IMAGE("a picture"),
    PROGRAM("a program"),
    OTHER("a file"),
}

/** What VirusTotal said about a file or link, already turned into words. */
data class VtVerdict(val finding: PhoneSecurityFinding, val known: Boolean)

/**
 * The share-menu "Check this" checks that run on the phone, and the reading of VirusTotal's answers. Pure and
 * device-free so it is tested on the JVM. None of these can promise a file or link is safe: they flag tricks that
 * malware and phishing commonly use, and known-bad items that VirusTotal's engines recognise.
 */
object CheckThis {
    /** VirusTotal's simple upload takes files up to 32 MB; larger files need a separate upload address. */
    const val MAX_FILE_BYTES = 32 * 1024 * 1024

    private val SHORTENERS = setOf(
        "bit.ly", "tinyurl.com", "t.co", "goo.gl", "is.gd", "ow.ly", "buff.ly", "rebrand.ly", "cutt.ly",
        "shorturl.at", "tiny.cc", "rb.gy", "s.id", "t.ly",
    )
    private val URL_IN_TEXT = Regex("""(?i)\b(?:https?|ftp|javascript|data|intent|file)://?[^\s<>"']+""")
    private val json = Json { ignoreUnknownKeys = true }

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** VirusTotal's id for a link: the link in URL-safe base64 with the padding taken off. */
    fun vtUrlId(url: String): String = Base64.getUrlEncoder().withoutPadding().encodeToString(url.toByteArray(Charsets.UTF_8))

    /** The first link in shared text, or the whole text when it is one link with no scheme, like `example.com/x`. */
    fun firstLink(text: String): String? {
        URL_IN_TEXT.find(text)?.let { return it.value.trimEnd('.', ',', ')', ']', '!', '?', ';', ':') }
        val t = text.trim()
        if (t.isEmpty() || t.any { it.isWhitespace() } || '.' !in t) return null
        return "https://$t"
    }

    fun sniff(head: ByteArray): SharedKind = when {
        head.startsWith(byteArrayOf(0x50, 0x4B, 0x03, 0x04)) -> if (containsAscii(head, "AndroidManifest.xml") || containsAscii(head, "classes.dex")) SharedKind.APK else SharedKind.ZIP
        head.startsWith("%PDF-".toByteArray()) -> SharedKind.PDF
        head.startsWith(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)) -> SharedKind.IMAGE
        head.startsWith(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())) -> SharedKind.IMAGE
        head.startsWith("GIF8".toByteArray()) -> SharedKind.IMAGE
        head.size >= 12 && head.startsWith("RIFF".toByteArray()) && head.copyOfRange(8, 12).contentEquals("WEBP".toByteArray()) -> SharedKind.IMAGE
        head.startsWith(byteArrayOf(0x7F, 0x45, 0x4C, 0x46)) -> SharedKind.PROGRAM
        head.startsWith("dex\n".toByteArray()) -> SharedKind.PROGRAM
        head.startsWith("MZ".toByteArray()) -> SharedKind.PROGRAM
        else -> SharedKind.OTHER
    }

    /** Checks a shared file's own bytes. [name] and [mime] are what the sharing app claimed. */
    fun fileFindings(name: String?, mime: String?, bytes: ByteArray): List<PhoneSecurityFinding> {
        val kind = sniff(bytes)
        val out = mutableListOf<PhoneSecurityFinding>()
        val claimed = claimedKind(name, mime)
        out += if (claimed != null && claimed != kind && !(claimed == SharedKind.ZIP && kind == SharedKind.APK)) {
            val result = if (kind == SharedKind.APK || kind == SharedKind.PROGRAM) CheckResult.RISK else CheckResult.ATTENTION
            PhoneSecurityFinding("file_type", "Not what it says", result, "It's named or sent as ${claimed.label}, but it's really ${kind.label}.")
        } else {
            PhoneSecurityFinding("file_type", "File type", CheckResult.GOOD, "It's ${kind.label}, as it says.")
        }
        when (kind) {
            SharedKind.PDF -> out += pdfFinding(bytes)
            SharedKind.IMAGE -> out += imageFinding(bytes)
            SharedKind.APK -> out += PhoneSecurityFinding("file_app", "Android app", CheckResult.INFO, "Install apps only from someone you trust. VirusTotal below can tell you if it's known malware.")
            SharedKind.PROGRAM -> out += PhoneSecurityFinding("file_program", "Program", CheckResult.ATTENTION, "This is a program, not a document. Don't run it unless you know where it came from.")
            else -> Unit
        }
        return out
    }

    /** Checks a link's shape for the tricks phishing links use. Does not open the link. */
    fun linkFindings(link: String): List<PhoneSecurityFinding> {
        val uri = runCatching { URI(link) }.getOrNull()
            ?: return listOf(PhoneSecurityFinding("link_shape", "Link", CheckResult.ATTENTION, "This doesn't read as a normal web link."))
        val scheme = uri.scheme?.lowercase()
        if (scheme != "https" && scheme != "http") {
            return listOf(PhoneSecurityFinding("link_scheme", "Not a web link", CheckResult.ATTENTION, "It starts with ${scheme ?: "nothing"}:, which can run code or open an app instead of a page."))
        }
        val host = (uri.host ?: uri.rawAuthority?.substringAfterLast('@')?.substringBefore(':'))?.lowercase().orEmpty()
        val out = mutableListOf<PhoneSecurityFinding>()
        if (scheme == "http") out += PhoneSecurityFinding("link_http", "Not encrypted", CheckResult.INFO, "It uses http, so anything you type there can be read on the way.")
        if (uri.rawUserInfo != null) out += PhoneSecurityFinding("link_userinfo", "Hidden real address", CheckResult.RISK, "Everything before the @ is ignored. It really goes to $host.")
        if (isIpLiteral(host)) out += PhoneSecurityFinding("link_ip", "Bare number address", CheckResult.ATTENTION, "It goes to a number, not a named site. Real companies rarely send links like this.")
        if (host.split('.').any { it.startsWith("xn--") } || host.any { it.code > 127 }) {
            out += PhoneSecurityFinding("link_lookalike", "Look-alike letters", CheckResult.ATTENTION, "The site name uses letters from other alphabets, which can make it look like a site it isn't.")
        }
        if (host in SHORTENERS) out += PhoneSecurityFinding("link_short", "Short link", CheckResult.INFO, "A short link hides where it really goes.")
        if (host.count { it == '.' } >= 4) out += PhoneSecurityFinding("link_deep", "Long site name", CheckResult.INFO, "The real site is the last part: ${host.split('.').takeLast(2).joinToString(".")}.")
        if (uri.path.orEmpty().lowercase().endsWith(".apk")) out += PhoneSecurityFinding("link_apk", "Downloads an app", CheckResult.ATTENTION, "Opening it downloads an Android app.")
        if (out.isEmpty()) out += PhoneSecurityFinding("link_shape", "Link shape", CheckResult.GOOD, "No common phishing tricks in the address. It goes to $host.")
        return out
    }

    /** Reads VirusTotal's answer to a file or link lookup. [status] is the HTTP status code. */
    fun readReport(status: Int, body: String): VtVerdict = when (status) {
        200 -> statsVerdict(parse(body)?.obj("data")?.obj("attributes"), "last_analysis_stats")
        404 -> VtVerdict(PhoneSecurityFinding("vt", "VirusTotal", CheckResult.UNKNOWN, "VirusTotal hasn't seen this before."), known = false)
        else -> VtVerdict(problem(status), known = false)
    }

    /** Reads an analysis after an upload or a link scan. Null while VirusTotal is still working. */
    fun readAnalysis(status: Int, body: String): VtVerdict? {
        if (status != 200) return VtVerdict(problem(status), known = false)
        val attributes = parse(body)?.obj("data")?.obj("attributes")
        val state = attributes?.get("status")?.jsonPrimitive?.content
        if (state != "completed") return null
        return statsVerdict(attributes, "stats")
    }

    /** The analysis id VirusTotal gives back after an upload or a link scan request. */
    fun readAnalysisId(status: Int, body: String): String? =
        if (status != 200) null else parse(body)?.obj("data")?.get("id")?.jsonPrimitive?.content?.takeIf { it.isNotBlank() && it.length <= 200 }

    fun problem(status: Int): PhoneSecurityFinding = PhoneSecurityFinding(
        "vt",
        "VirusTotal",
        CheckResult.UNKNOWN,
        when (status) {
            401, 403 -> "VirusTotal didn't accept your key. Check it on the Phone security page."
            413 -> "The file is too big for VirusTotal's upload."
            429 -> "Your VirusTotal key hit its limit. Try again in a minute."
            -1 -> "Couldn't reach VirusTotal. Check the connection and try again."
            else -> "VirusTotal answered with an error ($status)."
        },
    )

    private fun statsVerdict(attributes: JsonObject?, key: String): VtVerdict {
        val stats = attributes?.obj(key) ?: return VtVerdict(problem(0), known = false)
        val malicious = stats.count("malicious")
        val suspicious = stats.count("suspicious")
        val engines = listOf("malicious", "suspicious", "harmless", "undetected").sumOf { stats.count(it) }
        val label = attributes["popular_threat_classification"]?.jsonObject?.get("suggested_threat_label")?.jsonPrimitive?.content
        val named = if (label.isNullOrBlank()) "" else " It's known as $label."
        val finding = when {
            malicious >= 3 -> PhoneSecurityFinding("vt", "VirusTotal: harmful", CheckResult.RISK, "$malicious of $engines engines call this harmful.$named")
            malicious >= 1 || suspicious >= 1 -> PhoneSecurityFinding("vt", "VirusTotal: some doubt", CheckResult.ATTENTION, "${malicious + suspicious} of $engines engines flagged this. A few flags can be false alarms.$named")
            else -> PhoneSecurityFinding("vt", "VirusTotal: nothing found", CheckResult.GOOD, "None of $engines engines flagged this. That isn't proof it's safe.")
        }
        return VtVerdict(finding, known = true)
    }

    private fun pdfFinding(bytes: ByteArray): PhoneSecurityFinding {
        val signs = listOf("/JavaScript" to "runs scripts", "/JS" to "runs scripts", "/OpenAction" to "acts when opened", "/Launch" to "can start a program", "/EmbeddedFile" to "carries files inside")
            .filter { (token, _) -> containsAscii(bytes, token) }.map { it.second }.distinct()
        return if (signs.isEmpty()) {
            PhoneSecurityFinding("file_pdf", "PDF contents", CheckResult.GOOD, "No scripts, auto-actions or hidden files found.")
        } else {
            PhoneSecurityFinding("file_pdf", "PDF contents", CheckResult.ATTENTION, "This PDF ${signs.joinToString(", ")}. Most PDFs don't. Open it only in a viewer that blocks scripts.")
        }
    }

    private fun imageFinding(bytes: ByteArray): PhoneSecurityFinding {
        val end = imageEnd(bytes)
        val tail = if (end in 1 until bytes.size) bytes.copyOfRange(end, bytes.size) else ByteArray(0)
        val hidden = tail.isNotEmpty() && sniffAnywhere(tail)
        return when {
            hidden -> PhoneSecurityFinding("file_image", "Hidden data in picture", CheckResult.RISK, "There's an archive or program tucked after the picture itself.")
            tail.size > 1024 -> PhoneSecurityFinding("file_image", "Extra data in picture", CheckResult.INFO, "There's extra data after the picture. Some phones and editors add this.")
            else -> PhoneSecurityFinding("file_image", "Picture contents", CheckResult.GOOD, "Nothing tucked inside the picture.")
        }
    }

    /** Where a PNG's IEND chunk or a JPEG's last end marker finishes, or -1 when this check doesn't cover the format. */
    private fun imageEnd(b: ByteArray): Int {
        if (b.startsWith(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47))) {
            val i = indexOf(b, "IEND".toByteArray())
            return if (i < 0) -1 else i + 8
        }
        if (b.startsWith(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))) {
            for (i in b.size - 2 downTo 2) if (b[i] == 0xFF.toByte() && b[i + 1] == 0xD9.toByte()) return i + 2
        }
        return -1
    }

    private fun sniffAnywhere(tail: ByteArray): Boolean =
        indexOf(tail, byteArrayOf(0x50, 0x4B, 0x03, 0x04)) >= 0 || indexOf(tail, byteArrayOf(0x7F, 0x45, 0x4C, 0x46)) >= 0 || indexOf(tail, "dex\n".toByteArray()) >= 0

    private fun claimedKind(name: String?, mime: String?): SharedKind? {
        val ext = name?.substringAfterLast('.', "")?.lowercase().orEmpty()
        val m = mime?.lowercase().orEmpty()
        return when {
            ext == "apk" || m == "application/vnd.android.package-archive" -> SharedKind.APK
            ext == "pdf" || m == "application/pdf" -> SharedKind.PDF
            ext in setOf("png", "jpg", "jpeg", "gif", "webp") || m.startsWith("image/") -> SharedKind.IMAGE
            ext == "zip" || m == "application/zip" -> SharedKind.ZIP
            else -> null
        }
    }

    private fun isIpLiteral(host: String): Boolean =
        host.startsWith("[") || host.split('.').let { p -> p.size == 4 && p.all { s -> s.toIntOrNull()?.let { it in 0..255 } == true } }

    private fun parse(body: String): JsonObject? = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()

    private fun JsonObject.obj(key: String): JsonObject? = runCatching { this[key]?.jsonObject }.getOrNull()

    private fun JsonObject.count(key: String): Int = runCatching { this[key]?.jsonPrimitive?.intOrNull ?: 0 }.getOrDefault(0)

    private fun ByteArray.startsWith(prefix: ByteArray): Boolean =
        size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }

    private fun containsAscii(b: ByteArray, s: String): Boolean = indexOf(b, s.toByteArray(Charsets.US_ASCII)) >= 0

    private fun indexOf(b: ByteArray, needle: ByteArray): Int {
        if (needle.isEmpty() || b.size < needle.size) return -1
        outer@ for (i in 0..b.size - needle.size) {
            for (j in needle.indices) if (b[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }
}

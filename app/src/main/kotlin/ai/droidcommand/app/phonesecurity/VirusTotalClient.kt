package ai.droidcommand.app.phonesecurity

import ai.droidcommand.config.SecretsVault
import ai.droidcommand.security.CheckThis
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.net.URLEncoder
import java.util.UUID
import javax.net.ssl.HttpsURLConnection

/** Where the owner's VirusTotal key lives. Only the Phone security page writes it; only [VirusTotalClient] reads it. */
object VirusTotalKey {
    const val SECRET_ID = "phone_security.virustotal_api_key"

    fun read(vault: SecretsVault): String? = runCatching { vault.getSecret(SECRET_ID) }.getOrNull()?.takeIf { it.isNotBlank() }

    /** Null when saved, otherwise why the key was refused. Keys are stored only in the encrypted vault. */
    fun save(vault: SecretsVault, key: String): String? {
        val k = key.trim()
        if (k.length !in 32..128 || k.any { it.isWhitespace() || it.code > 127 }) return "That doesn't look like a VirusTotal key."
        vault.putSecret(SECRET_ID, k)
        return null
    }

    fun remove(vault: SecretsVault) = vault.revokeSecret(SECRET_ID)
}

/**
 * VirusTotal's v3 API with the owner's own key, for the share-menu "Check this" screen only. It talks to one fixed
 * HTTPS host and follows no redirects. Lookups send a file's SHA-256 or the link itself; [uploadFile] sends the whole
 * file and runs only when the owner taps Upload. Uploads go out under a generic name so the file's own name stays
 * on the phone. Not run against the live service in CI.
 */
class VirusTotalClient(private val apiKey: String) {
    data class Reply(val status: Int, val body: String)

    fun lookupFile(sha256: String): Reply =
        if (sha256.matches(Regex("[0-9a-f]{64}"))) call("GET", "files/$sha256") else Reply(0, "")

    fun lookupLink(link: String): Reply = call("GET", "urls/${CheckThis.vtUrlId(link)}")

    fun analysis(id: String): Reply = call("GET", "analyses/" + URLEncoder.encode(id, "UTF-8"))

    /** Asks VirusTotal to visit and scan a link it hasn't seen. */
    fun scanLink(link: String): Reply {
        val form = "url=" + URLEncoder.encode(link, "UTF-8")
        return call("POST", "urls", form.toByteArray(Charsets.UTF_8), "application/x-www-form-urlencoded")
    }

    fun uploadFile(extension: String, bytes: ByteArray): Reply {
        if (bytes.size > CheckThis.MAX_FILE_BYTES) return Reply(413, "")
        val boundary = "----victorious-" + UUID.randomUUID().toString().replace("-", "")
        val safeExt = extension.lowercase().filter { it in 'a'..'z' || it in '0'..'9' }.take(8)
        val name = if (safeExt.isEmpty()) "shared" else "shared.$safeExt"
        val head = "--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"$name\"\r\n" +
            "Content-Type: application/octet-stream\r\n\r\n"
        val body = head.toByteArray(Charsets.US_ASCII) + bytes + "\r\n--$boundary--\r\n".toByteArray(Charsets.US_ASCII)
        return call("POST", "files", body, "multipart/form-data; boundary=$boundary", readTimeoutMs = 120_000)
    }

    private fun call(method: String, path: String, body: ByteArray? = null, type: String? = null, readTimeoutMs: Int = 30_000): Reply {
        val connection = try {
            URL(BASE + path).openConnection() as? HttpsURLConnection ?: return Reply(-1, "")
        } catch (_: IOException) {
            return Reply(-1, "")
        }
        return try {
            connection.requestMethod = method
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15_000
            connection.readTimeout = readTimeoutMs
            connection.useCaches = false
            connection.setRequestProperty("x-apikey", apiKey)
            connection.setRequestProperty("accept", "application/json")
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("content-type", type ?: "application/octet-stream")
                connection.setFixedLengthStreamingMode(body.size)
                connection.outputStream.use { it.write(body) }
            }
            val status = connection.responseCode
            val stream = if (status >= 400) connection.errorStream else connection.inputStream
            Reply(status, stream?.use { readCapped(it) }.orEmpty())
        } catch (_: IOException) {
            Reply(-1, "")
        } finally {
            connection.disconnect()
        }
    }

    private fun readCapped(input: InputStream): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            if (out.size() > MAX_REPLY_BYTES) return ""
        }
        return out.toString(Charsets.UTF_8.name())
    }

    companion object {
        const val BASE = "https://www.virustotal.com/api/v3/"
        private const val MAX_REPLY_BYTES = 1024 * 1024
    }
}

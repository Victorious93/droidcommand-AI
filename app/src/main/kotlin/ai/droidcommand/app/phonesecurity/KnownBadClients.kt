package ai.droidcommand.app.phonesecurity

import ai.droidcommand.config.SecretsVault
import ai.droidcommand.security.KnownBad
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Base64
import javax.net.ssl.HttpsURLConnection

/** SHA-256 of an installed app's main APK file, streamed. Null when Android won't let this app read it. */
object AppFingerprints {
    fun sha256(path: String?): String? = runCatching {
        val file = File(path ?: return null)
        if (!file.isFile) return null
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()
}

/** The owner's own keys and logins for phase 5, kept only in the encrypted vault. */
object KnownBadSecrets {
    const val ABUSE_CH_KEY = "phone_security.abusech_auth_key"
    const val ADGUARD_ADDRESS = "phone_security.adguard_address"
    const val ADGUARD_USER = "phone_security.adguard_username"
    const val ADGUARD_PASSWORD = "phone_security.adguard_password"

    fun read(vault: SecretsVault, id: String): String? = runCatching { vault.getSecret(id) }.getOrNull()?.takeIf { it.isNotBlank() }

    /** Null when saved, otherwise why the key was refused. */
    fun saveAbuseChKey(vault: SecretsVault, key: String): String? {
        val k = key.trim()
        if (k.length !in 16..128 || k.any { it.isWhitespace() || it.code > 127 }) return "That doesn't look like an abuse.ch Auth-Key."
        vault.putSecret(ABUSE_CH_KEY, k)
        return null
    }

    /** Null when saved, otherwise why the address or login was refused. */
    fun saveAdGuard(vault: SecretsVault, address: String, user: String, password: String): String? {
        val base = KnownBad.adGuardBase(address).getOrElse { return it.message }
        if (user.isBlank() || password.isEmpty()) return "Enter the AdGuard Home user name and password."
        if (user.length > 128 || password.length > 256) return "That user name or password is too long."
        vault.putSecret(ADGUARD_ADDRESS, base)
        vault.putSecret(ADGUARD_USER, user.trim())
        vault.putSecret(ADGUARD_PASSWORD, password)
        return null
    }

    fun remove(vault: SecretsVault, vararg ids: String) = ids.forEach { vault.revokeSecret(it) }
}

/**
 * MalwareBazaar (abuse.ch) lookups with the owner's own Auth-Key. Sends one app fingerprint per request to one fixed
 * HTTPS host, follows no redirects. The app files never leave the phone. Not run against the live service in CI.
 */
class MalwareBazaarClient(private val authKey: String) {
    data class Reply(val status: Int, val body: String)

    fun lookup(sha256: String): Reply {
        if (!sha256.matches(Regex("[0-9a-f]{64}"))) return Reply(0, "")
        val form = "query=get_info&hash=" + URLEncoder.encode(sha256, "UTF-8")
        return post(form.toByteArray(Charsets.UTF_8))
    }

    private fun post(body: ByteArray): Reply {
        val c = try {
            URL(BASE).openConnection() as? HttpsURLConnection ?: return Reply(-1, "")
        } catch (_: IOException) {
            return Reply(-1, "")
        }
        return try {
            c.requestMethod = "POST"
            c.instanceFollowRedirects = false
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.useCaches = false
            c.doOutput = true
            c.setRequestProperty("Auth-Key", authKey)
            c.setRequestProperty("content-type", "application/x-www-form-urlencoded")
            c.setFixedLengthStreamingMode(body.size)
            c.outputStream.use { it.write(body) }
            val status = c.responseCode
            Reply(status, (if (status >= 400) c.errorStream else c.inputStream)?.use { readCapped(it) }.orEmpty())
        } catch (_: IOException) {
            Reply(-1, "")
        } finally {
            c.disconnect()
        }
    }

    companion object {
        const val BASE = "https://mb-api.abuse.ch/api/v1/"
    }
}

/**
 * Reads AdGuard Home's own status and statistics on the owner's Pi, with the login they saved. Only GET requests, no
 * redirects, and plain http only to an address on their own network or VPN, checked before every request.
 */
class AdGuardHomeClient(
    private val base: String,
    user: String,
    password: String,
    private val resolve: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() },
) {
    data class Reply(val status: Int, val body: String)

    private val auth = "Basic " + Base64.getEncoder().encodeToString("$user:$password".toByteArray(Charsets.UTF_8))

    fun status(): Reply = get("/control/status")

    fun stats(): Reply = get("/control/stats")

    private fun get(path: String): Reply {
        if (!KnownBad.cleartextAllowed(base, resolve)) return Reply(-2, "")
        val c = try {
            URL(base + path).openConnection() as? HttpURLConnection ?: return Reply(-1, "")
        } catch (_: IOException) {
            return Reply(-1, "")
        }
        return try {
            c.requestMethod = "GET"
            c.instanceFollowRedirects = false
            c.connectTimeout = 8_000
            c.readTimeout = 15_000
            c.useCaches = false
            c.setRequestProperty("Authorization", auth)
            val status = c.responseCode
            Reply(status, (if (status >= 400) c.errorStream else c.inputStream)?.use { readCapped(it) }.orEmpty())
        } catch (_: IOException) {
            Reply(-1, "")
        } finally {
            c.disconnect()
        }
    }

    companion object {
        fun problem(status: Int): String? = when (status) {
            200 -> null
            -2 -> "That AdGuard Home name points outside your network, so plain http isn't used. Use https:// or the Pi's local address."
            -1 -> "Couldn't reach AdGuard Home. Check the address and that this phone is on your network or VPN."
            401, 403 -> "AdGuard Home didn't accept the user name or password."
            else -> "AdGuard Home answered with an error ($status)."
        }
    }
}

private fun readCapped(input: InputStream): String {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val n = input.read(buffer)
        if (n < 0) break
        out.write(buffer, 0, n)
        if (out.size() > 1024 * 1024) return ""
    }
    return out.toString(Charsets.UTF_8.name())
}

package ai.droidcommand.localapi

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID

data class LocalShareTokenRecord(
    val id: String,
    val appName: String,
    val createdAtMs: Long,
    val hashHex: String,
)

/** Shown once when the owner creates a token. The plaintext is never stored. */
data class LocalShareCreatedToken(
    val record: LocalShareTokenRecord,
    val plaintext: String,
)

object LocalShareTokens {
    const val PREFIX = "dca_"
    private val random = SecureRandom()
    private val dummyHash = ByteArray(32) { 0x5a }

    fun newPlaintext(): String {
        val bytes = ByteArray(32)
        random.nextBytes(bytes)
        return PREFIX + bytes.joinToString("") { b -> "%02x".format(b) }
    }

    fun newId(): String = UUID.randomUUID().toString()

    fun hashHex(plaintext: String): String = hash(plaintext).joinToString("") { b -> "%02x".format(b) }

    fun hash(plaintext: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(plaintext.toByteArray(Charsets.UTF_8))

    /**
     * Constant-time compare of [presented] against [records]. Always hashes the presented value and
     * always does at least one [MessageDigest.isEqual] so a missing token does not take a different
     * path than a wrong one.
     */
    fun authenticate(presented: String?, records: List<LocalShareTokenRecord>): LocalShareTokenRecord? {
        val presentedHash = hash(presented.orEmpty())
        var matched: LocalShareTokenRecord? = null
        if (records.isEmpty()) {
            MessageDigest.isEqual(presentedHash, dummyHash)
            presentedHash.fill(0)
            return null
        }
        for (record in records) {
            val stored = fromHex(record.hashHex) ?: continue
            val ok = MessageDigest.isEqual(presentedHash, stored)
            stored.fill(0)
            if (ok && matched == null && !presented.isNullOrBlank() && presented.startsWith(PREFIX)) {
                matched = record
            }
        }
        presentedHash.fill(0)
        return matched
    }

    fun fromHex(hex: String): ByteArray? {
        if (hex.length != 64 || hex.any { it !in "0123456789abcdefABCDEF" }) return null
        return ByteArray(32) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }
}

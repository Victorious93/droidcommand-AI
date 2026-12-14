package ai.droidcommand.localapi

import ai.droidcommand.config.EncryptedSecretsVault
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

interface LocalShareTokenStore {
    fun list(): List<LocalShareTokenRecord>

    fun create(appName: String, nowMs: Long = System.currentTimeMillis()): LocalShareCreatedToken

    fun revoke(id: String): Boolean

    fun authenticate(presented: String?): LocalShareTokenRecord?
}

class InMemoryLocalShareTokenStore : LocalShareTokenStore {
    private val lock = Any()
    private val records = linkedMapOf<String, LocalShareTokenRecord>()

    override fun list(): List<LocalShareTokenRecord> = synchronized(lock) { records.values.toList() }

    override fun create(appName: String, nowMs: Long): LocalShareCreatedToken = synchronized(lock) {
        val name = appName.trim()
        require(name.isNotEmpty()) { "Give this token a name (the app that will use it)." }
        val plaintext = LocalShareTokens.newPlaintext()
        val record = LocalShareTokenRecord(
            id = LocalShareTokens.newId(),
            appName = name,
            createdAtMs = nowMs,
            hashHex = LocalShareTokens.hashHex(plaintext),
        )
        records[record.id] = record
        LocalShareCreatedToken(record, plaintext)
    }

    override fun revoke(id: String): Boolean = synchronized(lock) { records.remove(id) != null }

    override fun authenticate(presented: String?): LocalShareTokenRecord? =
        synchronized(lock) { LocalShareTokens.authenticate(presented, records.values.toList()) }
}

/**
 * Token records (name, id, created time, SHA-256 of the bearer) stored as one encrypted vault
 * secret. The bearer plaintext is never written. A settings backup that only copies
 * [FileLocalShareSettingsStore] therefore cannot restore tokens.
 */
class VaultLocalShareTokenStore(
    private val vault: EncryptedSecretsVault,
    private val secretId: String = SECRET_ID,
) : LocalShareTokenStore {
    private val lock = Any()

    override fun list(): List<LocalShareTokenRecord> = synchronized(lock) { load() }

    override fun create(appName: String, nowMs: Long): LocalShareCreatedToken = synchronized(lock) {
        val name = appName.trim()
        require(name.isNotEmpty()) { "Give this token a name (the app that will use it)." }
        val plaintext = LocalShareTokens.newPlaintext()
        val record = LocalShareTokenRecord(
            id = LocalShareTokens.newId(),
            appName = name,
            createdAtMs = nowMs,
            hashHex = LocalShareTokens.hashHex(plaintext),
        )
        val next = load() + record
        save(next)
        LocalShareCreatedToken(record, plaintext)
    }

    override fun revoke(id: String): Boolean = synchronized(lock) {
        val current = load()
        val next = current.filterNot { it.id == id }
        if (next.size == current.size) return false
        save(next)
        true
    }

    override fun authenticate(presented: String?): LocalShareTokenRecord? =
        synchronized(lock) { LocalShareTokens.authenticate(presented, load()) }

    private fun load(): List<LocalShareTokenRecord> {
        val raw = vault.getSecret(secretId) ?: return emptyList()
        val root = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(raw) }.getOrNull() ?: return emptyList()
        val array = (root as? JsonArray) ?: (root as? JsonObject)?.get("tokens")?.jsonArray ?: return emptyList()
        return array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val appName = obj["appName"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (appName.isEmpty()) return@mapNotNull null
            val created = obj["createdAtMs"]?.jsonPrimitive?.longOrNull
                ?: obj["createdAtMs"]?.jsonPrimitive?.intOrNull?.toLong()
                ?: 0L
            val hashHex = obj["hashHex"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            if (LocalShareTokens.fromHex(hashHex) == null) return@mapNotNull null
            LocalShareTokenRecord(id, appName, created, hashHex.lowercase())
        }
    }

    private fun save(records: List<LocalShareTokenRecord>) {
        val array = JsonArray(
            records.map { record ->
                JsonObject(
                    mapOf(
                        "id" to JsonPrimitive(record.id),
                        "appName" to JsonPrimitive(record.appName),
                        "createdAtMs" to JsonPrimitive(record.createdAtMs),
                        "hashHex" to JsonPrimitive(record.hashHex),
                    ),
                )
            },
        )
        vault.putSecret(secretId, array.toString())
    }

    companion object {
        const val SECRET_ID = "local-share-tokens"
    }
}

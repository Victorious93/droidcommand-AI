package ai.droidcommand.communications

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * Victorious Framework: durable state for the communications broker. Writes are atomic (temp file, flushed to storage,
 * then moved), so a crash leaves the old state or the new state, never half of each. A file that cannot be read is moved aside, not
 * deleted: grants and approvals then read as EMPTY (no authority), and receipts report unhealthy so sends stop.
 */
internal object JsonFiles {
    fun writeAtomic(path: Path, text: String) {
        path.parent?.let { Files.createDirectories(it) }
        val tmp = path.resolveSibling(path.fileName.toString() + ".tmp")
        FileOutputStream(tmp.toFile()).use { out ->
            out.write(text.toByteArray(Charsets.UTF_8))
            out.fd.sync() // or a power cut could keep the rename and lose the contents, e.g. a send reservation
        }
        Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    /** Parsed array, or null if the file is absent. Throws if it is present but unreadable. */
    fun readArray(path: Path): JsonArray? {
        if (!Files.exists(path)) return null
        return CommsContract.JSON.parseToJsonElement(String(Files.readAllBytes(path), Charsets.UTF_8)) as JsonArray
    }

    fun quarantine(path: Path) {
        runCatching { Files.move(path, path.resolveSibling(path.fileName.toString() + ".corrupt-" + System.currentTimeMillis()), StandardCopyOption.REPLACE_EXISTING) }
    }

    fun str(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
    fun long(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.longOrNull
    fun bool(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.booleanOrNull
}

class JsonFileGrantStore(private val file: Path) : GrantStore {
    private val lock = Any()

    /**
     * Revoke marker: a revoke that cannot be written to [file] (disk full, permissions) is still in force while the app runs. So
     * a restart cannot read the older file and bring the grant back, the ids of every revoked grant are also written to this
     * small separate file (same directory, its own temp name). It is applied at load, and removed after the next successful save of
     * [file], which then holds the same revokes. A marker that cannot be read revokes every grant (fail closed). If the marker
     * cannot be written either, nothing more can be done here: the caller still gets the original error.
     */
    private val marker: Path = file.resolveSibling(file.fileName.toString() + ".revoked")
    private var cache: MutableList<CommsGrant> = load()

    private fun load(): MutableList<CommsGrant> {
        val grants = try {
            JsonFiles.readArray(file)?.map { fromJson(it as JsonObject) }?.toMutableList() ?: mutableListOf()
        } catch (_: Exception) {
            JsonFiles.quarantine(file)
            mutableListOf() // unreadable grants mean NO authority, never "everything"
        }
        val ids = try {
            // Only a confirmed absence means no pending revoke; an unreadable or linked marker is not absent.
            if (Files.notExists(marker, LinkOption.NOFOLLOW_LINKS)) return grants
            check(Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS))
            val entries = checkNotNull(JsonFiles.readArray(marker))
            check(entries.isNotEmpty()) // the revoke writer always records at least one grant id
            entries.map { entry ->
                val id = entry as? JsonPrimitive
                check(id != null && id.isString)
                id.content
            }.toSet()
        } catch (_: Exception) {
            return grants.map { it.copy(revoked = true) }.toMutableList() // unknown revokes: revoke everything
        }
        return grants.map { if (it.id in ids) it.copy(revoked = true) else it }.toMutableList()
    }

    private fun save() {
        JsonFiles.writeAtomic(file, CommsContract.JSON.encodeToString(JsonArray.serializer(), JsonArray(cache.map(::toJson))))
        runCatching { Files.deleteIfExists(marker) } // the file now holds every revoke the marker held
    }

    /** Saves after a revoke. On failure, leaves a marker so the revoke survives a restart, and rethrows the original error. */
    private fun saveRevoke() {
        try {
            save()
        } catch (e: Exception) {
            runCatching {
                JsonFiles.writeAtomic(marker, CommsContract.JSON.encodeToString(JsonArray.serializer(), JsonArray(cache.filter { it.revoked }.map { JsonPrimitive(it.id) })))
            }.onFailure { e.addSuppressed(it) }
            throw e
        }
    }

    override fun add(grant: CommsGrant) = synchronized(lock) {
        val before = cache.toMutableList()
        cache.removeAll { it.id == grant.id }
        cache.add(grant)
        try {
            save()
        } catch (e: Exception) {
            cache = before // the owner is told it failed, so it must not authorise anything
            throw e
        }
    }

    override fun list(): List<CommsGrant> = synchronized(lock) { cache.toList() }

    override fun revoke(id: String): Boolean = synchronized(lock) {
        val i = cache.indexOfFirst { it.id == id }
        if (i < 0) return false
        cache[i] = cache[i].copy(revoked = true)
        saveRevoke()
        true
    }

    override fun revokeAll(caller: String): Int = synchronized(lock) {
        var n = 0
        cache.indices.forEach { i ->
            if (cache[i].caller == caller && !cache[i].revoked) {
                cache[i] = cache[i].copy(revoked = true)
                n++
            }
        }
        if (n > 0) saveRevoke()
        n
    }

    override fun markUsed(id: String) = synchronized(lock) {
        val i = cache.indexOfFirst { it.id == id }
        if (i >= 0) {
            cache[i] = cache[i].copy(uses = cache[i].uses + 1)
            save()
        }
    }

    private fun toJson(g: CommsGrant) = buildJsonObject {
        put("id", g.id)
        put("caller", g.caller)
        g.botId?.let { put("bot", it) }
        g.contacts?.let { put("contacts", JsonArray(it.map(::JsonPrimitive))) }
        put("permissions", JsonArray(g.permissions.map { JsonPrimitive(it.name) }))
        g.expiresAtMs?.let { put("expires", it) }
        put("one_time", g.oneTime)
        put("created", g.createdAtMs)
        put("revoked", g.revoked)
        put("uses", g.uses)
    }

    private fun fromJson(o: JsonObject) = CommsGrant(
        id = JsonFiles.str(o, "id")!!, caller = JsonFiles.str(o, "caller")!!, botId = JsonFiles.str(o, "bot"),
        contacts = (o["contacts"] as? JsonArray)?.map { (it as JsonPrimitive).content }?.toSet(),
        permissions = (o["permissions"] as JsonArray).mapNotNull { runCatching { CommsPermission.valueOf((it as JsonPrimitive).content) }.getOrNull() }.toSet(),
        expiresAtMs = JsonFiles.long(o, "expires"), oneTime = JsonFiles.bool(o, "one_time") ?: false, createdAtMs = JsonFiles.long(o, "created") ?: 0L,
        revoked = JsonFiles.bool(o, "revoked") ?: false, uses = (JsonFiles.long(o, "uses") ?: 0L).toInt(),
    )
}

/** An unreadable or unknown state is loaded as DENIED: it can never turn into an approval. */
class JsonFileApprovalStore(private val file: Path) : ApprovalStore {
    override fun load(): List<ApprovalItem> = try {
        JsonFiles.readArray(file)?.map {
            val o = it as JsonObject
            ApprovalItem(
                JsonFiles.str(o, "id")!!, JsonFiles.str(o, "caller")!!, JsonFiles.str(o, "request_id")!!, JsonFiles.str(o, "hash")!!, JsonFiles.str(o, "capability")!!,
                JsonFiles.str(o, "summary").orEmpty(), JsonFiles.str(o, "bot"), JsonFiles.long(o, "created") ?: 0L, JsonFiles.long(o, "expires") ?: 0L,
                runCatching { ApprovalState.valueOf(JsonFiles.str(o, "state")!!) }.getOrDefault(ApprovalState.DENIED),
            )
        } ?: emptyList()
    } catch (_: Exception) {
        JsonFiles.quarantine(file)
        emptyList()
    }

    override fun save(items: Collection<ApprovalItem>) = JsonFiles.writeAtomic(
        file,
        CommsContract.JSON.encodeToString(
            JsonArray.serializer(),
            JsonArray(
                items.map { a ->
                    buildJsonObject {
                        put("id", a.id)
                        put("caller", a.caller)
                        put("request_id", a.requestId)
                        put("hash", a.payloadHash)
                        put("capability", a.capability)
                        put("summary", a.summary)
                        a.botId?.let { put("bot", it) }
                        put("created", a.createdAtMs)
                        put("expires", a.expiresAtMs)
                        put("state", a.state.name)
                    }
                },
            ),
        ),
    )
}

/**
 * At [capacity] only old reads are forgotten: they changed nothing, so running one again is harmless, and without this
 * ordinary reading would fill the store and stop the bridge for good. Everything else is kept, and when nothing can be
 * forgotten new work is still refused.
 */
class JsonFileReceiptStore(private val file: Path, private val capacity: Int = 5_000) : ReceiptStore {
    private val lock = Any()
    private val cache = LinkedHashMap<String, Receipt>()
    override var healthy: Boolean = true
        private set

    init {
        try {
            JsonFiles.readArray(file)?.forEach {
                val o = it as JsonObject
                val r = Receipt(
                    JsonFiles.str(o, "caller")!!, JsonFiles.str(o, "request_id")!!, JsonFiles.str(o, "hash")!!, JsonFiles.str(o, "capability")!!,
                    CommsState.valueOf(JsonFiles.str(o, "state")!!), JsonFiles.str(o, "code").orEmpty(), JsonFiles.str(o, "detail").orEmpty(),
                    JsonFiles.str(o, "result") ?: "{}", JsonFiles.str(o, "job"), JsonFiles.long(o, "finished") ?: 0L,
                )
                cache["${r.caller}|${r.requestId}"] = r
            }
        } catch (_: Exception) {
            JsonFiles.quarantine(file)
            healthy = false // receipts were lost: a resend could repeat a send, so sends stop until the owner resets it
        }
        // The unreadable file is moved aside, so the next start finds none. The kept copy is what remembers the loss.
        if (quarantined().isNotEmpty()) healthy = false
    }

    private fun quarantined(): List<Path> = file.toAbsolutePath().parent?.toFile()?.listFiles()
        ?.filter { it.name.startsWith("${file.fileName}.corrupt-") }?.map { it.toPath() }.orEmpty()

    /**
     * For the owner only, after checking what was sent: allows sends again. The unreadable copies are kept, renamed.
     * No screen calls this yet.
     */
    fun acknowledgeLoss() = synchronized(lock) {
        quarantined().forEach { Files.move(it, it.resolveSibling("reviewed-${it.fileName}"), StandardCopyOption.REPLACE_EXISTING) }
        healthy = true
    }

    override fun get(caller: String, requestId: String) = synchronized(lock) { cache["$caller|$requestId"] }

    override fun byJob(caller: String, jobId: String) = synchronized(lock) { cache.values.firstOrNull { it.caller == caller && it.jobId == jobId } }

    override fun finishedAfter(afterMs: Long) = synchronized(lock) { cache.values.filter { it.finishedAtMs > afterMs } }

    override fun putIfAbsent(r: Receipt): Receipt = synchronized(lock) {
        cache["${r.caller}|${r.requestId}"]?.let { return it }
        if (cache.size >= capacity) forgetOldReads(r.finishedAtMs)
        // Never drop evidence of what ran to make room: when full, stop accepting (the caller sees a refusal).
        if (cache.size >= capacity) return r.copy(state = CommsState.REFUSED, code = "receipt_store_full", detail = "Receipt store is full; nothing was recorded.")
        cache["${r.caller}|${r.requestId}"] = r
        try {
            persist()
        } catch (e: Exception) {
            cache.remove("${r.caller}|${r.requestId}") // not on disk, so it must not look recorded
            throw e
        }
        r
    }

    /** Not persisted on its own: the write that follows saves it, and until then the disk still holds them. */
    private fun forgetOldReads(nowMs: Long) {
        cache.values.removeAll {
            CommsCatalog.get(it.capability)?.risk == CommsRisk.READ && it.state != CommsState.RUNNING && nowMs - it.finishedAtMs > READ_RETAIN_MS
        }
    }

    override fun complete(r: Receipt) = synchronized(lock) {
        cache["${r.caller}|${r.requestId}"] = r
        persist() // if this throws, memory has the outcome and disk keeps the reservation ("unknown")
    }

    private fun persist() {
        JsonFiles.writeAtomic(
            file,
            CommsContract.JSON.encodeToString(
                JsonArray.serializer(),
                JsonArray(
                    cache.values.map { x ->
                        buildJsonObject {
                            put("caller", x.caller)
                            put("request_id", x.requestId)
                            put("hash", x.payloadHash)
                            put("capability", x.capability)
                            put("state", x.state.name)
                            put("code", x.code)
                            put("detail", x.detail)
                            put("result", x.resultJson)
                            x.jobId?.let { put("job", it) }
                            put("finished", x.finishedAtMs)
                        }
                    },
                ),
            ),
        )
    }

    companion object {
        /** Longer than a request stays valid (5 minutes) plus the allowed clock skew (2 minutes). */
        const val READ_RETAIN_MS = 10 * 60_000L
    }
}

/**
 * What the owner's own screen may do. The broker and the transport never receive this object: a request cannot reach it.
 * Every method here is for use from droidcommand-AI's UI only.
 */
class CommsAdmin(
    private val grants: GrantStore,
    private val approvals: ApprovalQueue,
    private val kill: KillSwitch,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { java.util.UUID.randomUUID().toString().replace("-", "").take(16) },
) {
    fun addGrant(
        caller: String,
        permissions: Set<CommsPermission>,
        botId: String? = null,
        contacts: Set<String>? = null,
        ttlMs: Long? = null,
        oneTime: Boolean = false,
    ): CommsGrant {
        require(caller.isNotBlank()) { "Choose an app." }
        require(permissions.isNotEmpty()) { "Choose at least one permission." }
        require(ttlMs == null || ttlMs > 0) { "A grant lifetime must be positive." }
        val g = CommsGrant(newId(), caller, botId?.takeIf { it.isNotBlank() }, contacts?.takeIf { it.isNotEmpty() }, permissions, ttlMs?.let { clock() + it }, oneTime, clock())
        grants.add(g)
        return g
    }

    fun grants(): List<CommsGrant> = grants.list().sortedByDescending { it.createdAtMs }

    fun revoke(id: String) = grants.revoke(id)

    fun revokeAll(caller: String) = grants.revokeAll(caller)

    fun pending(): List<ApprovalItem> = approvals.pending()

    fun approve(id: String) = approvals.decide(id, true)

    fun deny(id: String) = approvals.decide(id, false)

    val killEngaged get() = kill.engaged

    fun engageKill() = kill.engage()

    fun releaseKill() = kill.release()
}

package ai.droidcommand.fleet.worker

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * Protocol 1.1 (terminal + messaging) — the Kotlin twin of `victorfleet/protocol.py`'s 1.1 section. Same golden fixtures on both
 * sides (`fleet-fixtures/v1`), including the cross-implementation hashes below.
 */
object LiveProtocol {
    val OP_STATUSES = setOf("ready", "permission_needed", "owner_interaction_required", "version_outdated", "not_installed", "untrusted", "revoked", "unavailable")
    const val OP_TERMINAL = "terminal.session"
    const val OP_ONESHOT = "shell.oneshot"
    const val OP_ROOT = "terminal.root"
    const val OP_DRAFT_SMS = "message.draft.sms"
    const val OP_DRAFT_EMAIL = "message.draft.email"
    const val OP_MIC_DROIDCOMMAND = "mic.offer.droidcommand" // 1.2
    const val OP_MIC_KEYBOARD = "mic.offer.keyboard" // 1.2
    val MIC_PROVIDERS = setOf("droidcommand", "keyboard")
    val MIC_WORKER_STATES = setOf("received", "accepted", "declined", "failed", "expired")
    val PRIVILEGES = setOf("user", "root")
    val MODES = setOf("interactive", "oneshot")
    val WORKER_TERMINAL_STATES = setOf("awaiting_approval", "open", "denied", "closed", "failed", "revoked")
    val DRAFT_WORKER_STATES = setOf("received", "declined", "submitted", "failed")
    val CHUNK_KINDS = setOf("data", "resize", "signal", "eof", "exit", "close")
    val SIGNALS = setOf("INT", "TERM", "HUP", "QUIT", "TSTP", "CONT")
    const val MAX_CHUNK_BYTES = 16 * 1024
    const val MAX_COMMAND_CHARS = 4096

    private fun bad(m: String, code: String = "bad_request"): Nothing = throw FleetProtocolException(code, m)
    private fun JsonObject.s(k: String, max: Int = 4096, optional: Boolean = false): String? {
        val v = this[k]
        if (v == null) {
            if (optional) return null
            bad("field '$k' missing")
        }
        val p = v as? JsonPrimitive ?: bad("field '$k' not a string")
        if (!p.isString) bad("field '$k' not a string")
        if (p.content.length > max) bad("'$k' too long", "too_large")
        return p.content
    }
    private fun JsonObject.l(k: String): Long = (this[k] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toLongOrNull() ?: bad("field '$k' missing or not an integer")

    /** Byte-identical to `terminal_binding_hash` in Python: sha256("victorfleet-terminal-v1\n" + compact ascii JSON list). */
    fun terminalBindingHash(session: String, device: String, desktop: String, privilege: String, mode: String, command: String?, nonce: String): String {
        val list = JsonArray(listOf(session, device, desktop, privilege, mode).map(::JsonPrimitive) + (command?.let(::JsonPrimitive) ?: JsonNull) + JsonPrimitive(nonce))
        return sha("victorfleet-terminal-v1\n" + pyJson(list, false))
    }

    /** Byte-identical to `draft_content_hash` in Python (sorted keys, compact, ensure_ascii). */
    fun draftContentHash(channel: String, fields: JsonObject): String = sha("victorfleet-draft-v1\n$channel\n" + pyJson(fields, true))

    private fun sha(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    /** Python `json.dumps(x, separators=(",", ":"), ensure_ascii=True, sort_keys=sort)`. Integers/strings/bools/null/arrays/objects only. */
    fun pyJson(e: JsonElement, sort: Boolean): String = when (e) {
        is JsonNull -> "null"
        is JsonArray -> e.joinToString(",", "[", "]") { pyJson(it, sort) }
        is JsonObject -> (if (sort) e.entries.sortedBy { it.key } else e.entries.toList()).joinToString(",", "{", "}") { pyStr(it.key) + ":" + pyJson(it.value, sort) }
        is JsonPrimitive -> if (e.isString) pyStr(e.content) else e.content
    }

    internal fun pyStr(s: String): String {
        val sb = StringBuilder("\"")
        for (ch in s) when {
            ch == '"' -> sb.append("\\\"")
            ch == '\\' -> sb.append("\\\\")
            ch == '\n' -> sb.append("\\n")
            ch == '\r' -> sb.append("\\r")
            ch == '\t' -> sb.append("\\t")
            ch == '\b' -> sb.append("\\b")
            ch == '\u000c' -> sb.append("\\f")
            ch.code < 0x20 || ch.code > 0x7e -> sb.append("\\u%04x".format(ch.code))
            else -> sb.append(ch)
        }
        return sb.append('"').toString()
    }

    fun validateTerminalOpen(p: JsonObject) {
        p.s("session_id", 96)
        p.s("desktop", 128)
        if (p.s("mode", 16) !in MODES) bad("mode must be interactive|oneshot")
        if (p.s("privilege", 8) !in PRIVILEGES) bad("privilege must be user|root")
        p.l("cols")
        p.l("rows")
        p.s("nonce", 64)
        p.l("expires_ms")
        p.s("binding", 64)
        val cmd = p["command"]
        if (p.s("mode") == "oneshot") {
            val c = (cmd as? JsonPrimitive)?.contentOrNull
            if (c.isNullOrBlank() || c.length > MAX_COMMAND_CHARS) bad("oneshot needs a command")
        } else if (cmd != null && cmd !is JsonNull) {
            bad("interactive sessions carry no command")
        }
    }

    fun validateTerminalStatus(p: JsonObject) {
        p.s("session_id", 96)
        val st = p.s("state", 24)
        if (st !in WORKER_TERMINAL_STATES) bad("terminal_status.state invalid")
        p.s("binding", 64, true)
        p.s("reason", 256, true)
        if (st == "open" && p["binding"] == null) bad("an 'open' status must echo the approval binding")
    }

    fun validateDraftStatus(p: JsonObject) {
        p.s("draft_id", 96)
        if (p.s("state", 16) !in DRAFT_WORKER_STATES) bad("draft_status.state invalid")
        p.s("content_hash", 64, true)
        p.s("detail", 256, true)
    }

    fun validateDraftDeliver(p: JsonObject) {
        p.s("draft_id", 96)
        p.s("origin", 128)
        p.l("expires_ms")
        val ch = p.s("channel", 8)
        if (ch != "sms" && ch != "email") bad("channel must be sms|email")
        val d = p["draft"] as? JsonObject ?: bad("draft missing")
        val allowed = if (ch == "sms") setOf("to", "body", "sim_hint") else setOf("to", "cc", "bcc", "subject", "body", "account_hint", "attachments")
        (d.keys - allowed).takeIf { it.isNotEmpty() }?.let { bad("unknown draft fields: $it") }
        if ((d["to"] as? JsonArray).isNullOrEmpty()) bad("a draft needs recipients")
        d.s("body", 100_000)
        if (draftContentHash(ch!!, d) != p.s("content_hash", 64)) bad("content_hash does not match the draft")
    }

    /** 1.2: the `vmic1;…` offer (holds a one-time secret). Twin of `validate_mic_offer` in victorfleet/protocol.py. */
    fun validateMicOffer(p: JsonObject) {
        p.s("offer_id", 96)
        val provider = p.s("provider", 16)
        if (provider !in MIC_PROVIDERS) bad("mic_offer.provider invalid")
        val parts = p.s("offer", 1024)!!.split(";")
        if (parts[0] != "vmic1" || parts.size != 10) bad("mic_offer.offer is not a vmic1 offer")
        if (parts[7] != provider) bad("mic_offer.provider does not match the offer")
        p.s("pc_name", 80)
        p.l("expires_ms")
        p["read"]?.let { if (boolOf(it) == null) bad("mic_offer.read must be a boolean") }
    }

    fun validateMicStatus(p: JsonObject) {
        p.s("offer_id", 96)
        if (p.s("state", 16) !in MIC_WORKER_STATES) bad("mic_status.state invalid")
        p.s("detail", 256, true)
    }

    // ---------------------------------------------------------------------------------------------------------------- 1.3 remote wipe

    /** Operation the phone reports for the signed remote wipe of VictorLaunch's Island work profile. */
    const val OP_REMOTE_WIPE = "island.wipe.remote"
    val WIPE_SCOPES = setOf("island", "phone")

    /** The rooted whole-phone wipe (scope `phone`), reported separately so the coordinator can show its readiness. */
    const val OP_REMOTE_PHONE_WIPE = "phone.wipe.remote"
    val WIPE_WORKER_STATES = setOf("received", "wiping", "done", "refused", "failed")
    const val WIPE_MAX_LIFETIME_MS = 30L * 24 * 3600 * 1000
    private val B64 = Regex("^[A-Za-z0-9+/]+={0,2}$")
    private val WIPE_FIELDS = setOf("wipe_id", "scope", "issued_ms", "expires_ms", "coordinator_key", "signature")

    /** Twin of `validate_wipe_request` in victorfleet/protocol.py. Structure only; [checkWipeRequest] does the trust checks. */
    fun validateWipeRequest(p: JsonObject) {
        val id = p.s("wipe_id", 96)!!
        if (!FleetProtocol.ID_RE.matches(id)) bad("'wipe_id' is not a valid identifier")
        if (p.s("scope", 16) !in WIPE_SCOPES) bad("wipe_request.scope must be island or phone")
        val issued = p.l("issued_ms")
        val expires = p.l("expires_ms")
        if (!(0 < issued && issued < expires)) bad("wipe_request needs issued_ms < expires_ms")
        if (expires - issued > WIPE_MAX_LIFETIME_MS) bad("wipe_request may last 30 days at most")
        if (!B64.matches(p.s("coordinator_key", 512)!!)) bad("wipe_request.coordinator_key must be base64")
        if (!B64.matches(p.s("signature", 256)!!)) bad("wipe_request.signature must be base64")
        (p.keys - WIPE_FIELDS).takeIf { it.isNotEmpty() }?.let { bad("unknown wipe_request fields: ${it.sorted()}") }
    }

    fun validateWipeStatus(p: JsonObject) {
        val id = p.s("wipe_id", 96)!!
        if (!FleetProtocol.ID_RE.matches(id)) bad("'wipe_id' is not a valid identifier")
        if (p.s("state", 16) !in WIPE_WORKER_STATES) bad("wipe_status.state invalid")
        p.s("detail", 256, true)
    }

    /** Byte-identical to `wipe_signing_message` in Python: "victorfleet-wipe-v1\n" + compact ASCII JSON list. */
    fun wipeSigningMessage(wipeId: String, deviceId: String, scope: String, issuedMs: Long, expiresMs: Long): ByteArray {
        val fields = JsonArray(listOf(JsonPrimitive(wipeId), JsonPrimitive(deviceId), JsonPrimitive(scope), JsonPrimitive(issuedMs), JsonPrimitive(expiresMs)))
        return ("victorfleet-wipe-v1\n" + pyJson(fields, false)).toByteArray(Charsets.UTF_8)
    }

    /**
     * Whether a structurally valid `wipe_request` may be acted on by this phone: the key it carries must be the coordinator
     * key this phone pinned at pairing ([pinnedSpkiSha256], hex), the signature must verify over this phone's own
     * [deviceId], and it must not have expired by this phone's clock. Returns null when it may, else the reason.
     */
    fun checkWipeRequest(p: JsonObject, deviceId: String, pinnedSpkiSha256: String?, nowMs: Long): String? {
        if (pinnedSpkiSha256.isNullOrBlank()) return "this phone has no pinned coordinator key"
        val key = runCatching { Base64.getDecoder().decode(p.s("coordinator_key")) }.getOrElse { return "the coordinator key is not base64" }
        val keyHash = MessageDigest.getInstance("SHA-256").digest(key).joinToString("") { "%02x".format(it) }
        if (!MessageDigest.isEqual(keyHash.toByteArray(), pinnedSpkiSha256.lowercase().toByteArray())) {
            return "the key is not the paired coordinator's"
        }
        val sig = runCatching { Base64.getDecoder().decode(p.s("signature")) }.getOrElse { return "the signature is not base64" }
        val msg = wipeSigningMessage(p.s("wipe_id")!!, deviceId, p.s("scope")!!, p.l("issued_ms"), p.l("expires_ms"))
        val ok =
            runCatching {
                val pub = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(key))
                Signature.getInstance("SHA256withECDSA").run {
                    initVerify(pub)
                    update(msg)
                    verify(sig)
                }
            }.getOrDefault(false)
        if (!ok) return "bad signature"
        if (p.l("expires_ms") < nowMs) return "the wipe request expired"
        return null
    }

    fun validateChunk(c: JsonObject) {
        if (c.l("seq") < 1) bad("seq starts at 1")
        val kind = c.s("kind", 16)
        if (kind !in CHUNK_KINDS) bad("unknown chunk kind")
        if (kind == "data") {
            val b = runCatching { Base64.getDecoder().decode(c.s("data", 40_000)) }.getOrElse { bad("data is not valid base64") }
            if (b.size > MAX_CHUNK_BYTES) bad("chunk over 16 KiB", "too_large")
        }
    }

    fun boolOf(e: JsonElement?) = (e as? JsonPrimitive)?.booleanOrNull
}

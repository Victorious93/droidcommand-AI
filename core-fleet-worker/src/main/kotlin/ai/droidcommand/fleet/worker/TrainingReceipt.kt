package ai.droidcommand.fleet.worker

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * Read-only Training Center status: one TRAINING_RECEIPT v1 frame, as defined in VictorLinux's
 * `fleet/experiments/TRAINING_RECEIPT.md`. Run ID, revision, stage and progress only; no text, paths,
 * model names or credentials. Decoding fails closed: unknown or duplicate fields, a non-synthetic
 * frame, a bad run ID, or progress that contradicts the stage all throw [IllegalArgumentException].
 */
data class TrainingReceipt(val runId: String, val revision: Int, val stage: Stage, val progress: Progress?) {
    enum class Stage(val wire: String, val terminal: Boolean) {
        QUEUED("queued", false),
        RUNNING("running", false),
        COMPLETED("completed", true),
        FAILED("failed", true),
        CANCELLED("cancelled", true),
    }

    data class Progress(val done: Int, val total: Int)

    companion object {
        const val VERSION = 1
        const val MAX_BYTES = 4096
        const val MAX_COUNT = 1_000_000
        private val FIELDS = setOf("version", "synthetic", "run_id", "revision", "stage", "progress")
        private val RUN_ID = Regex("synthetic-[a-z0-9]{1,32}")
        private val INTEGER = Regex("-?(0|[1-9][0-9]*)")

        /** Decodes one wire frame (UTF-8 JSON, at most [MAX_BYTES]). */
        fun decode(payload: ByteArray): TrainingReceipt {
            require(payload.size <= MAX_BYTES) { "Invalid receipt size" }
            val text = StrictJson.utf8(payload)
            return fromJson(StrictJson.parseObject(text))
        }

        /** Validates a frame already parsed from a body that [StrictJson] checked for duplicate keys. */
        fun fromJson(element: JsonElement): TrainingReceipt {
            val obj = element as? JsonObject ?: throw IllegalArgumentException("Unexpected receipt fields")
            require(obj.keys == FIELDS) { "Unexpected receipt fields" }
            require(integer(obj["version"], VERSION, VERSION) != null) { "Invalid synthetic receipt" }
            val synthetic = obj["synthetic"] as? JsonPrimitive
            require(synthetic != null && !synthetic.isString && synthetic.content == "true") { "Invalid synthetic receipt" }
            val runId = (obj["run_id"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            require(runId != null && RUN_ID.matches(runId)) { "Invalid synthetic receipt" }
            val revision = integer(obj["revision"], 1, MAX_COUNT) ?: throw IllegalArgumentException("Invalid synthetic receipt")
            val stageWire = (obj["stage"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            val stage = Stage.entries.firstOrNull { it.wire == stageWire } ?: throw IllegalArgumentException("Invalid synthetic receipt")
            val progress = when (val p = obj["progress"]) {
                is JsonNull -> null
                is JsonObject -> {
                    require(p.keys == setOf("done", "total")) { "Invalid progress fields" }
                    val total = integer(p["total"], 1, MAX_COUNT) ?: throw IllegalArgumentException("Invalid progress counts")
                    val done = integer(p["done"], 0, total) ?: throw IllegalArgumentException("Invalid progress counts")
                    Progress(done, total)
                }
                else -> throw IllegalArgumentException("Invalid progress fields")
            }
            require(!(stage == Stage.QUEUED && progress != null)) { "Queued progress must be unknown" }
            require(!(stage == Stage.COMPLETED && (progress == null || progress.done != progress.total))) { "Completion requires full progress" }
            return TrainingReceipt(runId, revision, stage, progress)
        }

        /**
         * Whether [incoming] may replace [previous] for [expectedRunId]: never a different run, an older revision, an
         * altered duplicate, a rewrite of a finished run, a return to queued or regressing progress.
         */
        fun accepts(previous: TrainingReceipt?, incoming: TrainingReceipt, expectedRunId: String): Boolean {
            if (incoming.runId != expectedRunId) return false
            if (previous == null) return true
            if (previous.runId != expectedRunId) return false
            if (incoming.revision == previous.revision) return incoming == previous
            if (incoming.revision < previous.revision || previous.stage.terminal) return false
            if (incoming.stage == Stage.QUEUED) return false
            val old = previous.progress ?: return true
            val new = incoming.progress ?: return false
            return new.total == old.total && new.done >= old.done
        }

        private fun integer(e: JsonElement?, low: Int, high: Int): Int? {
            val p = e as? JsonPrimitive ?: return null
            if (p is JsonNull || p.isString || !INTEGER.matches(p.content)) return null
            val v = p.content.toLongOrNull() ?: return null
            return if (v in low.toLong()..high.toLong()) v.toInt() else null
        }
    }
}

/**
 * What the PC's coordinator answered to `GET /v1/training/receipt`. [configured] is false until the owner points the
 * coordinator at a receipt log; [reason] says why there is no receipt (no_receipt_yet, unreadable, too_large, invalid).
 */
data class TrainingStatusReply(
    val configured: Boolean,
    val receipt: TrainingReceipt?,
    val reason: String?,
    val readMs: Long,
    val updatedMs: Long?,
    val demo: Boolean = false,
) {
    companion object {
        const val MAX_BYTES = 8192
        private val REASONS = setOf("no_receipt_yet", "unreadable", "too_large", "invalid")
        private val FIELDS = setOf("version", "configured", "receipt", "read_ms", "reason", "updated_ms", "demo")

        fun parse(body: ByteArray): TrainingStatusReply {
            require(body.size <= MAX_BYTES) { "Status reply too large" }
            val obj = StrictJson.parseObject(StrictJson.utf8(body))
            require(FIELDS.containsAll(obj.keys)) { "Unexpected status fields" }
            val version = obj["version"] as? JsonPrimitive
            require(version != null && !version.isString && version.content == "1") { "Unsupported status version" }
            val configured = (obj["configured"] as? JsonPrimitive)?.takeIf { !it.isString }?.content
            require(configured == "true" || configured == "false") { "Invalid status" }
            val receipt = when (val r = obj["receipt"]) {
                null, is JsonNull -> null
                else -> TrainingReceipt.fromJson(r)
            }
            val reason = when (val r = obj["reason"]) {
                null, is JsonNull -> null
                else -> (r as? JsonPrimitive)?.takeIf { it.isString && it.content in REASONS }?.content
                    ?: throw IllegalArgumentException("Invalid status reason")
            }
            require(configured == "true" || receipt == null) { "Unconfigured status has a receipt" }
            val demo = obj["demo"]
            require(demo == null || (demo == JsonPrimitive(true) && configured == "true"))
            return TrainingStatusReply(configured == "true", receipt, reason, millis(obj["read_ms"]) ?: throw IllegalArgumentException("Invalid status"), millis(obj["updated_ms"]), demo != null)
        }

        private fun millis(e: JsonElement?): Long? {
            val p = e as? JsonPrimitive ?: return null
            if (p is JsonNull || p.isString) return null
            return p.content.toLongOrNull()?.takeIf { it >= 0 }
        }
    }
}

/**
 * The phone's last-known Training Center status for one pairing. A newer receipt for the same run is shown only when
 * [TrainingReceipt.accepts] allows it; a new run ID starts fresh. A lost connection keeps the last receipt, labeled as
 * last known. A different pairing (another PC or a re-pair) clears it, so nothing from one PC is shown for another.
 */
class TrainingStatusTracker {
    data class View(
        val pairing: String?,
        val configured: Boolean? = null,
        val receipt: TrainingReceipt? = null,
        val reason: String? = null,
        val checkedMs: Long? = null,
        val updatedMs: Long? = null,
        val connectionLost: Boolean = false,
        val keptOlder: Boolean = false,
        val demo: Boolean = false,
    )

    @Volatile var view: View = View(null)
        private set

    @Synchronized
    fun update(pairing: String, reply: TrainingStatusReply, nowMs: Long): View {
        val base = if (view.pairing == pairing) view else View(pairing)
        val last = base.receipt
        val incoming = reply.receipt
        val (receipt, keptOlder) = when {
            incoming == null -> null to false
            last == null || last.runId != incoming.runId -> incoming to false
            TrainingReceipt.accepts(last, incoming, last.runId) -> incoming to false
            else -> last to true
        }
        view = View(pairing, reply.configured, receipt, reply.reason, nowMs, if (keptOlder) base.updatedMs else reply.updatedMs, false, keptOlder, reply.demo)
        return view
    }

    @Synchronized
    fun connectionLost(pairing: String): View {
        val base = if (view.pairing == pairing) view else View(pairing)
        view = base.copy(connectionLost = true, keptOlder = false)
        return view
    }

    @Synchronized
    fun clear(): View {
        view = View(null)
        return view
    }
}

/** UTF-8 that refuses bad bytes, and a JSON object parse that refuses duplicate keys at any depth. */
internal object StrictJson {
    fun utf8(bytes: ByteArray): String = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
    } catch (e: CharacterCodingException) {
        throw IllegalArgumentException("Invalid UTF-8", e)
    }

    fun parseObject(text: String): JsonObject {
        rejectDuplicateKeys(text)
        val e = try {
            FleetProtocol.json.parseToJsonElement(text)
        } catch (e: Exception) {
            throw IllegalArgumentException("Invalid JSON", e)
        }
        return e as? JsonObject ?: throw IllegalArgumentException("Expected a JSON object")
    }

    /** Scans [text] once, tracking each object's keys, and throws on a repeated key. Nesting is bounded. */
    fun rejectDuplicateKeys(text: String) {
        // One entry per open object or array: the keys seen so far, or null for an array.
        val stack = ArrayList<MutableSet<String>?>()
        var expectKey = false
        var i = 0
        while (i < text.length) {
            when (text[i]) {
                '{' -> {
                    require(stack.size < 32) { "Too deep" }
                    stack.add(HashSet())
                    expectKey = true
                }
                '[' -> {
                    require(stack.size < 32) { "Too deep" }
                    stack.add(null)
                    expectKey = false
                }
                '}', ']' -> {
                    if (stack.isNotEmpty()) stack.removeAt(stack.size - 1)
                    expectKey = false
                }
                ',' -> expectKey = stack.lastOrNull() != null
                ':' -> expectKey = false
                '"' -> {
                    val raw = StringBuilder()
                    i++
                    while (i < text.length && text[i] != '"') {
                        if (text[i] == '\\' && i + 1 < text.length) {
                            raw.append(text[i])
                            i++
                        }
                        raw.append(text[i])
                        i++
                    }
                    val keys = stack.lastOrNull()
                    if (expectKey && keys != null) {
                        require(keys.add(decodedKey(raw.toString()))) { "Duplicate key" }
                        expectKey = false
                    }
                }
            }
            i++
        }
    }

    /** Compares decoded keys, so "a" and its escaped spelling count as the same field. */
    private fun decodedKey(raw: String): String =
        runCatching { (FleetProtocol.json.parseToJsonElement("\"$raw\"") as JsonPrimitive).content }.getOrElse { raw }
}

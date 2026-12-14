// Victorious Framework: the "draft inbox". New live messages in conversations the owner switched on get a drafted reply that
// waits for the owner. NOTHING in this file sends, calls or posts a message: a draft is text for a person to read.
//
// Safety rules, each pinned by a test in DraftsTest:
//  - nothing is polled unless the owner enabled that conversation, and enabling never replies to what was already there
//    (only live messages newer than the moment of enabling count; imported history never does, mirroring VictorSMS's own gate);
//  - a message is drafted once, also after a restart;
//  - the emergency stop halts polling and drafting;
//  - an unreachable VictorSMS, one bad conversation or a model failure is reported, never thrown and never hidden.
package ai.droidcommand.communications

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

@Serializable
data class Draft(
    val id: String,
    val conversation: String,
    val messageId: String,
    val text: String,
    val needsInfo: String? = null,
    val createdAtMs: Long,
    /** pending, dismissed or failed. A failed entry carries the reason in [text]; nothing is retried silently. */
    val state: String = "pending",
)

@Serializable
data class DraftState(
    val enabledAt: Map<String, Long> = emptyMap(),
    val drafts: List<Draft> = emptyList(),
    val handled: List<String> = emptyList(),
)

interface DraftStore {
    fun load(): DraftState

    fun save(state: DraftState)
}

class InMemoryDraftStore : DraftStore {
    private var s = DraftState()

    @Synchronized override fun load() = s

    @Synchronized override fun save(state: DraftState) {
        s = state
    }
}

class JsonFileDraftStore(private val file: File) : DraftStore {
    private val json = Json { ignoreUnknownKeys = true }

    /** An unreadable file is moved aside, not overwritten by the next save. Drafting then reads as off everywhere. */
    @Synchronized override fun load(): DraftState =
        if (!file.exists()) {
            DraftState()
        } else {
            runCatching { json.decodeFromString<DraftState>(file.readText()) }.getOrElse {
                JsonFiles.quarantine(file.toPath())
                DraftState()
            }
        }

    @Synchronized override fun save(state: DraftState) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        try {
            tmp.outputStream().use { output ->
                output.write(json.encodeToString(state).toByteArray(Charsets.UTF_8))
                output.fd.sync()
            }
            // Never delete the last committed inbox to make room for a replacement.
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            tmp.delete()
        }
    }
}

/**
 * [handledCap] applies to each conversation on its own and must stay above what one [ArchivePoller] scan can return
 * (10 pages of 20), or old messages would be drafted again. [draftCap] drops dismissed drafts before any other.
 */
class DraftInbox(private val store: DraftStore = InMemoryDraftStore(), private val clock: () -> Long = System::currentTimeMillis, private val handledCap: Int = 1_000, private val draftCap: Int = 300) {
    private var state = store.load()

    private fun key(conversation: String, messageId: String) = "$conversation|$messageId"

    private fun commit(next: DraftState) {
        store.save(next)
        state = next
    }

    @Synchronized fun enable(conversation: String) {
        if (conversation in state.enabledAt) return
        commit(state.copy(enabledAt = state.enabledAt + (conversation to clock())))
    }

    @Synchronized fun disable(conversation: String) {
        if (conversation !in state.enabledAt) return
        commit(state.copy(enabledAt = state.enabledAt - conversation))
    }

    @Synchronized fun enabledAt(): Map<String, Long> = state.enabledAt

    @Synchronized fun isHandled(conversation: String, messageId: String) = key(conversation, messageId) in state.handled

    /** Recheck current owner consent, not the snapshot taken when a turn was queued. */
    @Synchronized fun eligible(conversation: String, messageId: String, timestamp: Long): Boolean =
        state.enabledAt[conversation]?.let { timestamp >= it && !isHandled(conversation, messageId) } ?: false

    /** Consent and deduplication are checked under the same lock as the write. */
    @Synchronized fun addIfEligible(conversation: String, messageId: String, timestamp: Long, text: String, needsInfo: String?, state_: String = "pending"): Draft? =
        if (eligible(conversation, messageId, timestamp)) add(conversation, messageId, text, needsInfo, state_) else null

    @Synchronized fun markHandled(conversation: String, messageId: String) {
        commit(state.copy(handled = remember(conversation, messageId)))
    }

    /** Records the outcome and marks the message handled in one write, so a crash cannot leave a draft that would be made twice. */
    @Synchronized fun add(conversation: String, messageId: String, text: String, needsInfo: String?, state_: String = "pending"): Draft {
        val d = Draft("d-" + java.util.UUID.randomUUID().toString(), conversation, messageId, text, needsInfo, clock(), state_)
        commit(state.copy(drafts = bounded(state.drafts + d), handled = remember(conversation, messageId)))
        return d
    }

    /** The handled list with this message added and only this conversation's oldest entries trimmed. */
    private fun remember(conversation: String, messageId: String): List<String> {
        val next = state.handled + key(conversation, messageId)
        var excess = next.count { it.substringBeforeLast('|') == conversation } - handledCap
        return if (excess <= 0) next else next.filterNot { it.substringBeforeLast('|') == conversation && excess-- > 0 }
    }

    private fun bounded(drafts: List<Draft>): List<Draft> {
        var excess = drafts.size - draftCap
        if (excess <= 0) return drafts
        return drafts.filterNot { it.state == "dismissed" && excess-- > 0 }.takeLast(draftCap)
    }

    @Synchronized fun drafts(): List<Draft> = state.drafts

    @Synchronized fun pending(): List<Draft> = state.drafts.filter { it.state == "pending" }

    @Synchronized fun dismiss(id: String): Boolean {
        if (state.drafts.none { it.id == id && it.state != "dismissed" }) return false
        commit(state.copy(drafts = state.drafts.map { if (it.id == id) it.copy(state = "dismissed") else it }))
        return true
    }
}

data class PollReport(
    val stopped: Boolean = false,
    val unavailable: String? = null,
    val submitted: Int = 0,
    val duplicates: Int = 0,
    val skipped: Int = 0,
    val problems: List<String> = emptyList(),
)

class ArchivePoller(
    private val channel: ArchiveChannel,
    private val inbox: DraftInbox,
    private val orchestrator: ConversationOrchestrator,
    private val stopped: () -> Boolean = { false },
    private val pageSize: Int = 20,
) {
    fun poll(): PollReport {
        if (stopped()) return PollReport(stopped = true)
        val enabled = inbox.enabledAt()
        if (enabled.isEmpty()) return PollReport()
        val list = when (val a = channel.call(ArchiveWire.LIST, buildJsonObject { put("limit", 100) })) {
            is ArchiveAnswer.Ok -> a.result
            is ArchiveAnswer.Refused -> return PollReport(unavailable = "VictorSMS refused: ${a.message}".take(200))
            is ArchiveAnswer.Unavailable -> return PollReport(unavailable = a.message.take(200))
            is ArchiveAnswer.Failed -> return PollReport(unavailable = a.message.take(200))
        }
        val shared = runCatching { list["conversations"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content } }.getOrNull()
            ?: return PollReport(unavailable = "VictorSMS answered in a form this app does not understand.")
        var submitted = 0
        var dup = 0
        var skipped = 0
        val problems = ArrayList<String>()
        for ((conv, since) in enabled) {
            if (stopped()) return PollReport(stopped = true, submitted = submitted, duplicates = dup, skipped = skipped, problems = problems)
            if (inbox.enabledAt()[conv] != since) continue
            if (conv !in shared) {
                problems.add("Conversation $conv is no longer shared with the assistant.")
                continue
            }
            // VictorSMS returns newest pages first, each page in chronological order. Walk back to
            // the consent cutoff before submitting oldest-first; otherwise a burst beyond pageSize
            // is silently missed on every poll. Bound the work and report incomplete scans.
            val pages = ArrayList<JsonArray>()
            var before: Long? = null
            var complete = false
            for (page in 0 until MAX_PAGES_PER_CONVERSATION) {
                if (stopped()) return PollReport(stopped = true, submitted = submitted, duplicates = dup, skipped = skipped, problems = problems)
                if (inbox.enabledAt()[conv] != since) break
                val read = channel.call(
                    ArchiveWire.READ,
                    buildJsonObject {
                        put("conversation", conv)
                        put("limit", pageSize)
                        put("direction", "in")
                        before?.let { put("before_ts", it) }
                    },
                )
                val result = (read as? ArchiveAnswer.Ok)?.result
                val msgs = result?.get("messages") as? JsonArray
                if (result == null || msgs == null || msgs.size > MAX_PAGE_RECORDS) {
                    problems.add("Could not read conversation $conv completely.")
                    break
                }
                val timestamps = msgs.mapNotNull { ((it as? JsonObject)?.get("ts") as? JsonPrimitive)?.longOrNull }
                if (timestamps.size != msgs.size || timestamps.zipWithNext().any { (a, b) -> a > b } ||
                    before?.let { cursor -> timestamps.any { it >= cursor } } == true
                ) {
                    problems.add("Invalid archive page for conversation $conv.")
                    break
                }
                pages.add(msgs)
                val more = (result["has_more"] as? JsonPrimitive)?.booleanOrNull ?: false
                if (!more || timestamps.any { it < since }) {
                    complete = true
                    break
                }
                val cursor = (result["next_before_ts"] as? JsonPrimitive)?.longOrNull
                if (cursor == null || cursor < 0 || cursor != timestamps.firstOrNull() || before?.let { cursor >= it } == true) {
                    problems.add("Invalid archive cursor for conversation $conv.")
                    break
                }
                before = cursor
            }
            if (!complete) {
                problems.add("Conversation $conv has an incomplete scan; no new drafts queued from it. Review the backlog or check archive access.")
                continue
            }
            if (inbox.enabledAt()[conv] != since) continue
            for (el in pages.asReversed().flatten()) {
                if (stopped()) return PollReport(stopped = true, submitted = submitted, duplicates = dup, skipped = skipped, problems = problems)
                if (inbox.enabledAt()[conv] != since) break
                val m = el as? JsonObject ?: continue
                val id = (m["id"] as? JsonPrimitive)?.contentOrNull ?: continue
                val ts = (m["ts"] as? JsonPrimitive)?.longOrNull ?: continue
                val live = (m["origin"] as? JsonPrimitive)?.contentOrNull == "live" && (m["direction"] as? JsonPrimitive)?.contentOrNull == "in"
                if (!live || ts < since || inbox.isHandled(conv, "m$id")) {
                    skipped++
                    continue
                }
                when (orchestrator.submit(InboundMessage(conv, "m$id", (m["body"] as? JsonPrimitive)?.contentOrNull.orEmpty(), ts))) {
                    Submit.ACCEPTED -> submitted++
                    Submit.DUPLICATE -> dup++
                    Submit.REJECTED_FULL -> {
                        skipped++
                        problems.add("Conversation $conv queue is full; remaining messages will be checked again.")
                        break
                    }
                    else -> skipped++
                }
            }
        }
        return PollReport(submitted = submitted, duplicates = dup, skipped = skipped, problems = problems)
    }

    companion object {
        private const val MAX_PAGES_PER_CONVERSATION = 10
        private const val MAX_PAGE_RECORDS = 1_000
    }
}

/** Drafts only. The reply text comes from [ReplyService] (validated, injection-contained); this engine never calls a send capability. */
class DraftTurnEngine(
    private val replies: ReplyService,
    private val backend: CommsBackend,
    private val inbox: DraftInbox,
    private val stopped: () -> Boolean = { false },
) : TurnEngine {
    override fun run(scope: TurnScope): TurnResult {
        val conv = scope.conversation
        val mid = scope.message.messageId
        val ts = scope.message.ts
        if (stopped()) return TurnResult(null, retryOnNextPoll = true)
        if (!inbox.eligible(conv, mid, ts)) return TurnResult(null)
        val r = runCatching {
            replies.generateReply(
                mapOf("conversation" to conv, "instruction" to "Reply to the marked incoming message.", "max_messages" to "1"),
                null,
                backend,
                target = scope.message,
            )
        }.getOrElse { BackendResult.Failed("Drafting failed (${it.javaClass.simpleName}).") }
        if (stopped()) return TurnResult(null, retryOnNextPoll = true)
        try {
            when (r) {
                is BackendResult.Ok -> {
                    val o = runCatching { Json.parseToJsonElement(r.json).jsonObject }.getOrNull()
                    val text = (o?.get("messages") as? JsonArray)?.joinToString("\n") { (it as? JsonPrimitive)?.contentOrNull.orEmpty() }.orEmpty()
                    val need = (o?.get("needs_info") as? JsonPrimitive)?.contentOrNull
                    if (text.isBlank() && need == null) inbox.addIfEligible(conv, mid, ts, "No draft was produced.", null, "failed") else inbox.addIfEligible(conv, mid, ts, text, need)
                }
                is BackendResult.Refused -> inbox.addIfEligible(conv, mid, ts, "No draft: ${r.message}".take(300), null, "failed")
                is BackendResult.Failed -> inbox.addIfEligible(conv, mid, ts, "No draft: ${r.message}".take(300), null, "failed")
                else -> inbox.addIfEligible(conv, mid, ts, "No draft was produced.", null, "failed")
            }
        } catch (_: Exception) {
            // The store did not commit. Retry only this draft-only operation on a fresh poll.
            return TurnResult(null, retryOnNextPoll = true)
        }
        return TurnResult(null) // never a reply to deliver: drafts wait for the owner
    }
}

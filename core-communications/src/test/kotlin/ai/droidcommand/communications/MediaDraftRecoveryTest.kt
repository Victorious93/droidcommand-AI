package ai.droidcommand.communications

import ai.droidcommand.communications.CommsPermission.ENABLE_AUTO_REPLY
import ai.droidcommand.communications.CommsPermission.READ_CONTACTS
import ai.droidcommand.communications.CommsPermission.SEND_ATTACHMENTS
import ai.droidcommand.communications.CommsPermission.SEND_MESSAGES
import ai.droidcommand.security.InMemoryAuditLog
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * An interrupted attachment/MMS/voice review draft is looked up in VictorSMS after a restart.
 * The hand-off is never retried, so a second review draft is not created, and nothing is sent.
 */
class MediaDraftRecoveryTest {
    private var now = 1_800_000_000_000L
    private var seq = 0
    private val dir = Files.createTempDirectory("comms-media-recover")
    private val uid = "a".repeat(32)
    private val recipient = "+15550100142"
    private val path = "content://com.android.externalstorage.documents/document/primary%3ADCIM%2Fphoto.jpg"
    private val jpeg = byteArrayOf(-1, -40, -1, -39)
    private val args = mapOf("conversation" to uid, "attachment_ref" to path, "body" to "pic")
    private val caller = "com.victorious.bots"
    private val bot = "bot-1"

    /** Stands for the process dying: an Error is not caught by the broker, so nothing after the send runs. */
    private class ProcessDied : Error()

    private inner class Handoff : ArchiveChannel {
        val calls = mutableListOf<Pair<String, JsonObject>>()
        val drafts = mutableListOf<JsonObject>()
        var dieBeforeCreate = false
        var dieAfterCreate = false
        var lookupFails = false

        override fun call(operation: String, params: JsonObject): ArchiveAnswer {
            calls.add(operation to params)
            return when (operation) {
                "message.draft.media_target" -> {
                    val conversation = (params["conversation"] as? JsonPrimitive)?.contentOrNull
                    if (dieBeforeCreate && !conversation.isNullOrBlank()) throw ProcessDied()
                    ArchiveAnswer.Ok(
                        buildJsonObject {
                            put("version", 1)
                            put("conversation", conversation.orEmpty())
                            put("recipient", recipient)
                            put("max_inline_bytes", 131072)
                        },
                    )
                }
                HandoffWire.FROM_ARCHIVE -> {
                    drafts.add(params)
                    if (dieAfterCreate) throw ProcessDied()
                    ArchiveAnswer.Ok(
                        buildJsonObject {
                            put("draftId", params.getValue("draftId").jsonPrimitive.content)
                            put("state", "received")
                        },
                    )
                }
                HandoffWire.STATUS -> {
                    if (lookupFails) return ArchiveAnswer.Unavailable("VictorSMS did not answer")
                    val id = params.getValue("draftId").jsonPrimitive.content
                    val found = drafts.firstOrNull { it.getValue("draftId").jsonPrimitive.content == id }
                    if (found == null) return ArchiveAnswer.Refused("not_found", "no such draft")
                    ArchiveAnswer.Ok(
                        buildJsonObject {
                            put("draftId", id)
                            put("state", "received")
                        },
                    )
                }
                else -> ArchiveAnswer.Refused("unsupported_operation", operation)
            }
        }

        fun ops() = calls.map { it.first }
        fun archiveCreates() = calls.count { it.first == HandoffWire.FROM_ARCHIVE }
        fun statusLookups() = calls.count { it.first == HandoffWire.STATUS }
    }

    private val handoff = Handoff()
    private val shares = FileShareEngine().also {
        it.grant(
            ShareGrant(
                "grant", ShareSubject(uid, bot, recipient), listOf(ShareScope.Item(path)),
                setOf(FileOp.SEND), requireApproval = false, createdAtMs = 1,
            ),
        ).getOrThrow()
    }
    private val gateway = object : MediaGateway {
        override fun open(normalizedPath: String): MediaGateway.Blob? = error("media is read as one bounded snapshot")

        override fun readPayload(normalizedPath: String, maxBytes: Int) = MediaGateway.Payload("photo.jpg", "image/jpeg", jpeg)
    }
    private val archive = FakeArchive()
    private val backend: CommsBackend = ReviewedMediaBackend(
        CompositeBackend(mapOf(Owner.VICTORSMS to VictorSmsCommsBackend(archive, handoff = handoff))),
        handoff,
        shares,
        gateway,
    )

    private inner class Instance(val receipts: ReceiptStore = JsonFileReceiptStore(dir.resolve("receipts.json"))) {
        val grants = JsonFileGrantStore(dir.resolve("grants.json"))
        val approvals = ApprovalQueue({ now }, JsonFileApprovalStore(dir.resolve("approvals.json")))
        val kill = KillSwitch()
        val broker = CommsBroker(backend, null, grants, approvals, receipts, kill, InMemoryAuditLog(), { now })
        val admin = CommsAdmin(grants, approvals, kill, { now }) { "g" + (++seq) }

        fun autoSend(rid: String) = CommsContract.JSON.parseToJsonElement(
            broker.handle(
                caller,
                """{"v":1,"task":"call","request_id":"$rid","nonce":"${(++seq).toString(16).padStart(32, '0')}","ts":$now,"expires_at":${now + 60_000},"actor":{"bot_id":"$bot","mode":"auto"},"capability":"communications.send_mms","args":{${args.entries.joinToString(",") { "\"${it.key}\":\"${it.value}\"" }}}}""",
            ),
        ) as JsonObject

        fun receipt(rid: String) = CommsContract.JSON.parseToJsonElement(
            broker.handle(caller, """{"v":1,"task":"receipt","request_id":"$rid"}"""),
        ) as JsonObject
    }

    private fun JsonObject.field(name: String) = this[name]?.jsonPrimitive?.content
    private fun JsonObject.result() = this["result"]?.jsonObject

    private fun autoReplyGrant(i: Instance) =
        i.admin.addGrant(caller, setOf(SEND_MESSAGES, SEND_ATTACHMENTS, ENABLE_AUTO_REPLY, READ_CONTACTS), botId = bot)

    private fun expectedDraftId(rid: String) = MediaDraftIds.of(caller, bot, rid)

    @Test fun anInterruptedMediaDraftThatVictorSmsHasIsReportedAndNotCreatedAgain() {
        val a = Instance()
        autoReplyGrant(a)
        handoff.dieAfterCreate = true
        assertFailsWith<ProcessDied> { a.autoSend("media-exists-1") }
        assertEquals(1, handoff.archiveCreates())
        val reserved = a.receipts.get(caller, "media-exists-1")!!
        assertEquals(CommsState.UNKNOWN, reserved.state)
        assertEquals(expectedDraftId("media-exists-1"), storedDraftId(reserved))

        handoff.dieAfterCreate = false
        now += 5_000
        val again = Instance().autoSend("media-exists-1")
        assertEquals("completed", again.field("state"))
        assertEquals("awaiting_owner", again.result()?.get("state")?.jsonPrimitive?.content)
        assertEquals(expectedDraftId("media-exists-1"), again.result()?.get("draft_id")?.jsonPrimitive?.content)
        assertEquals("false", again.result()?.get("delivery_confirmed")?.jsonPrimitive?.content)
        assertEquals("true", again.result()?.get("awaiting_owner")?.jsonPrimitive?.content)
        assertEquals(1, handoff.archiveCreates(), "the review draft was not created a second time")
        assertEquals(1, handoff.statusLookups())
        assertEquals(listOf(HandoffWire.FROM_ARCHIVE, HandoffWire.STATUS), handoff.ops().filter { it in HandoffWire.OPS })
    }

    @Test fun anInterruptedMediaDraftThatVictorSmsDoesNotHaveStaysUnknownAndIsNotCreated() {
        val a = Instance()
        autoReplyGrant(a)
        handoff.dieBeforeCreate = true
        assertFailsWith<ProcessDied> { a.autoSend("media-missing-1") }
        assertEquals(0, handoff.archiveCreates())
        assertEquals(CommsState.UNKNOWN, a.receipts.get(caller, "media-missing-1")!!.state)

        handoff.dieBeforeCreate = false
        now += 5_000
        val again = Instance().autoSend("media-missing-1")
        assertEquals("unknown", again.field("state"))
        assertEquals("outcome_unknown", again.field("code"))
        assertEquals(0, handoff.archiveCreates(), "fail-closed: a missing draft is not created on retry")
        assertEquals(1, handoff.statusLookups())
        assertNull(again.result()?.get("awaiting_owner"))
    }

    @Test fun aFailedMediaDraftLookupStaysUnknownAndDoesNotRetryTheHandoff() {
        val a = Instance()
        autoReplyGrant(a)
        handoff.dieAfterCreate = true
        assertFailsWith<ProcessDied> { a.autoSend("media-lookup-1") }
        assertEquals(1, handoff.archiveCreates())

        handoff.dieAfterCreate = false
        handoff.lookupFails = true
        now += 5_000
        val again = Instance().autoSend("media-lookup-1")
        assertEquals("unknown", again.field("state"))
        assertEquals("outcome_unknown", again.field("code"))
        assertEquals(1, handoff.archiveCreates(), "a lookup failure must not create another review draft")
        assertTrue(handoff.statusLookups() >= 1)
        val still = Instance().autoSend("media-lookup-1")
        assertEquals("unknown", still.field("state"))
        assertEquals(1, handoff.archiveCreates())
    }

    @Test fun theSameRequestDoesNotCreateASecondReviewDraft() {
        val a = Instance()
        autoReplyGrant(a)
        handoff.dieAfterCreate = true
        assertFailsWith<ProcessDied> { a.autoSend("media-once-1") }

        handoff.dieAfterCreate = false
        now += 5_000
        val restarted = Instance()
        assertEquals("completed", restarted.autoSend("media-once-1").field("state"))
        assertEquals("completed", restarted.autoSend("media-once-1").field("state"))
        assertEquals("completed", restarted.receipt("media-once-1").field("state"))
        assertEquals(1, handoff.archiveCreates())
        assertEquals(1, handoff.statusLookups(), "a finished lookup is not asked again")
        assertEquals(1, handoff.drafts.map { it.getValue("draftId").jsonPrimitive.content }.toSet().size)
    }

    private fun storedDraftId(receipt: Receipt): String? {
        val o = CommsContract.JSON.parseToJsonElement(receipt.resultJson) as? JsonObject ?: return null
        return o["draft_id"]?.jsonPrimitive?.content
    }
}

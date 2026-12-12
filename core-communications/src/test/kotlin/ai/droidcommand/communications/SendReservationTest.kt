package ai.droidcommand.communications

import ai.droidcommand.communications.CommsPermission.ENABLE_AUTO_REPLY
import ai.droidcommand.communications.CommsPermission.READ_CONTACTS
import ai.droidcommand.communications.CommsPermission.SEND_MESSAGES
import ai.droidcommand.security.InMemoryAuditLog
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** A send is recorded before it starts, so a restart or a concurrent resend can never run it twice. */
class SendReservationTest {
    private var now = 1_800_000_000_000L
    private var seq = 0
    private val dir = Files.createTempDirectory("comms-reserve")
    private val backend = FakeBackend()
    private val to = mapOf("to" to "+1 555 010 0101", "body" to "running late")

    /** Stands for the process dying: an Error is not caught by the broker, so nothing after the send runs. */
    private class ProcessDied : Error()

    private inner class Instance(val receipts: ReceiptStore = JsonFileReceiptStore(dir.resolve("receipts.json"))) {
        val grants = JsonFileGrantStore(dir.resolve("grants.json"))
        val approvals = ApprovalQueue({ now }, JsonFileApprovalStore(dir.resolve("approvals.json")))
        val kill = KillSwitch()
        val broker = CommsBroker(backend, null, grants, approvals, receipts, kill, InMemoryAuditLog(), { now })
        val admin = CommsAdmin(grants, approvals, kill, { now }) { "g" + (++seq) }

        fun autoSend(rid: String, cap: String = "communications.send_sms", args: Map<String, String> = to) = CommsContract.JSON.parseToJsonElement(
            broker.handle(
                "com.victorious.bots",
                """{"v":1,"task":"call","request_id":"$rid","nonce":"${(++seq).toString(16).padStart(32, '0')}","ts":$now,"expires_at":${now + 60_000},"actor":{"bot_id":"bot-1","mode":"auto"},"capability":"$cap","args":{${args.entries.joinToString(",") { "\"${it.key}\":\"${it.value}\"" }}}}""",
            ),
        ) as JsonObject
    }

    private fun JsonObject.field(name: String) = this[name]?.jsonPrimitive?.content

    private fun autoReplyGrant(i: Instance) = i.admin.addGrant("com.victorious.bots", setOf(SEND_MESSAGES, ENABLE_AUTO_REPLY, READ_CONTACTS), botId = "bot-1")

    @Test fun anAutoReplyInterruptedByProcessDeathIsUnknownAndNeverSentAgain() {
        val a = Instance()
        autoReplyGrant(a)
        backend.result = { throw ProcessDied() }
        assertFailsWith<ProcessDied> { a.autoSend("send-crash-1") }
        assertEquals(1, backend.calls.size)

        backend.result = { BackendResult.Ok() }
        now += 5_000
        val again = Instance().autoSend("send-crash-1")
        assertEquals("unknown", again.field("state"))
        assertEquals("outcome_unknown", again.field("code"))
        assertEquals(1, backend.calls.size, "the message was not sent a second time")
    }

    @Test fun aFinishedSendReplacesTheReservationAndSurvivesARestart() {
        val a = Instance()
        autoReplyGrant(a)
        assertEquals("completed", a.autoSend("send-done-1").field("state"))
        now += 5_000
        assertEquals("completed", Instance().autoSend("send-done-1").field("state"))
        assertEquals(1, backend.calls.size)
    }

    @Test fun aResendWhileTheFirstIsStillRunningDoesNotSendTwice() {
        val a = Instance()
        autoReplyGrant(a)
        var inner: JsonObject? = null
        backend.result = {
            if (inner == null) inner = a.autoSend("send-overlap-1")
            BackendResult.Ok()
        }
        assertEquals("completed", a.autoSend("send-overlap-1").field("state"))
        assertEquals("unknown", inner!!.field("state"))
        assertEquals(1, backend.calls.size)
    }

    @Test fun aFullReceiptStoreRefusesBeforeSending() {
        val a = Instance(JsonFileReceiptStore(dir.resolve("receipts.json"), capacity = 0))
        autoReplyGrant(a)
        assertEquals("receipt_store_full", a.autoSend("send-full-1").field("code"))
        assertEquals(0, backend.calls.size)
    }

    @Test fun aReceiptThatCannotBeSavedRefusesBeforeSending() {
        val unwritable = object : ReceiptStore by InMemoryReceiptStore() {
            override fun putIfAbsent(r: Receipt): Receipt = throw java.io.IOException("disk full")
        }
        val a = Instance(unwritable)
        autoReplyGrant(a)
        assertEquals("receipts_unavailable", a.autoSend("send-disk-1").field("code"))
        assertEquals(0, backend.calls.size)
    }

    @Test fun readsAreNotReserved() {
        val a = Instance()
        autoReplyGrant(a)
        backend.result = { throw ProcessDied() }
        assertFailsWith<ProcessDied> { a.autoSend("read-crash-1", "communications.list_contacts", emptyMap()) }
        assertEquals(null, a.receipts.get("com.victorious.bots", "read-crash-1"))
    }
}

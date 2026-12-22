package ai.droidcommand.communications

import ai.droidcommand.communications.CommsPermission.READ_CONTACTS
import ai.droidcommand.communications.CommsPermission.SEND_MESSAGES
import ai.droidcommand.security.InMemoryAuditLog
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Receipts belong to their caller after a restart too (files-backed, a second broker over the same directory).
 * A receipt one app earned is not readable by another app, and the same request id from another app is a
 * different request. Tests only: pins current behaviour, no behaviour change.
 */
class ReceiptCallerRestartTest {
    private val dir: Path = Files.createTempDirectory("comms-receipt-caller-restart")
    private var now = 1_800_000_000_000L
    private var seq = 0
    private val backend = FakeBackend()
    private val bots = "com.victorious.bots"
    private val sms = "com.victorious.sms"
    private val to = mapOf("to" to "+1 555 010 0101", "body" to "running late")

    private inner class Instance {
        val grants = JsonFileGrantStore(dir.resolve("grants.json"))
        val approvals = ApprovalQueue({ now }, JsonFileApprovalStore(dir.resolve("approvals.json")))
        val kill = KillSwitch()
        val broker = CommsBroker(backend, null, grants, approvals, JsonFileReceiptStore(dir.resolve("receipts.json")), kill, InMemoryAuditLog(), { now })
        val admin = CommsAdmin(grants, approvals, kill, { now }) { "g" + (++seq) }

        fun call(caller: String, cap: String, args: Map<String, String> = emptyMap(), rid: String) = CommsContract.JSON.parseToJsonElement(
            broker.handle(
                caller,
                """{"v":1,"task":"call","request_id":"$rid","nonce":"${(++seq).toString(16).padStart(32, '0')}","ts":$now,"expires_at":${now + 60_000},"capability":"$cap","args":{${args.entries.joinToString(",") { "\"${it.key}\":\"${it.value}\"" }}}}""",
            ),
        ) as JsonObject

        fun receipt(caller: String, rid: String) = CommsContract.JSON.parseToJsonElement(
            broker.handle(caller, """{"v":1,"task":"receipt","request_id":"$rid"}"""),
        ) as JsonObject
    }

    private fun JsonObject.st() = this["state"]?.jsonPrimitive?.content

    @Test fun aReceiptOneAppEarnedIsNotReadableByAnotherAppAfterARestart() {
        val a = Instance()
        a.admin.addGrant(bots, setOf(READ_CONTACTS))
        assertEquals("completed", a.call(bots, "communications.list_contacts", rid = "rcpt-caller-r01").st())
        now += 5_000
        val b = Instance()
        assertEquals("completed", b.receipt(bots, "rcpt-caller-r01").st(), "the owner of the receipt still sees it")
        assertEquals("false", b.receipt(sms, "rcpt-caller-r01")["known"]?.jsonPrimitive?.content, "another app does not")
    }

    @Test fun theSameRequestIdFromAnotherAppIsADifferentRequestAfterARestart() {
        val a = Instance()
        a.admin.addGrant(bots, setOf(SEND_MESSAGES, READ_CONTACTS))
        val pending = a.call(bots, "communications.send_sms", to, "send-caller-r02")
        assertEquals("pending_approval", pending.st())
        assertTrue(a.admin.approve(pending["approval_id"]!!.jsonPrimitive.content))
        assertEquals("completed", a.call(bots, "communications.send_sms", to, "send-caller-r02").st())
        assertEquals(1, backend.calls.size)
        now += 5_000
        val b = Instance()
        b.admin.addGrant(sms, setOf(READ_CONTACTS))
        assertEquals("completed", b.call(sms, "communications.list_contacts", rid = "send-caller-r02").st(), "answered as its own request")
        assertEquals("completed", b.call(bots, "communications.send_sms", to, "send-caller-r02").st(), "the first app's receipt still answers it")
        assertEquals("the first app's send was not repeated", 1, backend.calls.count { it.first == "communications.send_sms" })
    }
}

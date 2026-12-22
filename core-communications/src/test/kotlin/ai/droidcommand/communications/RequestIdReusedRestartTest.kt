package ai.droidcommand.communications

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
 * A request id stays bound to its first request across a restart (files-backed, a second broker over the
 * same directory). Reusing the id with a different recipient or body is refused with `request_id_reused`
 * and sends nothing, whether the first request was waiting for approval or had already been sent.
 * Tests only: pins current behaviour, no behaviour change.
 */
class RequestIdReusedRestartTest {
    private val dir: Path = Files.createTempDirectory("comms-request-id-reused-restart")
    private var now = 1_800_000_000_000L
    private var seq = 0
    private val backend = FakeBackend()
    private val bots = "com.victorious.bots"
    private val first = mapOf("to" to "+1 555 010 0101", "body" to "running late")
    private val otherRecipient = mapOf("to" to "+1 555 010 0202", "body" to "running late")
    private val otherBody = mapOf("to" to "+1 555 010 0101", "body" to "never mind, on time")

    private inner class Instance {
        val grants = JsonFileGrantStore(dir.resolve("grants.json"))
        val approvals = ApprovalQueue({ now }, JsonFileApprovalStore(dir.resolve("approvals.json")))
        val kill = KillSwitch()
        val broker = CommsBroker(backend, null, grants, approvals, JsonFileReceiptStore(dir.resolve("receipts.json")), kill, InMemoryAuditLog(), { now })
        val admin = CommsAdmin(grants, approvals, kill, { now }) { "g" + (++seq) }

        fun send(args: Map<String, String>, rid: String) = CommsContract.JSON.parseToJsonElement(
            broker.handle(
                bots,
                """{"v":1,"task":"call","request_id":"$rid","nonce":"${(++seq).toString(16).padStart(32, '0')}","ts":$now,"expires_at":${now + 60_000},"capability":"communications.send_sms","args":{${args.entries.joinToString(",") { "\"${it.key}\":\"${it.value}\"" }}}}""",
            ),
        ) as JsonObject
    }

    private fun JsonObject.st() = this["state"]?.jsonPrimitive?.content
    private fun JsonObject.code() = this["code"]?.jsonPrimitive?.content
    private fun sends() = backend.calls.count { it.first == "communications.send_sms" }

    @Test fun aSentRequestIdCannotCarryADifferentRecipientAfterARestart() {
        val a = Instance()
        a.admin.addGrant(bots, setOf(SEND_MESSAGES))
        val pending = a.send(first, "reuse-sent-r01")
        assertEquals("pending_approval", pending.st())
        assertTrue(a.admin.approve(pending["approval_id"]!!.jsonPrimitive.content))
        assertEquals("completed", a.send(first, "reuse-sent-r01").st())
        assertEquals(1, sends())
        now += 5_000
        val b = Instance()
        assertEquals("request_id_reused", b.send(otherRecipient, "reuse-sent-r01").code())
        assertEquals("request_id_reused", b.send(otherBody, "reuse-sent-r01").code())
        assertEquals(1, sends(), "nothing was sent for the changed request")
        assertEquals("completed", b.send(first, "reuse-sent-r01").st(), "the original request still reads its outcome")
        assertEquals(1, sends())
    }

    @Test fun aRequestIdWaitingForApprovalCannotCarryADifferentBodyAfterARestart() {
        val a = Instance()
        a.admin.addGrant(bots, setOf(SEND_MESSAGES))
        val pending = a.send(first, "reuse-wait-r02")
        assertEquals("pending_approval", pending.st())
        val approvalId = pending["approval_id"]!!.jsonPrimitive.content
        now += 5_000
        val b = Instance()
        assertEquals("request_id_reused", b.send(otherBody, "reuse-wait-r02").code())
        assertTrue(b.admin.approve(approvalId))
        assertEquals("request_id_reused", b.send(otherBody, "reuse-wait-r02").code(), "approving the first request does not authorise the changed one")
        assertEquals(0, sends())
        assertEquals("completed", b.send(first, "reuse-wait-r02").st())
        assertEquals(1, sends())
    }
}

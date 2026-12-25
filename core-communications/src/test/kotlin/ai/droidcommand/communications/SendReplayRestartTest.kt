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
 * A captured `communications.send_sms` request, delivered again byte for byte (same nonce, timestamp and request id),
 * never sends a second message. The broker looks up the request id's stored receipt before it checks the nonce, so
 * the replay of a completed send gets the cached result and the backend is not
 * called again: inside one process, and after a restart (files-backed, a second broker over the same directory).
 * A send still waiting for the owner has no receipt yet, so there the nonce check decides: the replay is refused as
 * `replayed_nonce` in the same process and as `stale_timestamp` after a restart, and the one approval still sends
 * once. `PersistenceTest` covers a stale read request; this covers sends. Tests only: pins current behaviour, no
 * behaviour change.
 */
class SendReplayRestartTest {
    private val dir: Path = Files.createTempDirectory("comms-send-replay-restart")
    private var now = 1_800_000_000_000L
    private var seq = 0
    private val backend = FakeBackend()
    private val bots = "com.victorious.bots"
    private val args = """{"to":"+1 555 010 0101","body":"running late"}"""

    private inner class Instance {
        val grants = JsonFileGrantStore(dir.resolve("grants.json"))
        val approvals = ApprovalQueue({ now }, JsonFileApprovalStore(dir.resolve("approvals.json")))
        val kill = KillSwitch()
        val broker = CommsBroker(backend, null, grants, approvals, JsonFileReceiptStore(dir.resolve("receipts.json")), kill, InMemoryAuditLog(), { now })
        val admin = CommsAdmin(grants, approvals, kill, { now }) { "g" + (++seq) }

        fun deliver(raw: String) = CommsContract.JSON.parseToJsonElement(broker.handle(bots, raw)) as JsonObject
    }

    /** The exact request text, stamped at the current clock with a fresh nonce. Kept so it can be delivered again. */
    private fun capture(rid: String): String =
        """{"v":1,"task":"call","request_id":"$rid","nonce":"${(++seq).toString(16).padStart(32, '0')}","ts":$now,"expires_at":${now + 60_000},"capability":"communications.send_sms","args":$args}"""

    private fun JsonObject.code() = this["code"]?.jsonPrimitive?.content
    private fun JsonObject.st() = this["state"]?.jsonPrimitive?.content
    private fun sends() = backend.calls.count { it.first == "communications.send_sms" }

    @Test fun aCompletedSendDeliveredAgainInTheSameProcessReadsTheOutcomeAndSendsNothing() {
        val a = Instance()
        a.admin.addGrant(bots, setOf(SEND_MESSAGES))
        val raw = capture("replay-same-r01")
        val pending = a.deliver(raw)
        assertEquals("pending_approval", pending.st())
        assertTrue(a.admin.approve(pending["approval_id"]!!.jsonPrimitive.content))
        assertEquals("completed", a.deliver(capture("replay-same-r01")).st())
        assertEquals(1, sends())
        now += 2_000
        assertEquals("completed", a.deliver(raw).st(), "the captured request reads the stored outcome")
        assertEquals(1, sends())
    }

    @Test fun aCompletedSendDeliveredAgainAfterARestartReadsTheOutcomeAndSendsNothing() {
        val a = Instance()
        a.admin.addGrant(bots, setOf(SEND_MESSAGES))
        val raw = capture("replay-done-r02")
        val pending = a.deliver(raw)
        assertTrue(a.admin.approve(pending["approval_id"]!!.jsonPrimitive.content))
        assertEquals("completed", a.deliver(capture("replay-done-r02")).st())
        assertEquals(1, sends())
        now += 5_000
        val b = Instance()
        assertEquals("completed", b.deliver(raw).st(), "the captured request reads the stored outcome after a restart")
        assertEquals(1, sends(), "the captured request did not send again")
    }

    @Test fun aWaitingSendDeliveredAgainIsRefusedAndTheOneApprovalSendsOnce() {
        val a = Instance()
        a.admin.addGrant(bots, setOf(SEND_MESSAGES))
        val raw = capture("replay-wait-r03")
        val pending = a.deliver(raw)
        assertEquals("pending_approval", pending.st())
        val approvalId = pending["approval_id"]!!.jsonPrimitive.content
        // Same process: a waiting request has no receipt yet, so the nonce check is what refuses the replay.
        assertEquals("replayed_nonce", a.deliver(raw).code())
        now += 5_000
        val b = Instance()
        // After a restart the nonce list is empty, so the request is refused as stale instead.
        assertEquals("stale_timestamp", b.deliver(raw).code())
        assertEquals(0, sends())
        assertTrue(b.admin.approve(approvalId))
        assertEquals(0, sends(), "approving alone sends nothing: the request is sent again to collect it")
        assertEquals("completed", b.deliver(capture("replay-wait-r03")).st())
        assertEquals(1, sends(), "one approval, one send")
        // Now a receipt exists, so the captured request reads the stored outcome and sends nothing.
        assertEquals("completed", b.deliver(raw).st())
        assertEquals(1, sends())
    }
}

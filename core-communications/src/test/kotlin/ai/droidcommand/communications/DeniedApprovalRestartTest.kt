package ai.droidcommand.communications

import ai.droidcommand.communications.CommsPermission.SEND_MESSAGES
import ai.droidcommand.security.InMemoryAuditLog
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * An approval the owner denied stays denied after a restart (files-backed, a second broker over the same
 * directory): it cannot be approved late and the same request id sends nothing. Tests only: pins current
 * behaviour, no behaviour change.
 */
class DeniedApprovalRestartTest {
    private val dir: Path = Files.createTempDirectory("comms-denied-restart")
    private var now = 1_800_000_000_000L
    private var seq = 0
    private val backend = FakeBackend()
    private val to = mapOf("to" to "+1 555 010 0101", "body" to "running late")

    private inner class Instance {
        val grants = JsonFileGrantStore(dir.resolve("grants.json"))
        val approvals = ApprovalQueue({ now }, JsonFileApprovalStore(dir.resolve("approvals.json")))
        val broker = CommsBroker(backend, null, grants, approvals, JsonFileReceiptStore(dir.resolve("receipts.json")), KillSwitch(), InMemoryAuditLog(), { now })
        val admin = CommsAdmin(grants, approvals, KillSwitch(), { now }) { "g" + (++seq) }

        fun call(rid: String) = CommsContract.JSON.parseToJsonElement(
            broker.handle(
                "com.victorious.bots",
                """{"v":1,"task":"call","request_id":"$rid","nonce":"${(++seq).toString(16).padStart(32, '0')}","ts":$now,"expires_at":${now + 60_000},"capability":"communications.send_sms","args":{${to.entries.joinToString(",") { "\"${it.key}\":\"${it.value}\"" }}}}""",
            ),
        ) as kotlinx.serialization.json.JsonObject
    }

    private fun kotlinx.serialization.json.JsonObject.st() = this["state"]?.jsonPrimitive?.content
    private fun kotlinx.serialization.json.JsonObject.cd() = this["code"]?.jsonPrimitive?.content

    @Test fun aDeniedApprovalCannotBeApprovedLateAfterARestart() {
        val a = Instance()
        a.admin.addGrant("com.victorious.bots", setOf(SEND_MESSAGES))
        val p = a.call("send-denied-1")
        assertEquals("pending_approval", p.st())
        val id = p["approval_id"]!!.jsonPrimitive.content
        assertTrue(a.admin.deny(id))
        now += 1_000
        val b = Instance()
        assertTrue(b.admin.pending().isEmpty(), "a denied item is not offered for review again")
        assertFalse(b.approvals.decide(id, approve = true), "and a denial cannot be turned into an approval")
        assertEquals(0, backend.calls.size)
    }

    @Test fun theSameRequestIdAfterARestartStaysDeniedAndSendsNothing() {
        val a = Instance()
        a.admin.addGrant("com.victorious.bots", setOf(SEND_MESSAGES))
        val p = a.call("send-denied-2")
        assertTrue(a.admin.deny(p["approval_id"]!!.jsonPrimitive.content))
        now += 1_000
        val b = Instance()
        assertEquals("denied", b.call("send-denied-2").cd())
        assertTrue(b.admin.pending().isEmpty(), "retrying a denied request does not queue a new approval")
        assertEquals(0, backend.calls.size)
    }
}

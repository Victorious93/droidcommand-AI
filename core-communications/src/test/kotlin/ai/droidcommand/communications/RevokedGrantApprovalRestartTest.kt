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
 * A grant revoked while its approval was waiting stays revoked after a restart (files-backed, a second broker
 * over the same directory): approving afterwards sends nothing. Tests only: pins current behaviour, no
 * behaviour change.
 */
class RevokedGrantApprovalRestartTest {
    private val dir: Path = Files.createTempDirectory("comms-revoke-restart")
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

    @Test fun anApprovalGivenAfterTheGrantWasRevokedAndTheAppRestartedSendsNothing() {
        val a = Instance()
        val g = a.admin.addGrant("com.victorious.bots", setOf(SEND_MESSAGES))
        val p = a.call("send-revoke-r1")
        assertEquals("pending_approval", p.st())
        val id = p["approval_id"]!!.jsonPrimitive.content
        assertTrue(a.admin.revoke(g.id))
        now += 1_000
        val b = Instance()
        assertTrue(b.admin.approve(id), "the approval itself can still be recorded")
        assertEquals("not_granted", b.call("send-revoke-r1").cd())
        assertEquals(0, backend.calls.size)
    }

    @Test fun aRevokedGrantStaysRevokedAfterARestartForANewRequestToo() {
        val a = Instance()
        val g = a.admin.addGrant("com.victorious.bots", setOf(SEND_MESSAGES))
        assertTrue(a.admin.revoke(g.id))
        val b = Instance()
        assertEquals("not_granted", b.call("send-revoke-r2").cd())
        assertEquals(0, backend.calls.size)
    }
}

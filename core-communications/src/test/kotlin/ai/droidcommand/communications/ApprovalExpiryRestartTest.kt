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
 * An approval that runs out while the app is down stays out after a restart (files-backed, a second broker over
 * the same directory). Tests only: pins current behaviour, no behaviour change.
 */
class ApprovalExpiryRestartTest {
    private val dir: Path = Files.createTempDirectory("comms-expiry-restart")
    private var now = 1_800_000_000_000L
    private var seq = 0
    private val backend = FakeBackend()
    private val to = mapOf("to" to "+1 555 010 0101", "body" to "running late")

    private inner class Instance {
        val grants = JsonFileGrantStore(dir.resolve("grants.json"))
        val approvals = ApprovalQueue({ now }, JsonFileApprovalStore(dir.resolve("approvals.json")))
        val broker = CommsBroker(backend, null, grants, approvals, JsonFileReceiptStore(dir.resolve("receipts.json")), KillSwitch(), InMemoryAuditLog(), { now })
        val admin = CommsAdmin(grants, approvals, KillSwitch(), { now }) { "g" + (++seq) }

        /** The request lives 60 s, as in PersistenceTest. */
        fun call(rid: String, expiresAt: Long = now + 60_000) = CommsContract.JSON.parseToJsonElement(
            broker.handle(
                "com.victorious.bots",
                """{"v":1,"task":"call","request_id":"$rid","nonce":"${(++seq).toString(16).padStart(32, '0')}","ts":$now,"expires_at":$expiresAt,"capability":"communications.send_sms","args":{${to.entries.joinToString(",") { "\"${it.key}\":\"${it.value}\"" }}}}""",
            ),
        ) as kotlinx.serialization.json.JsonObject
    }

    private fun kotlinx.serialization.json.JsonObject.st() = this["state"]?.jsonPrimitive?.content

    @Test fun aPendingApprovalThatExpiredWhileTheAppWasDownCannotBeApprovedAfterARestart() {
        val a = Instance()
        a.admin.addGrant("com.victorious.bots", setOf(SEND_MESSAGES))
        val p = a.call("send-expiry-1")
        assertEquals("pending_approval", p.st())
        val id = p["approval_id"]!!.jsonPrimitive.content
        now += 120_000
        val b = Instance()
        assertTrue(b.admin.pending().isEmpty(), "an expired item is not offered for review")
        assertFalse(b.approvals.decide(id, approve = true), "and it cannot be approved late")
        assertEquals(0, backend.calls.size)
    }

    @Test fun anApprovalGivenBeforeARestartDoesNotSendIfItExpiredWhileTheAppWasDown() {
        val a = Instance()
        a.admin.addGrant("com.victorious.bots", setOf(SEND_MESSAGES))
        val p = a.call("send-expiry-2")
        assertTrue(a.approvals.decide(p["approval_id"]!!.jsonPrimitive.content, approve = true))
        now += 120_000
        val b = Instance()
        b.call("send-expiry-2", expiresAt = now + 60_000)
        assertEquals(0, backend.calls.size, "an expired approval authorises nothing")
    }
}

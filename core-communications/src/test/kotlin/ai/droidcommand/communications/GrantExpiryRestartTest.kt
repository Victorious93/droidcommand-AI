package ai.droidcommand.communications

import ai.droidcommand.communications.CommsPermission.READ_CONTACTS
import ai.droidcommand.security.InMemoryAuditLog
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A grant with a lifetime that runs out while the app is down grants nothing after a restart (files-backed, a
 * second broker over the same directory). Tests only: pins current behaviour, no behaviour change.
 */
class GrantExpiryRestartTest {
    private val dir: Path = Files.createTempDirectory("comms-grant-expiry")
    private var now = 1_800_000_000_000L
    private var seq = 0

    private inner class Instance {
        val grants = JsonFileGrantStore(dir.resolve("grants.json"))
        val approvals = ApprovalQueue({ now }, JsonFileApprovalStore(dir.resolve("approvals.json")))
        val broker = CommsBroker(FakeBackend(), null, grants, approvals, JsonFileReceiptStore(dir.resolve("receipts.json")), KillSwitch(), InMemoryAuditLog(), { now })
        val admin = CommsAdmin(grants, approvals, KillSwitch(), { now }) { "g" + (++seq) }

        fun read(rid: String) = CommsContract.JSON.parseToJsonElement(
            broker.handle(
                "com.victorious.bots",
                """{"v":1,"task":"call","request_id":"$rid","nonce":"${(++seq).toString(16).padStart(32, '0')}","ts":$now,"expires_at":${now + 60_000},"capability":"communications.list_contacts","args":{}}""",
            ),
        ) as kotlinx.serialization.json.JsonObject
    }

    private fun kotlinx.serialization.json.JsonObject.st() = this["state"]?.jsonPrimitive?.content
    private fun kotlinx.serialization.json.JsonObject.cd() = this["code"]?.jsonPrimitive?.content

    @Test fun aGrantThatExpiredWhileTheAppWasDownGrantsNothingAfterARestart() {
        val a = Instance()
        a.admin.addGrant("com.victorious.bots", setOf(READ_CONTACTS), ttlMs = 60_000)
        assertEquals("completed", a.read("read-exp-0001").st())
        now += 61_000
        assertEquals("not_granted", Instance().read("read-exp-0002").cd())
    }

    @Test fun aGrantStillInsideItsLifetimeStillWorksAfterARestart() {
        val a = Instance()
        a.admin.addGrant("com.victorious.bots", setOf(READ_CONTACTS), ttlMs = 60_000)
        now += 30_000
        assertEquals("completed", Instance().read("read-exp-0003").st())
    }

    @Test fun aGrantIsDeadAtExactlyItsExpiryInstantAfterARestart() {
        val a = Instance()
        a.admin.addGrant("com.victorious.bots", setOf(READ_CONTACTS), ttlMs = 60_000)
        now += 60_000
        assertEquals("not_granted", Instance().read("read-exp-0004").cd())
    }
}

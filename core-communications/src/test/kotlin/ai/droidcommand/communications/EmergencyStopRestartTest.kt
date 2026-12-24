package ai.droidcommand.communications

import ai.droidcommand.communications.CommsPermission.ENABLE_AUTO_REPLY
import ai.droidcommand.communications.CommsPermission.PLACE_CALLS
import ai.droidcommand.communications.CommsPermission.READ_CONTACTS
import ai.droidcommand.communications.CommsPermission.SEND_MESSAGES
import ai.droidcommand.security.InMemoryAuditLog
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The emergency stop, with the grant still live, across a restart (files-backed, a second broker over the same
 * directory). A stopped app that restarts stays stopped for sends, an approval given earlier does not send, and
 * only a release the owner makes frees it. Tests only: pins current behaviour, no behaviour change.
 */
class EmergencyStopRestartTest {
    private val dir: Path = Files.createTempDirectory("comms-stop-restart")
    private var now = 1_800_000_000_000L
    private var seq = 0
    private val backend = FakeBackend()
    private val to = mapOf("to" to "+1 555 010 0101", "body" to "running late")

    private inner class Instance {
        val grants = JsonFileGrantStore(dir.resolve("grants.json"))
        val approvals = ApprovalQueue({ now }, JsonFileApprovalStore(dir.resolve("approvals.json")))
        val kill = KillSwitch({ on -> if (on) Files.write(dir.resolve("kill"), byteArrayOf(1)) else Files.deleteIfExists(dir.resolve("kill")) }, Files.exists(dir.resolve("kill")))
        val broker = CommsBroker(backend, null, grants, approvals, JsonFileReceiptStore(dir.resolve("receipts.json")), kill, InMemoryAuditLog(), { now })
        val admin = CommsAdmin(grants, approvals, kill, { now }) { "g" + (++seq) }

        fun call(cap: String, args: Map<String, String> = emptyMap(), rid: String) = CommsContract.JSON.parseToJsonElement(
            broker.handle(
                "com.victorious.bots",
                """{"v":1,"task":"call","request_id":"$rid","nonce":"${(++seq).toString(16).padStart(32, '0')}","ts":$now,"expires_at":${now + 60_000},"capability":"$cap","args":{${args.entries.joinToString(",") { "\"${it.key}\":\"${it.value}\"" }}}}""",
            ),
        ) as JsonObject
    }

    private fun JsonObject.st() = this["state"]?.jsonPrimitive?.content
    private fun JsonObject.cd() = this["code"]?.jsonPrimitive?.content

    @Test fun aStopWithTheGrantStillLiveRefusesSendsAfterARestartButNotReads() {
        val a = Instance()
        a.admin.addGrant("com.victorious.bots", setOf(SEND_MESSAGES, READ_CONTACTS))
        a.admin.engageKill()
        now += 1_000
        val b = Instance()
        assertTrue(b.kill.engaged, "the stop survived the restart")
        assertEquals("kill_switch", b.call("communications.send_sms", to, "send-stop-r01").cd())
        assertTrue(backend.calls.isEmpty(), "nothing was sent")
        assertEquals("completed", b.call("communications.list_contacts", rid = "read-stop-r01").st(), "reads are not stopped")
    }

    @Test fun anApprovalGivenBeforeAStopAndARestartSendsNothing() {
        val a = Instance()
        a.admin.addGrant("com.victorious.bots", setOf(SEND_MESSAGES))
        val pending = a.call("communications.send_sms", to, "send-stop-r02")
        assertEquals("pending_approval", pending.st())
        assertTrue(a.admin.approve(pending["approval_id"]!!.jsonPrimitive.content))
        a.admin.engageKill()
        now += 1_000
        val b = Instance()
        assertEquals("kill_switch", b.call("communications.send_sms", to, "send-stop-r02").cd())
        assertTrue(backend.calls.isEmpty(), "the earlier approval did not send while stopped")
    }

    @Test fun onlyAnOwnerReleaseFreesSendsAfterARestartAndAStoppedRequestIdStaysRefused() {
        val a = Instance()
        a.admin.addGrant("com.victorious.bots", setOf(SEND_MESSAGES))
        a.admin.engageKill()
        assertEquals("kill_switch", a.call("communications.send_sms", to, "send-stop-r03").cd())
        now += 1_000
        val b = Instance()
        assertEquals("kill_switch", b.call("communications.send_sms", to, "send-stop-r04").cd(), "a second restart does not free it")
        b.admin.releaseKill()
        val c = Instance()
        assertFalse(c.kill.engaged, "the release is stored")
        assertEquals("kill_switch", c.call("communications.send_sms", to, "send-stop-r03").cd(), "the refused attempt is on record")
        assertEquals("pending_approval", c.call("communications.send_sms", to, "send-stop-r05").st(), "a fresh request needs a fresh approval")
        assertTrue(backend.calls.isEmpty())
    }

    @Test fun afterARestartTheStopAlsoBlocksCallsAndEnablingAutoReplyButNotPausingOrDisablingAndDiscoverSaysSo() {
        val a = Instance()
        a.admin.addGrant("com.victorious.bots", setOf(PLACE_CALLS, ENABLE_AUTO_REPLY))
        a.admin.engageKill()
        now += 1_000
        val b = Instance()
        val enable = mapOf("conversation" to "1", "bot_id" to "b", "enabled" to "true")
        val disable = mapOf("conversation" to "1", "bot_id" to "b", "enabled" to "false")
        assertEquals("kill_switch", b.call("communications.place_call", mapOf("to" to "5550100101"), "call-stop-r06").cd())
        assertEquals("kill_switch", b.call("communications.set_auto_reply", enable, "auto-stop-r06").cd())
        assertEquals("completed", b.call("communications.pause_agent", rid = "pause-stop-r06").st(), "pausing is never stopped")
        assertEquals("completed", b.call("communications.set_auto_reply", disable, "auto-off-r06").st(), "switching auto-reply off is never stopped")
        assertTrue(CommsContract.JSON.parseToJsonElement(b.broker.discover()).jsonObject["kill_switch"]!!.jsonPrimitive.content.toBoolean(), "discover reports the stop after a restart")
        // Only the two refused requests were turned away; the backend saw the pause and the switch-off, never a call or an enable.
        assertEquals(
            listOf("communications.pause_agent", "communications.set_auto_reply"),
            backend.calls.map { it.first },
        )
        assertEquals("false", backend.calls.last().second["enabled"])
    }
}

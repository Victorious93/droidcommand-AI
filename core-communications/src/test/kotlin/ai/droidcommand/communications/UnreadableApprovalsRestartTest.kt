package ai.droidcommand.communications

import ai.droidcommand.communications.CommsPermission.SEND_MESSAGES
import ai.droidcommand.security.InMemoryAuditLog
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A damaged `approvals.json` never turns into authority (files-backed, a second broker over the same directory):
 * a waiting approval is lost rather than guessed at, it cannot be approved by its old id, nothing is sent, and the
 * unreadable file is kept (renamed) for the owner to inspect. An entry with an unknown state reads as denied. Tests
 * only: pins current behaviour, no behaviour change.
 */
class UnreadableApprovalsRestartTest {
    private val dir: Path = Files.createTempDirectory("comms-bad-approvals")
    private val file: Path = dir.resolve("approvals.json")
    private var now = 1_800_000_000_000L
    private var seq = 0
    private val backend = FakeBackend()
    private val to = mapOf("to" to "+1 555 010 0101", "body" to "running late")

    private inner class Instance {
        val grants = JsonFileGrantStore(dir.resolve("grants.json"))
        val approvals = ApprovalQueue({ now }, JsonFileApprovalStore(file))
        val broker = CommsBroker(backend, null, grants, approvals, JsonFileReceiptStore(dir.resolve("receipts.json")), KillSwitch(), InMemoryAuditLog(), { now })
        val admin = CommsAdmin(grants, approvals, KillSwitch(), { now }) { "g" + (++seq) }

        fun send(rid: String) = CommsContract.JSON.parseToJsonElement(
            broker.handle(
                "com.victorious.bots",
                """{"v":1,"task":"call","request_id":"$rid","nonce":"${(++seq).toString(16).padStart(32, '0')}","ts":$now,"expires_at":${now + 60_000},"capability":"communications.send_sms","args":{${to.entries.joinToString(",") { "\"${it.key}\":\"${it.value}\"" }}}}""",
            ),
        ) as JsonObject
    }

    private fun JsonObject.st() = this["state"]?.jsonPrimitive?.content

    private fun keptCopies() = Files.list(dir).use { s -> s.filter { it.fileName.toString().startsWith("approvals.json.corrupt-") }.count() }

    private fun waitingApprovalId(a: Instance, rid: String): String {
        a.admin.addGrant("com.victorious.bots", setOf(SEND_MESSAGES))
        val p = a.send(rid)
        assertEquals("pending_approval", p.st())
        return p["approval_id"]!!.jsonPrimitive.content
    }

    @Test fun garbageInTheFileLosesTheWaitingApprovalAndSendsNothing() {
        val a = Instance()
        val id = waitingApprovalId(a, "send-badapp-1")
        Files.write(file, "{ not json".toByteArray())
        now += 1_000
        val b = Instance()
        assertTrue(b.admin.pending().isEmpty(), "the unreadable item is not offered for review")
        assertFalse(b.approvals.decide(id, approve = true), "the old approval id cannot be approved")
        assertEquals(0, backend.calls.size)
        assertEquals(1L, keptCopies(), "the unreadable file is kept, renamed")
    }

    @Test fun oneEntryMissingAFieldMakesTheWholeFileUnreadableNotPartlyTrusted() {
        val a = Instance()
        val id = waitingApprovalId(a, "send-badapp-2")
        val good = String(Files.readAllBytes(file))
        assertTrue(good.contains(id))
        // A second entry with no "request_id": the load fails as a whole, so the good entry is not trusted either.
        Files.write(file, good.trimEnd().removeSuffix("]").plus(""",{"id":"x","caller":"c","hash":"h","capability":"communications.send_sms","state":"APPROVED"}]""").toByteArray())
        val b = Instance()
        assertTrue(b.admin.pending().isEmpty())
        assertFalse(b.approvals.decide(id, approve = true))
        assertFalse(b.approvals.decide("x", approve = true))
        assertEquals(0, backend.calls.size)
        assertEquals(1L, keptCopies())
    }

    @Test fun anUnknownStateReadsAsDeniedAndCannotBeApprovedLate() {
        val a = Instance()
        val id = waitingApprovalId(a, "send-badapp-3")
        val text = String(Files.readAllBytes(file))
        assertTrue(text.contains("\"PENDING\""))
        Files.write(file, text.replace("\"PENDING\"", "\"MAYBE\"").toByteArray())
        val b = Instance()
        assertTrue(b.admin.pending().isEmpty(), "an unknown state is not pending")
        assertFalse(b.approvals.decide(id, approve = true), "and it is not approvable")
        assertEquals(0, backend.calls.size)
    }
}

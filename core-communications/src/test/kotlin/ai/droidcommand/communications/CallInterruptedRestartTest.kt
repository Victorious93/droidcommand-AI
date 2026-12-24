package ai.droidcommand.communications

import ai.droidcommand.communications.CommsPermission.ENABLE_AUTO_REPLY
import ai.droidcommand.communications.CommsPermission.PLACE_CALLS
import ai.droidcommand.security.InMemoryAuditLog
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * A phone call is reserved before it starts, like a send: if the app dies while the call is being placed, the
 * same request id after a restart is "unknown" and the call is never placed a second time, and a finished call
 * is not placed again by a repeat. Synthetic, file-backed (a second broker over the same directory). Tests only:
 * pins current behaviour, no behaviour change.
 */
class CallInterruptedRestartTest {
    private var now = 1_800_000_000_000L
    private var seq = 0
    private val dir = Files.createTempDirectory("comms-call-reserve")
    private val backend = FakeBackend()

    /** Stands for the process dying: an Error is not caught by the broker, so nothing after the call runs. */
    private class ProcessDied : Error()

    private inner class Instance {
        private val grants = JsonFileGrantStore(dir.resolve("grants.json"))
        private val approvals = ApprovalQueue({ now }, JsonFileApprovalStore(dir.resolve("approvals.json")))
        private val kill = KillSwitch()
        private val broker = CommsBroker(backend, null, grants, approvals, JsonFileReceiptStore(dir.resolve("receipts.json")), kill, InMemoryAuditLog(), { now })
        val admin = CommsAdmin(grants, approvals, kill, { now }) { "g" + (++seq) }

        fun placeCall(rid: String, to: String = "+1 555 010 0101"): JsonObject = CommsContract.JSON.parseToJsonElement(
            broker.handle(
                "com.victorious.bots",
                """{"v":1,"task":"call","request_id":"$rid","nonce":"${(++seq).toString(16).padStart(32, '0')}","ts":$now,"expires_at":${now + 60_000},"actor":{"bot_id":"bot-1","mode":"auto"},"capability":"communications.place_call","args":{"to":"$to"}}""",
            ),
        ) as JsonObject
    }

    private fun JsonObject.field(name: String) = this[name]?.jsonPrimitive?.content

    private fun granted() = Instance().also {
        it.admin.addGrant("com.victorious.bots", setOf(ENABLE_AUTO_REPLY, PLACE_CALLS), botId = "bot-1")
    }

    @Test fun aCallInterruptedByProcessDeathIsUnknownAndNeverPlacedAgain() {
        val a = granted()
        backend.result = { throw ProcessDied() }
        assertFailsWith<ProcessDied> { a.placeCall("call-crash-1") }
        assertEquals(1, backend.calls.size)

        backend.result = { BackendResult.Ok() }
        now += 5_000
        val again = Instance().placeCall("call-crash-1")
        assertEquals("unknown", again.field("state"))
        assertEquals("outcome_unknown", again.field("code"))
        assertEquals(1, backend.calls.size, "the call was not placed a second time")
    }

    @Test fun aFinishedCallIsNotPlacedAgainByARepeatAfterARestart() {
        val a = granted()
        assertEquals("completed", a.placeCall("call-done-1").field("state"))
        now += 5_000
        assertEquals("completed", Instance().placeCall("call-done-1").field("state"))
        assertEquals(1, backend.calls.size)
    }

    @Test fun aRequestIdOfAnInterruptedCallCannotBeReusedForAnotherNumber() {
        val a = granted()
        backend.result = { throw ProcessDied() }
        assertFailsWith<ProcessDied> { a.placeCall("call-crash-2") }

        backend.result = { BackendResult.Ok() }
        now += 5_000
        val other = Instance().placeCall("call-crash-2", to = "+1 555 010 0199")
        assertEquals(1, backend.calls.size, "no call was placed to the other number")
        assertEquals("request_id_reused", other.field("code"))
    }
}

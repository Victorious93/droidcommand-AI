package ai.droidcommand.communications

import ai.droidcommand.communications.CommsPermission.ENABLE_AUTO_REPLY
import ai.droidcommand.communications.CommsPermission.PLACE_CALLS
import ai.droidcommand.security.InMemoryAuditLog
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * An outcome the backend itself reports as uncertain (it answered "unknown", or it threw after the hand-off)
 * stays unknown across a restart: the same request id reads "unknown" from the saved receipt, the call is never
 * placed again, and the receipt task still says unknown. Synthetic, file-backed (a second broker over the same
 * directory). Tests only: pins current behaviour, no behaviour change.
 */
class UncertainOutcomeRestartTest {
    private var now = 1_800_000_000_000L
    private var seq = 0
    private val dir = Files.createTempDirectory("comms-uncertain-restart")
    private val backend = FakeBackend()
    private val bots = "com.victorious.bots"

    private inner class Instance {
        private val grants = JsonFileGrantStore(dir.resolve("grants.json"))
        private val approvals = ApprovalQueue({ now }, JsonFileApprovalStore(dir.resolve("approvals.json")))
        private val kill = KillSwitch()
        private val broker = CommsBroker(backend, null, grants, approvals, JsonFileReceiptStore(dir.resolve("receipts.json")), kill, InMemoryAuditLog(), { now })
        val admin = CommsAdmin(grants, approvals, kill, { now }) { "g" + (++seq) }

        fun placeCall(rid: String): JsonObject = CommsContract.JSON.parseToJsonElement(
            broker.handle(
                bots,
                """{"v":1,"task":"call","request_id":"$rid","nonce":"${(++seq).toString(16).padStart(32, '0')}","ts":$now,"expires_at":${now + 60_000},"actor":{"bot_id":"bot-1","mode":"auto"},"capability":"communications.place_call","args":{"to":"+1 555 010 0101"}}""",
            ),
        ) as JsonObject

        fun receipt(rid: String): JsonObject = CommsContract.JSON.parseToJsonElement(
            broker.handle(bots, """{"v":1,"task":"receipt","request_id":"$rid"}"""),
        ) as JsonObject
    }

    private fun JsonObject.field(name: String) = this[name]?.jsonPrimitive?.content

    private fun granted() = Instance().also {
        it.admin.addGrant(bots, setOf(ENABLE_AUTO_REPLY, PLACE_CALLS), botId = "bot-1")
    }

    @Test fun anUncertainBackendAnswerStaysUnknownAndIsNotPlacedAgainAfterARestart() {
        val a = granted()
        backend.result = { BackendResult.Uncertain("gateway stopped answering") }
        val first = a.placeCall("uncertain-r01")
        assertEquals("unknown", first.field("state"), first.toString())
        assertEquals(1, backend.calls.size)

        backend.result = { BackendResult.Ok() }
        now += 5_000
        val b = Instance()
        val again = b.placeCall("uncertain-r01")
        assertEquals("unknown", again.field("state"))
        assertEquals("outcome_unknown", again.field("code"))
        assertEquals("unknown", b.receipt("uncertain-r01").field("state"))
        assertEquals(1, backend.calls.size, "the call was not placed a second time")
    }

    @Test fun aBackendThatThrowsAfterTheHandOffIsUnknownAndNotPlacedAgainAfterARestart() {
        val a = granted()
        backend.throwOn += "communications.place_call"
        assertEquals("unknown", a.placeCall("uncertain-r02").field("state"))

        backend.throwOn.clear()
        now += 5_000
        assertEquals("unknown", Instance().placeCall("uncertain-r02").field("state"))
        assertEquals(1, backend.calls.size, "the call was not placed a second time")
    }
}

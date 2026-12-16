package ai.droidcommand.communications

import ai.droidcommand.communications.CommsPermission.SEND_MESSAGES
import ai.droidcommand.security.InMemoryAuditLog
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * An owner-approved send whose receipt cannot be reserved (store full or unwritable) sends nothing.
 * Pins current behaviour: the approval is consumed before the reservation, so the owner must approve again
 * under a new request id; a resend of the same id reads "approval_used", never a send.
 */
class ApprovedSendStoreFailureTest {
    private val to = mapOf("to" to "+1 555 010 0101", "body" to "running late")

    private fun rigWith(store: ReceiptStore): Pair<FakeBackend, Triple<ApprovalQueue, CommsBroker, (String) -> String>> {
        var now = 1_800_000_000_000L
        var seq = 0
        val backend = FakeBackend()
        val grants = InMemoryGrantStore()
        grants.add(CommsGrant("g1", Rig.APP, null, null, setOf(SEND_MESSAGES), null, false, now))
        val approvals = ApprovalQueue(clock = { now })
        val broker = CommsBroker(backend, null, grants, approvals, store, KillSwitch(), InMemoryAuditLog(), { now })
        val send = { rid: String ->
            Rig(withModel = false).request("communications.send_sms", to, rid, nonce = (++seq).toString(16).padStart(32, '0'), ts = now, expires = now + 60_000)
        }
        return backend to Triple(approvals, broker, send)
    }

    private fun run(store: ReceiptStore, expectedCode: String) {
        val (backend, t) = rigWith(store)
        val (approvals, broker, send) = t
        fun call(rid: String) = CommsContract.JSON.parseToJsonElement(broker.handle(Rig.APP, send(rid))) as kotlinx.serialization.json.JsonObject
        val first = call("send-full-0001")
        assertEquals("pending_approval", first.state)
        assertTrue(approvals.decide(first["approval_id"]!!.jsonPrimitive.content, approve = true))
        assertEquals(expectedCode, call("send-full-0001").code)
        assertEquals(0, backend.calls.size, "nothing was sent")
        assertEquals("approval_used", call("send-full-0001").code, "the used approval does not authorise a later attempt")
        assertEquals(0, backend.calls.size, "still nothing sent")
    }

    @Test fun aFullReceiptStoreAfterApprovalSendsNothingAndTheSameRequestCannotRunLater() =
        run(JsonFileReceiptStore(java.nio.file.Files.createTempDirectory("comms-full").resolve("receipts.json"), capacity = 0), "receipt_store_full")

    @Test fun anUnwritableReceiptStoreAfterApprovalSendsNothingAndTheSameRequestCannotRunLater() {
        val unwritable = object : ReceiptStore by InMemoryReceiptStore() {
            override fun putIfAbsent(r: Receipt): Receipt = throw java.io.IOException("disk full")
        }
        run(unwritable, "receipts_unavailable")
    }
}

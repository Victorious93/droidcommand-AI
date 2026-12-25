package ai.droidcommand.communications

import ai.droidcommand.communications.CommsPermission.SEND_MESSAGES
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The audit log must record what was decided, never what was said or to whom. Every broker path that writes an audit
 * entry for a send (no grant, waiting, approved and run, denied, replayed nonce, emergency stop) is driven with a
 * recognisable body and number, and no entry may hold either. Tests only: pins current behaviour, no behaviour change.
 */
class AuditNoContentTest {
    private val body = "ZXQ-private-body-marker"
    private val number = "+1 555 010 7788"
    private val args = mapOf("to" to number, "body" to body)

    private fun assertNoContent(r: Rig) {
        val all = r.audit.all()
        assertTrue(all.isNotEmpty(), "the scenario should have been audited")
        for (e in all) {
            val text = e.subject + " " + e.detail
            assertTrue(!text.contains(body), "audit entry holds the message body: ${e.type}")
            assertTrue(!text.contains("5557788") && !text.replace(" ", "").contains("5550107788"), "audit entry holds the recipient: ${e.type}")
        }
    }

    @Test fun aRefusalForALackingGrantRecordsNoContent() {
        val r = Rig()
        r.call("communications.send_sms", args, rid = "audit-nogrant")
        assertTrue(r.audit.all().any { it.type == ai.droidcommand.security.AuditEventType.ACCESS_DENIED })
        assertNoContent(r)
    }

    @Test fun anApprovedAndRunSendRecordsNoContent() {
        val r = Rig()
        r.grant(Rig.APP, SEND_MESSAGES)
        val pending = r.call("communications.send_sms", args, rid = "audit-run")
        r.approvals.decide(pending["approval_id"]!!.jsonPrimitive.content, true)
        r.call("communications.send_sms", args, rid = "audit-run")
        assertEquals(1, r.backend.calls.size)
        assertTrue(r.audit.all().size >= 3, "waiting, approved and executing are all audited")
        assertNoContent(r)
    }

    @Test fun aDeniedSendRecordsNoContent() {
        val r = Rig()
        r.grant(Rig.APP, SEND_MESSAGES)
        val pending = r.call("communications.send_sms", args, rid = "audit-deny")
        r.approvals.decide(pending["approval_id"]!!.jsonPrimitive.content, false)
        r.call("communications.send_sms", args, rid = "audit-deny")
        assertTrue(r.backend.calls.isEmpty())
        assertNoContent(r)
    }

    @Test fun aReplayedNonceAndAnEmergencyStopRecordNoContent() {
        val r = Rig()
        r.grant(Rig.APP, SEND_MESSAGES)
        val nonce = r.nonce()
        r.call("communications.send_sms", args, rid = "audit-replay-1", nonce = nonce)
        assertEquals("replayed_nonce", r.call("communications.send_sms", args, rid = "audit-replay-2", nonce = nonce).code)
        r.kill.engage()
        assertEquals("kill_switch", r.call("communications.send_sms", args, rid = "audit-stop").code)
        assertTrue(r.backend.calls.isEmpty())
        assertNoContent(r)
    }
}

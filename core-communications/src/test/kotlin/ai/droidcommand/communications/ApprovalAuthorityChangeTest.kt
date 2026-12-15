package ai.droidcommand.communications

import ai.droidcommand.communications.CommsPermission.SEND_MESSAGES
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The owner approves a send, then the authority behind it changes before the app asks again.
 * The approval is not enough on its own: the emergency stop and the standing grant are checked on every attempt.
 * Pins current behaviour with synthetic data; nothing here touches a device.
 */
class ApprovalAuthorityChangeTest {
    private val to = mapOf("to" to "+1 555 010 0101", "body" to "running late")

    private fun approved(r: Rig, rid: String) {
        val first = r.call("communications.send_sms", to, rid = rid)
        assertEquals("pending_approval", first.state)
        assertTrue(r.approvals.decide(first["approval_id"]!!.jsonPrimitive.content, approve = true))
    }

    @Test fun anEmergencyStopAfterApprovalSendsNothingAndReleasingItDoesNotReviveTheRequest() {
        val r = Rig(withModel = false)
        r.grant(Rig.APP, SEND_MESSAGES)
        approved(r, "send-stop-01")
        r.kill.engage()
        assertEquals("kill_switch", r.call("communications.send_sms", to, rid = "send-stop-01").code)
        assertTrue(r.backend.calls.isEmpty(), "nothing was sent while stopped")
        r.kill.release()
        val after = r.call("communications.send_sms", to, rid = "send-stop-01")
        assertEquals("kill_switch", after.code, "the stopped attempt is on record; releasing the stop does not revive it")
        assertTrue(r.backend.calls.isEmpty(), "still nothing sent")
        assertEquals("pending_approval", r.call("communications.send_sms", to, rid = "send-stop-02").state, "a fresh request needs a fresh approval")
    }

    @Test fun aRevokedGrantAfterApprovalSendsNothing() {
        val r = Rig(withModel = false)
        val g = r.grant(Rig.APP, SEND_MESSAGES)
        approved(r, "send-rev-001")
        r.grants.revoke(g.id)
        assertEquals("not_granted", r.call("communications.send_sms", to, rid = "send-rev-001").code)
        assertTrue(r.backend.calls.isEmpty())
    }

    @Test fun anExpiredGrantAfterApprovalSendsNothing() {
        val r = Rig(withModel = false)
        r.grant(Rig.APP, SEND_MESSAGES, expires = r.now + 10_000)
        approved(r, "send-exp-001")
        r.now += 11_000
        assertEquals("not_granted", r.call("communications.send_sms", to, rid = "send-exp-001").code)
        assertTrue(r.backend.calls.isEmpty())
    }

    @Test fun aRefusedAttemptDoesNotSpendTheApproval() {
        val r = Rig(withModel = false)
        val g = r.grant(Rig.APP, SEND_MESSAGES)
        approved(r, "send-keep-001")
        r.grants.revoke(g.id)
        assertEquals("not_granted", r.call("communications.send_sms", to, rid = "send-keep-001").code)
        // The owner re-grants; the earlier approval (same request, same arguments) still sends exactly once.
        r.grant(Rig.APP, SEND_MESSAGES)
        assertEquals("completed", r.call("communications.send_sms", to, rid = "send-keep-001").state)
        assertEquals(1, r.backend.calls.size)
        r.call("communications.send_sms", to, rid = "send-keep-001")
        assertEquals(1, r.backend.calls.size, "a repeat is answered from the receipt")
    }
}

package ai.droidcommand.security

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EmergencyStopTest {
    @Test
    fun `stop records only the source label, never screen text`() {
        val audit = InMemoryAuditLog()
        val activity = mutableListOf<StopRecord>()
        val stop = EmergencyStop(auditLog = audit, activity = { activity += it })
        stop.beginRun("run-1", "pilot")
        stop.registerRemoteWork(
            OutstandingRemoteWork(
                id = "remote-1",
                kind = "companion",
                summary = "Tap Sign in on\npassword: hunter2",
            ),
        )
        assertTrue(stop.stop(StopSource.VOLUME_DOWN))
        val record = stop.lastStop()!!
        assertEquals("Owner stopped (volume down)", record.reason)
        assertFalse(record.reason.contains("hunter2"))
        assertFalse(record.reason.contains("Sign in"))
        assertEquals("companion", record.outstandingRemote.single().summary)
        assertFalse(record.outstandingRemote.single().summary.contains("hunter2"))
        val stored = audit.all().single()
        assertEquals(AuditEventType.RUN_STOPPED, stored.type)
        assertEquals("Owner stopped (volume down)", stored.detail)
        assertFalse(stored.detail.contains("hunter2"))
        assertFalse(stored.subject.contains("hunter2"))
        assertEquals(record.reason, activity.single().reason)
        StopSource.entries.forEach { source ->
            val reason = EmergencyStop.reasonFor(source)
            assertFalse(reason.contains("password", ignoreCase = true), reason)
            assertFalse(reason.contains("hunter2"), reason)
            assertFalse(reason.contains("Sign in"), reason)
        }
    }

    @Test
    fun `outstanding remote work stays listed until acknowledged`() {
        val stop = EmergencyStop()
        stop.beginRun("run-1", "pilot")
        stop.registerRemoteWork(OutstandingRemoteWork("a", "companion", "Fetch status"))
        stop.registerRemoteWork(OutstandingRemoteWork("b", "node", "List devices"))
        stop.stop(StopSource.ON_SCREEN)
        assertEquals(listOf("a", "b"), stop.unacknowledgedRemote().map { it.id })
        stop.acknowledgeRemote("a")
        assertEquals(listOf("b"), stop.unacknowledgedRemote().map { it.id })
        stop.acknowledgeAllRemote()
        assertTrue(stop.unacknowledgedRemote().isEmpty())
    }

    @Test
    fun `stop while offline still cancels and refuses later dispatch`() {
        val stop = EmergencyStop()
        stop.beginRun("offline-run", "pilot")
        assertTrue(stop.hasActiveRun())
        assertTrue(stop.stop(StopSource.NOTIFICATION))
        assertFalse(stop.hasActiveRun())
        assertFalse(stop.allowDispatch("offline-run"))
        assertFalse(stop.acceptModelReply("offline-run"))
        assertFalse(stop.stillThisRun("offline-run"))
        assertEquals("Owner stopped (notification Stop)", stop.lastStop()!!.reason)
    }

    @Test
    fun `late model replies after the run id changes are discarded`() {
        val stop = EmergencyStop()
        stop.beginRun("run-old", "supervised")
        assertTrue(stop.acceptModelReply("run-old"))
        stop.endRun("run-old")
        stop.beginRun("run-new", "supervised")
        assertFalse(stop.acceptModelReply("run-old"))
        assertTrue(stop.acceptModelReply("run-new"))
        assertTrue(stop.allowDispatch("run-new"))
        assertFalse(stop.allowDispatch("run-old"))
        stop.stop(StopSource.ON_SCREEN)
        assertFalse(stop.acceptModelReply("run-new"))
        assertFalse(stop.allowDispatch("run-new"))
    }

    @Test
    fun `stop just before dispatch refuses every queued hook and further action`() {
        val stop = EmergencyStop()
        var dispatched = 0
        var cancelled = 0
        stop.addCancelHook { cancelled += 1 }
        stop.beginRun("run-1", "pilot")
        assertTrue(stop.allowDispatch("run-1"))
        stop.stop(StopSource.FLOATING)
        if (stop.allowDispatch("run-1")) dispatched += 1
        assertEquals(0, dispatched)
        assertEquals(1, cancelled)
        assertFalse(stop.stop(StopSource.ON_SCREEN))
    }

    @Test
    fun `unavailable key capture is exposed and on-screen stop still works`() {
        val stop = EmergencyStop()
        assertFalse(stop.keyCapture().available)
        assertTrue(stop.keyCapture().unavailableReason.contains("on-screen Stop"))
        stop.setKeyCapture(KeyCaptureStatus.GESTURE_OFF)
        assertTrue(stop.keyCapture().unavailableReason.contains("on-screen Stop"))
        stop.beginRun("run-1")
        assertTrue(stop.stop(StopSource.ON_SCREEN))
        stop.setKeyCapture(KeyCaptureStatus.AVAILABLE)
        assertTrue(stop.keyCapture().available)
        assertEquals("", stop.keyCapture().unavailableReason)
    }

    @Test
    fun `voice stop is ignored unless a run is active and never stores the phrase`() {
        val audit = InMemoryAuditLog()
        val stop = EmergencyStop(auditLog = audit)
        assertFalse(stop.considerVoiceStop("stop now"))
        assertNull(stop.lastStop())
        stop.beginRun("run-1", "pilot")
        assertTrue(stop.considerVoiceStop("Emergency stop!"))
        assertEquals("Owner stopped (voice)", stop.lastStop()!!.reason)
        assertTrue(audit.all().none { it.detail.contains("Emergency") })
        assertFalse(VoiceEmergencyStop.matches("what time is it"))
        assertTrue(VoiceEmergencyStop.matches(" halt "))
    }
}

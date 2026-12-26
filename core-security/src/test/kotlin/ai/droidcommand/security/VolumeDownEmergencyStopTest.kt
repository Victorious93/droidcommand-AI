package ai.droidcommand.security

import kotlin.test.Test
import kotlin.test.assertEquals

class VolumeDownEmergencyStopTest {
    @Test
    fun `passes through when the switch is off or no run is active`() {
        var now = 1_000L
        val keys = VolumeDownEmergencyStop(windowMs = 800, nowMs = { now })
        assertEquals(VolumeKeyDecision.PASS_THROUGH, keys.onVolumeDown(gestureEnabled = false, runActive = true))
        assertEquals(VolumeKeyDecision.PASS_THROUGH, keys.onVolumeDown(gestureEnabled = true, runActive = false))
        assertEquals(VolumeKeyDecision.PASS_THROUGH, keys.onVolumeDown(gestureEnabled = false, runActive = false))
        // JVM tests prove the decision only. Normal volume on a real phone still needs a physical-device check.
    }

    @Test
    fun `double press inside the window stops and a lone press is consumed`() {
        var now = 1_000L
        val keys = VolumeDownEmergencyStop(windowMs = 800, nowMs = { now })
        assertEquals(VolumeKeyDecision.CONSUME_FIRST, keys.onVolumeDown(true, true))
        now = 1_400L
        assertEquals(VolumeKeyDecision.STOP, keys.onVolumeDown(true, true))
        now = 1_500L
        assertEquals(VolumeKeyDecision.CONSUME_FIRST, keys.onVolumeDown(true, true))
        now = 2_400L
        assertEquals(VolumeKeyDecision.CONSUME_FIRST, keys.onVolumeDown(true, true))
    }

    @Test
    fun `turning the switch off mid-sequence restores pass-through`() {
        var now = 1_000L
        val keys = VolumeDownEmergencyStop(windowMs = 800, nowMs = { now })
        assertEquals(VolumeKeyDecision.CONSUME_FIRST, keys.onVolumeDown(true, true))
        now = 1_100L
        assertEquals(VolumeKeyDecision.PASS_THROUGH, keys.onVolumeDown(false, true))
        now = 1_200L
        assertEquals(VolumeKeyDecision.PASS_THROUGH, keys.onVolumeDown(true, false))
    }
}

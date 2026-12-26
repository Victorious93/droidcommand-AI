package ai.droidcommand.security

/**
 * Opt-in double Volume Down during an active run. Default off (the Advanced switch).
 *
 * When the switch is off, or no run is active, every press is [VolumeKeyDecision.PASS_THROUGH]
 * so ordinary volume behaviour is unchanged. That pass-through still needs a physical-device
 * confirmation; JVM tests only prove the decision, not the Android key pipeline.
 *
 * When the switch is on and a run is active, the first press is consumed (so volume does not
 * change mid-run) and a second press inside [windowMs] is [VolumeKeyDecision.STOP].
 */
enum class VolumeKeyDecision {
    PASS_THROUGH,
    CONSUME_FIRST,
    STOP,
}

class VolumeDownEmergencyStop(
    private val windowMs: Long = WINDOW_MS,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    @Volatile
    private var firstAtMs: Long = 0L

    fun onVolumeDown(gestureEnabled: Boolean, runActive: Boolean): VolumeKeyDecision {
        if (!gestureEnabled || !runActive) {
            firstAtMs = 0L
            return VolumeKeyDecision.PASS_THROUGH
        }
        val now = nowMs()
        val first = firstAtMs
        if (first > 0L && now - first in 1..windowMs) {
            firstAtMs = 0L
            return VolumeKeyDecision.STOP
        }
        firstAtMs = now
        return VolumeKeyDecision.CONSUME_FIRST
    }

    fun reset() {
        firstAtMs = 0L
    }

    companion object {
        const val WINDOW_MS = 800L
    }
}

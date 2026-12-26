package ai.droidcommand.app.supervised

import ai.droidcommand.app.supervised.agent.PhoneAgentHostEntryPoint
import ai.droidcommand.config.AssistantCapabilitySettingsStore
import ai.droidcommand.security.EmergencyStop
import ai.droidcommand.security.KeyCaptureStatus
import ai.droidcommand.security.StopSource
import ai.droidcommand.security.VolumeDownEmergencyStop
import ai.droidcommand.security.VolumeKeyDecision
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import dagger.hilt.android.EntryPointAccessors

/**
 * "DroidCommand screen control" in Android's Settings → Accessibility.
 *
 * Reads on request, ignoring accessibility events. The owner must enable the service in Android
 * settings. Supervised actions need per-step approval except for opt-in, bounded vertical scrolling
 * with the Stop overlay attached. MCP and recording replay always require per-step approval.
 *
 * When it connects (also after a reboot) it asks [PhoneAgentHost] to start or stop the coding-agent
 * endpoint to match the owner's switches; that endpoint is the same gate, with the owner's Allow on
 * every session and step.
 *
 * Key events: [onKeyEvent] returns false (pass-through) unless the opt-in Volume Down emergency-stop
 * switch is on AND a Pilot or phone-control run is active. Ordinary volume outside a run is not
 * consumed here. That pass-through still needs a physical-device confirmation; it has never been
 * observed on a phone in this repo. The on-screen Stop button always works.
 */
class DcaAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        current = this
        runCatching {
            val deps = deps()
            deps.phoneAgentHost().sync()
            refreshKeyCapture(deps.emergencyStop(), deps.capabilitySettings())
            applyKeyFilterFlag(deps.capabilitySettings().load().emergencyStopGestureEnabled)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) return false
        if (event.action != KeyEvent.ACTION_DOWN) return false
        val deps = runCatching { deps() }.getOrNull() ?: return false
        val gestureOn = deps.capabilitySettings().load().emergencyStopGestureEnabled
        val runActive = deps.emergencyStop().hasActiveRun()
        refreshKeyCapture(deps.emergencyStop(), deps.capabilitySettings())
        return when (deps.volumeDownEmergencyStop().onVolumeDown(gestureOn, runActive)) {
            VolumeKeyDecision.PASS_THROUGH -> false
            VolumeKeyDecision.CONSUME_FIRST -> true
            VolumeKeyDecision.STOP -> {
                deps.emergencyStop().stop(StopSource.VOLUME_DOWN)
                true
            }
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (current === this) current = null
        runCatching {
            val deps = deps()
            refreshKeyCapture(deps.emergencyStop(), deps.capabilitySettings())
        }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (current === this) current = null
        super.onDestroy()
    }

    private fun deps(): PhoneAgentHostEntryPoint =
        EntryPointAccessors.fromApplication(applicationContext, PhoneAgentHostEntryPoint::class.java)

    private fun applyKeyFilterFlag(gestureOn: Boolean) {
        val info = serviceInfo ?: return
        info.flags = if (gestureOn) {
            info.flags or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
        } else {
            info.flags and AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS.inv()
        }
        serviceInfo = info
    }

    companion object {
        /** The connected instance while the owner has the service turned on; null otherwise. */
        @Volatile
        var current: DcaAccessibilityService? = null
            private set

        fun refreshKeyCapture(emergencyStop: EmergencyStop, capabilities: AssistantCapabilitySettingsStore) {
            val gestureOn = capabilities.load().emergencyStopGestureEnabled
            emergencyStop.setKeyCapture(
                when {
                    current == null -> KeyCaptureStatus.SERVICE_OFF
                    !gestureOn -> KeyCaptureStatus.GESTURE_OFF
                    else -> KeyCaptureStatus.AVAILABLE
                },
            )
        }

        /** Re-apply the filter flag after the owner toggles the Volume Down switch. */
        fun applyGestureSwitch(enabled: Boolean) {
            current?.applyKeyFilterFlag(enabled)
        }
    }
}

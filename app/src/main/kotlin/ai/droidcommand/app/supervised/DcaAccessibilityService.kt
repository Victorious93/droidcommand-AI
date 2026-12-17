package ai.droidcommand.app.supervised

import ai.droidcommand.app.supervised.agent.PhoneAgentHostEntryPoint
import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import dagger.hilt.android.EntryPointAccessors

/**
 * "DroidCommand screen control" in Android's Settings → Accessibility.
 *
 * This service never acts on its own. It does not react to accessibility events
 * (it asks only for window changes and ignores them), runs no timers and keeps
 * no data. It only lets [AccessibilityPhoneScreenAccess] read the screen and
 * perform one step after the owner taps Approve on a supervised-control card
 * ([ai.droidcommand.screen.supervised.SupervisedRun] is the gate; the
 * Supervised phone control switch must also be on). The owner turns the
 * service on and off in Android's own settings; this app cannot turn it on.
 *
 * When it connects (also after a reboot) it asks [PhoneAgentHost] to start or stop the coding-agent endpoint to match
 * the owner's switches; that endpoint is the same gate, with the owner's Allow on every session and step.
 */
class DcaAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        current = this
        runCatching {
            EntryPointAccessors.fromApplication(applicationContext, PhoneAgentHostEntryPoint::class.java).phoneAgentHost().sync()
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        if (current === this) current = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (current === this) current = null
        super.onDestroy()
    }

    companion object {
        /** The connected instance while the owner has the service turned on; null otherwise. */
        @Volatile
        var current: DcaAccessibilityService? = null
            private set
    }
}

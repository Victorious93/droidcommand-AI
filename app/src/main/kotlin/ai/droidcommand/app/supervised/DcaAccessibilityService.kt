package ai.droidcommand.app.supervised

import ai.droidcommand.app.supervised.agent.PhoneAgentHostEntryPoint
import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import dagger.hilt.android.EntryPointAccessors

/**
 * "DroidCommand screen control" in Android's Settings → Accessibility.
 *
 * Reads on request, ignoring accessibility events. The owner must enable the service in Android
 * settings. Supervised actions need per-step approval except for opt-in, bounded vertical scrolling
 * with the Stop overlay attached. MCP and recording replay always require per-step approval.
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

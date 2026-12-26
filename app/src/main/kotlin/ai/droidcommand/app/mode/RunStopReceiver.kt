package ai.droidcommand.app.mode

import ai.droidcommand.security.EmergencyStop
import ai.droidcommand.security.StopSource
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

/**
 * Notification Stop. Not exported: only this app's immutable PendingIntent can reach it.
 * Routes through the same [EmergencyStop] path as the on-screen, floating, voice and Volume Down stops.
 */
class RunStopReceiver : BroadcastReceiver() {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Deps {
        fun emergencyStop(): EmergencyStop
        fun runStopNotifier(): RunStopNotifier
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_STOP) return
        val deps = EntryPointAccessors.fromApplication(context.applicationContext, Deps::class.java)
        deps.emergencyStop().stop(StopSource.NOTIFICATION)
        deps.runStopNotifier().hide()
    }

    companion object {
        const val ACTION_STOP = "ai.droidcommand.app.RUN_STOP"
        const val EXTRA_SOURCE = "source"
    }
}

package ai.droidcommand.app.triggers

import ai.droidcommand.triggers.TriggerEvent
import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

/**
 * Sees notifications only after the owner grants Notification access in Android
 * settings, and passes them to the trigger engine. While Event triggers is off the
 * engine ignores everything. Notification text is never stored or sent anywhere;
 * it is only matched and, for a read-aloud rule, spoken. The charger receiver
 * lives here because Android no longer delivers power broadcasts to manifest
 * receivers. Never run on a device.
 */
class TriggerListenerService : NotificationListenerService() {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Deps {
        fun triggerRuntime(): TriggerRuntime
    }

    private val runtime: TriggerRuntime by lazy {
        EntryPointAccessors.fromApplication(applicationContext, Deps::class.java).triggerRuntime()
    }

    private var powerRegistered = false

    private val power = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val connected = when (intent.action) {
                Intent.ACTION_POWER_CONNECTED -> true
                Intent.ACTION_POWER_DISCONNECTED -> false
                else -> return
            }
            runCatching { runtime.onEvent(TriggerEvent.Power(connected, System.currentTimeMillis())) }
        }
    }

    override fun onListenerConnected() {
        if (powerRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        // Power broadcasts come from the system, which can reach a not-exported receiver.
        androidx.core.content.ContextCompat.registerReceiver(
            this,
            power,
            filter,
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        powerRegistered = true
    }

    override fun onListenerDisconnected() {
        unregisterPower()
    }

    override fun onDestroy() {
        unregisterPower()
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val n = sbn ?: return
        if (!runtime.enabled()) return
        val extras = n.notification?.extras
        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (
            extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: extras?.getCharSequence(Notification.EXTRA_TEXT)
        )?.toString().orEmpty()
        val ongoing = n.isOngoing || (n.notification?.flags ?: 0) and Notification.FLAG_GROUP_SUMMARY != 0
        runCatching {
            runtime.onEvent(TriggerEvent.NotificationPosted(n.packageName, title, text, ongoing, n.postTime))
        }
    }

    private fun unregisterPower() {
        if (!powerRegistered) return
        runCatching { unregisterReceiver(power) }
        powerRegistered = false
    }
}

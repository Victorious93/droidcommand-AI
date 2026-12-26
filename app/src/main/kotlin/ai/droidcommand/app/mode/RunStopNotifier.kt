package ai.droidcommand.app.mode

import ai.droidcommand.app.MainActivity
import ai.droidcommand.security.StopSource
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

/**
 * Notification Stop during an active Pilot or phone-control run. The body is a fixed label, never
 * screen text. Tapping Stop sends [RunStopReceiver.ACTION_STOP] through this app only
 * ([android:exported] is false).
 *
 * JVM tests use [NoOpRunStopNotifier]. The Android implementation is compiled only; posting has
 * never been observed on a device.
 */
interface RunStopNotifier {
    fun show(label: String)
    fun hide()
}

object NoOpRunStopNotifier : RunStopNotifier {
    override fun show(label: String) = Unit
    override fun hide() = Unit
}

class RecordingRunStopNotifier : RunStopNotifier {
    val shown = mutableListOf<String>()
    var hidden = 0
        private set

    override fun show(label: String) {
        shown += label
    }

    override fun hide() {
        hidden += 1
    }
}

class AndroidRunStopNotifier(private val context: Context) : RunStopNotifier {
    override fun show(label: String) {
        ensureChannel()
        val stop = PendingIntent.getBroadcast(
            context,
            1,
            Intent(context, RunStopReceiver::class.java).setAction(RunStopReceiver.ACTION_STOP)
                .putExtra(RunStopReceiver.EXTRA_SOURCE, StopSource.NOTIFICATION.name),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val open = PendingIntent.getActivity(
            context,
            2,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val text = "$label is running. Tap Stop to cancel it. The on-screen Stop button always works."
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_pause)
            .setContentTitle(label)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS denied — on-screen Stop remains.
        }
    }

    override fun hide() {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Stop a run", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Stop an active Pilot or phone-control run from the notification."
            },
        )
    }

    companion object {
        const val CHANNEL_ID = "run_stop"
        const val NOTIFICATION_ID = 24026
    }
}

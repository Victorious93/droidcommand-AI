package ai.droidcommand.app.localshare

import ai.droidcommand.app.MainActivity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Visible foreground service for the on-phone model server. Only the owner's Advanced switch
 * starts it. Stop in the notification turns sharing off. Not started at boot.
 *
 * Never run on a device.
 */
@AndroidEntryPoint
class LocalShareService : Service() {
    @Inject lateinit var controller: LocalShareController

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            controller.setEnabled(false)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!promoteToForeground("Starting…")) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!controller.shouldRun()) {
            stopSelf()
            return START_NOT_STICKY
        }
        val url = controller.startServing()
        if (url == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        promoteToForeground(url)
        controller.refresh()
        return START_STICKY
    }

    override fun onDestroy() {
        controller.onServiceDestroyed()
        super.onDestroy()
    }

    private fun promoteToForeground(detail: String): Boolean = try {
        val notification = notification(detail)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        true
    } catch (_: Exception) {
        false
    }

    private fun notification(detail: String): Notification {
        ensureChannel(this)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, LocalShareService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("On-phone model is shared")
            .setContentText(detail)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .build()
    }

    companion object {
        const val ACTION_STOP = "ai.droidcommand.action.LOCAL_SHARE_STOP"
        const val CHANNEL_ID = "local_share_model"
        const val NOTIFICATION_ID = 7202

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "On-phone model share", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shown while other apps on this phone may use the loaded on-phone model."
                },
            )
        }
    }
}

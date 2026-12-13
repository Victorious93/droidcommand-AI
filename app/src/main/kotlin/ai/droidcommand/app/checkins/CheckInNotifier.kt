package ai.droidcommand.app.checkins

import ai.droidcommand.app.MainActivity
import ai.droidcommand.checkins.CheckInNote
import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Shows a local notification for one check-in result. The only tap target opens
 * the app to that result. There are no reply, approve, or other action buttons.
 * Never run on a device.
 */
@Singleton
class CheckInNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    fun canNotify(): Boolean {
        val granted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        return granted && NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun show(note: CheckInNote) {
        if (!canNotify()) return
        ensureChannel()
        val open = PendingIntent.getActivity(
            context,
            note.id.hashCode(),
            Intent(context, MainActivity::class.java)
                .setAction(ACTION_OPEN)
                .putExtra(EXTRA_NOTE_ID, note.id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val title = if (note.ok) "Check-in" else "Check-in failed"
        val body = note.text.trim().replace('\n', ' ').take(MAX_BODY)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(title)
            .setContentText(body.ifBlank { note.prompt })
            .setStyle(NotificationCompat.BigTextStyle().bigText(body.ifBlank { note.prompt }))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(notificationId(note.checkInId), notification)
        } catch (_: SecurityException) {
            // Permission revoked between the check and the post.
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Scheduled check-ins", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Shows the result of a scheduled check-in. Opening it only shows that note."
            },
        )
    }

    private fun notificationId(checkInId: String): Int = NOTIFICATION_BASE + (checkInId.hashCode() and 0xFFFF)

    companion object {
        const val CHANNEL_ID = "scheduled_checkins"
        const val ACTION_OPEN = "ai.droidcommand.app.OPEN_CHECK_IN"
        const val EXTRA_NOTE_ID = "check_in_note_id"
        private const val NOTIFICATION_BASE = 31_000
        private const val MAX_BODY = 240
    }
}

package ai.droidcommand.app.automation

import ai.droidcommand.app.MainActivity
import ai.droidcommand.app.shortcuts.QuickAction
import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.io.File

/**
 * Handles Locale/Tasker's FIRE_SETTING as a review request only.
 *
 * The Locale broadcast is not an authenticated command channel and can be
 * spoofed. It MUST NOT execute, approve, start services or grant permissions.
 * Only a subsequent direct UI action can invoke the existing approved runner.
 */
class VictorTaskerPluginReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != VictorTaskerPluginProtocol.ACTION_FIRE) return
        if (!VictorTaskerTaskerSettings.isEnabled(context)) return
        val id = runCatching {
            intent.getBundleExtra(VictorTaskerPluginProtocol.EXTRA_BUNDLE)
                ?.getString(VictorTaskerPluginProtocol.WORKFLOW_ID)
        }.getOrNull() ?: return
        val exists = runCatching {
            VictorTaskerWorkflowRegistry(File(context.filesDir, "automation"))
                .load()
                .any { it.id == id }
        }.getOrDefault(false)
        if (!exists || !VictorTaskerTaskerSettings.requestReview(context, id)) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "VictorTasker review requests", NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open = Intent(context, MainActivity::class.java).apply {
            action = QuickAction.AUTOMATION.intentAction
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pending = PendingIntent.getActivity(
            context,
            0,
            open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_more)
            .setContentTitle("VictorTasker workflow requested")
            .setContentText("Open DroidCommand-AI to review and approve the requested workflow.")
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }

    companion object {
        private const val CHANNEL = "victortasker_review"
        private const val NOTIFICATION_ID = 9342
    }
}

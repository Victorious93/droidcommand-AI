package ai.droidcommand.app.triggers

import ai.droidcommand.app.MainActivity
import ai.droidcommand.quickcommands.QuickActions
import ai.droidcommand.triggers.TriggerRule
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
 * Notifications for event triggers. "Do it" runs one allow-listed quick command;
 * a phone-task offer only opens Phone control with the goal filled in, where the
 * owner still taps Start and approves steps. Never run on a device.
 */
@Singleton
class TriggerNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    fun canNotify(): Boolean {
        val granted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        return granted && NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun offerQuick(rule: TriggerRule, actionId: String) {
        val spec = QuickActions.byId[actionId] ?: return
        val doIt = PendingIntent.getBroadcast(
            context,
            requestCode(rule, 1),
            Intent(context, TriggerActionReceiver::class.java)
                .setAction(TriggerActionReceiver.ACTION_DO_IT)
                .putExtra(TriggerActionReceiver.EXTRA_RULE_ID, rule.id)
                .putExtra(TriggerActionReceiver.EXTRA_ACTION_ID, spec.id)
                .putExtra(TriggerActionReceiver.EXTRA_NOTIFICATION_ID, notificationId(rule)),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        post(
            rule,
            builder(rule, "Trigger: ${rule.name}", "${spec.whatItDoes}?")
                .addAction(0, "Do it", doIt)
                .setContentIntent(openTriggers(rule)),
        )
    }

    fun offerPhoneTask(rule: TriggerRule, goal: String) {
        val open = PendingIntent.getActivity(
            context,
            requestCode(rule, 2),
            Intent(context, MainActivity::class.java)
                .setAction(ACTION_OPEN_TASK)
                .putExtra(EXTRA_GOAL, goal)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        post(rule, builder(rule, "Trigger: ${rule.name}", "Tap to set up: $goal").setContentIntent(open))
    }

    fun ran(rule: TriggerRule, message: String) {
        post(rule, builder(rule, "Trigger: ${rule.name}", message).setContentIntent(openTriggers(rule)).setSilent(true))
    }

    fun cancel(id: Int) {
        NotificationManagerCompat.from(context).cancel(id)
    }

    private fun openTriggers(rule: TriggerRule): PendingIntent = PendingIntent.getActivity(
        context,
        requestCode(rule, 3),
        Intent(context, MainActivity::class.java)
            .setAction(ACTION_OPEN_TRIGGERS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun builder(rule: TriggerRule, title: String, body: String): NotificationCompat.Builder {
        ensureChannel()
        val text = body.replace('\n', ' ').take(MAX_BODY)
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setGroup("trigger-${rule.id}")
    }

    private fun post(rule: TriggerRule, builder: NotificationCompat.Builder) {
        if (!canNotify()) return
        try {
            NotificationManagerCompat.from(context).notify(notificationId(rule), builder.build())
        } catch (_: SecurityException) {
            // Permission revoked between the check and the post.
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Event triggers", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Offers from your event triggers. Nothing here sends, calls, or pays."
            },
        )
    }

    private fun notificationId(rule: TriggerRule): Int = NOTIFICATION_BASE + (rule.id.hashCode() and 0xFFFF)

    private fun requestCode(rule: TriggerRule, kind: Int): Int = (rule.id.hashCode() and 0xFFFFF) * 4 + kind

    companion object {
        const val CHANNEL_ID = "event_triggers"
        const val ACTION_OPEN_TASK = "ai.droidcommand.app.OPEN_TRIGGER_TASK"
        const val ACTION_OPEN_TRIGGERS = "ai.droidcommand.app.OPEN_TRIGGERS"
        const val EXTRA_GOAL = "trigger_goal"
        private const val NOTIFICATION_BASE = 33_000
        private const val MAX_BODY = 240
    }
}

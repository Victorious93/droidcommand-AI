package ai.droidcommand.app.automation

import ai.droidcommand.app.MainActivity
import ai.droidcommand.app.shortcuts.QuickAction
import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.io.File

/**
 * Periodic reminder only. This Worker does not load automation commands, call
 * AutomationRunner, acquire privileges or invoke an execution service.
 */
class VictorTaskerReviewWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val id = inputData.getString(WORKFLOW_ID) ?: return Result.success()
        if (VictorTaskerReviewSchedule.interval(applicationContext, id) == null) return Result.success()

        val registry = VictorTaskerWorkflowRegistry(File(applicationContext.filesDir, "automation"))
        val exists = runCatching { registry.load().any { it.id == id } }.getOrDefault(false)
        if (!exists) {
            // Workflow removed or storage unavailable. Never queue a deleted workflow.
            // A transient storage failure is simply retried at the next interval.
            return Result.success()
        }
        if (!VictorTaskerReviewQueue.enqueue(applicationContext, id)) return Result.success()
        notifyOwner(id)
        return Result.success()
    }

    private fun notifyOwner(workflowId: String) {
        val context = applicationContext
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            // The queued request is still visible through the Automation Center.
            return
        }
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "VictorTasker scheduled reviews", NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open = Intent(context, MainActivity::class.java).apply {
            action = QuickAction.AUTOMATION.intentAction
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pending = PendingIntent.getActivity(
            context,
            workflowId.hashCode(),
            open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notice = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_more)
            .setContentTitle("VictorTasker scheduled review")
            .setContentText("Open DroidCommand-AI to review the scheduled workflow.")
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .build()
        manager.notify(workflowId.hashCode(), notice)
    }

    companion object {
        const val WORKFLOW_ID = "workflow_id"
        private const val CHANNEL = "victortasker_schedule_reviews"
    }
}

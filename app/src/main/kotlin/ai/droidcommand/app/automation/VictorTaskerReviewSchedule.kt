package ai.droidcommand.app.automation

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

/**
 * Owner-chosen periodic REVIEW reminders, never unattended workflow execution.
 * WorkManager timing is approximate; Doze and battery policy may delay a run.
 */
object VictorTaskerReviewSchedule {
    private const val PREFS = "victortasker_review_schedules"
    private const val PREFIX = "interval_"
    const val HOURLY_MINUTES = 60
    const val DAILY_MINUTES = 1440

    fun validId(id: String): Boolean =
        id.length in 1..128 && id.all { it.isLetterOrDigit() || it == '-' }

    fun validInterval(minutes: Int): Boolean = minutes == HOURLY_MINUTES || minutes == DAILY_MINUTES

    fun interval(context: Context, workflowId: String): Int? {
        if (!validId(workflowId)) return null
        val value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(PREFIX + workflowId, 0)
        return value.takeIf(::validInterval)
    }

    /**
     * Android owns the schedule after enqueueUniquePeriodicWork; it survives
     * process death and reboot unless the user removes app data.
     */
    fun set(context: Context, workflowId: String, minutes: Int?) {
        require(validId(workflowId)) { "Invalid workflow ID" }
        require(minutes == null || validInterval(minutes)) { "Unsupported review interval" }
        val name = "victortasker-review-" + workflowId
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val wm = WorkManager.getInstance(context)
        if (minutes == null) {
            check(prefs.edit().remove(PREFIX + workflowId).commit()) { "Cannot disable scheduled review" }
            wm.cancelUniqueWork(name)
            return
        }
        val request = PeriodicWorkRequestBuilder<VictorTaskerReviewWorker>(minutes.toLong(), TimeUnit.MINUTES)
            .setInputData(workDataOf(VictorTaskerReviewWorker.WORKFLOW_ID to workflowId))
            .build()
        // Do not record the schedule before WorkManager has accepted the request.
        wm.enqueueUniquePeriodicWork(name, ExistingPeriodicWorkPolicy.UPDATE, request)
        check(prefs.edit().putInt(PREFIX + workflowId, minutes).commit()) { "Cannot persist scheduled review" }
    }
}

/**
 * Bounded app-private queue shared by periodic workers. A second reminder for
 * the same workflow does not replace the user's already pending request.
 */
object VictorTaskerReviewQueue {
    private const val PREFS = "victortasker_review_queue"
    private const val KEY = "pending_ids"
    private const val MAX_PENDING = 20

    fun normalize(ids: List<String>): List<String> =
        ids.filter(VictorTaskerReviewSchedule::validId).distinct().take(MAX_PENDING)

    fun add(ids: List<String>, workflowId: String): List<String> {
        val current = normalize(ids)
        if (!VictorTaskerReviewSchedule.validId(workflowId) || workflowId in current || current.size >= MAX_PENDING) {
            return current
        }
        return current + workflowId
    }

    @Synchronized
    fun pending(context: Context): List<String> =
        normalize(read(context))

    @Synchronized
    fun enqueue(context: Context, workflowId: String): Boolean {
        val current = pending(context)
        val next = add(current, workflowId)
        if (next == current) return false
        return write(context, next)
    }

    @Synchronized
    fun dismiss(context: Context, workflowId: String) {
        write(context, pending(context).filterNot { it == workflowId })
    }

    private fun read(context: Context): List<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, "").orEmpty().split('\n').filter { it.isNotBlank() }

    private fun write(context: Context, ids: List<String>): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, normalize(ids).joinToString("\n")).commit()
}

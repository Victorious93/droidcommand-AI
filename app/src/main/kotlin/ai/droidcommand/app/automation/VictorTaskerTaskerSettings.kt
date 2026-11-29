package ai.droidcommand.app.automation

import android.content.Context

/**
 * External Tasker requests are disabled by default. They can only request a
 * review; they never invoke an executor from a broadcast receiver.
 */
object VictorTaskerTaskerSettings {
    private const val PREFS = "victortasker_tasker"
    private const val ENABLED = "external_requests_enabled"
    private const val PENDING_ID = "pending_workflow_id"
    private const val LAST_REQUEST_MS = "last_request_at"

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(ENABLED, enabled)
            .apply()
    }

    fun pendingRequest(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(PENDING_ID, null)

    fun clearPending(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(PENDING_ID).apply()
    }

    /**
     * Limit unauthenticated external broadcast spam. Do not use the external
     * sender as an authorization signal; the user still runs the workflow.
     */
    @Synchronized
    fun requestReview(context: Context, workflowId: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (!isEnabled(context)) return false
        if (workflowId.length !in 1..128 || workflowId.any { !it.isLetterOrDigit() && it != '-' }) return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val last = prefs.getLong(LAST_REQUEST_MS, 0L)
        if (last > 0 && nowMs >= last && nowMs - last < 30_000L) return false
        return prefs.edit().putLong(LAST_REQUEST_MS, nowMs).putString(PENDING_ID, workflowId).commit()
    }
}

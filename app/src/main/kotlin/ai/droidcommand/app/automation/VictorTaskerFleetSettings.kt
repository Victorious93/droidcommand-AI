package ai.droidcommand.app.automation

import android.content.Context

/** Owner switches for the VictorLinux workflow route. Off by default; no workflow is offered by default. */
object VictorTaskerFleetSettings {
    private const val PREFS = "victortasker_fleet"
    private const val ENABLED = "victorlinux_requests_enabled"
    private const val OFFERED = "offered_workflow_ids"

    fun load(context: Context): VictorTaskerFleetDispatch.Settings {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return VictorTaskerFleetDispatch.Settings(
            enabled = prefs.getBoolean(ENABLED, false),
            offeredWorkflowIds = prefs.getStringSet(OFFERED, emptySet()).orEmpty().toSet(),
        )
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(ENABLED, enabled).apply()
    }

    fun setOffered(context: Context, workflowId: String, offered: Boolean) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val current = prefs.getStringSet(OFFERED, emptySet()).orEmpty().toMutableSet()
        if (offered) current += workflowId else current -= workflowId
        prefs.edit().putStringSet(OFFERED, current).apply()
    }

    fun withdraw(context: Context, workflowIds: Collection<String>) {
        if (workflowIds.isEmpty()) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val current = prefs.getStringSet(OFFERED, emptySet()).orEmpty().toMutableSet()
        current -= workflowIds.toSet()
        prefs.edit().putStringSet(OFFERED, current).apply()
    }
}

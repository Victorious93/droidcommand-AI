package ai.droidcommand.app.triggers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

/**
 * The "Do it" button on a trigger notification. Not exported: only this app's
 * own immutable PendingIntent can reach it. The rule must still exist, still be
 * unpaused, still name this action, and the master switch must still be on.
 */
class TriggerActionReceiver : BroadcastReceiver() {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Deps {
        fun triggerRuntime(): TriggerRuntime
        fun triggerNotifier(): TriggerNotifier
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_DO_IT) return
        val deps = EntryPointAccessors.fromApplication(context.applicationContext, Deps::class.java)
        val notificationId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, 0)
        if (notificationId != 0) deps.triggerNotifier().cancel(notificationId)
        val ruleId = intent.getStringExtra(EXTRA_RULE_ID).orEmpty()
        val actionId = intent.getStringExtra(EXTRA_ACTION_ID).orEmpty()
        val runtime = deps.triggerRuntime()
        val rule = runtime.findRule(ruleId) ?: return
        val action = rule.action as? ai.droidcommand.triggers.TriggerAction.QuickCommand ?: return
        if (rule.paused || action.actionId != actionId) return
        val pending = goAsync()
        Thread {
            try {
                runtime.runQuick(rule, actionId, tapped = true)
            } finally {
                pending.finish()
            }
        }.start()
    }

    companion object {
        const val ACTION_DO_IT = "ai.droidcommand.app.TRIGGER_DO_IT"
        const val EXTRA_RULE_ID = "rule_id"
        const val EXTRA_ACTION_ID = "action_id"
        const val EXTRA_NOTIFICATION_ID = "notification_id"
    }
}

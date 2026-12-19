package ai.droidcommand.app.triggers

import ai.droidcommand.app.quickcommands.AndroidQuickActionRunner
import ai.droidcommand.config.AssistantCapabilitySettingsStore
import ai.droidcommand.quickcommands.QuickActions
import ai.droidcommand.quickcommands.QuickMatch
import ai.droidcommand.quickcommands.QuickMatchSource
import ai.droidcommand.security.AuditEvent
import ai.droidcommand.security.AuditEventType
import ai.droidcommand.security.JsonFileAuditLog
import ai.droidcommand.triggers.FileTriggerStore
import ai.droidcommand.triggers.TriggerEngine
import ai.droidcommand.triggers.TriggerEvent
import ai.droidcommand.triggers.TriggerOutcome
import ai.droidcommand.triggers.TriggerRule
import ai.droidcommand.triggers.TriggerValidator
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.speech.tts.TextToSpeech
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * App side of event triggers: persistence, the audit trail, and turning each
 * [TriggerOutcome] into a quick command, a spoken line, or a notification.
 * Only a background-safe HARMLESS quick command ever runs without a tap.
 * Never run on a device.
 */
@Singleton
class TriggerRuntime @Inject constructor(
    @ApplicationContext private val context: Context,
    private val capabilities: AssistantCapabilitySettingsStore,
    private val auditLog: JsonFileAuditLog,
    private val runner: AndroidQuickActionRunner,
    private val notifier: TriggerNotifier,
) {
    val engine = TriggerEngine(
        store = FileTriggerStore(context.filesDir.toPath().resolve("event-triggers.txt")),
        enabled = { enabled() },
    )

    @Volatile private var tts: TextToSpeech? = null

    fun enabled(): Boolean = capabilities.load().eventTriggersEnabled

    fun hasNotificationAccess(): Boolean {
        val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
        val me = ComponentName(context, TriggerListenerService::class.java)
        return flat.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    fun onEvent(event: TriggerEvent) {
        for (outcome in engine.onEvent(event)) handle(outcome)
    }

    fun applyMaster(on: Boolean) {
        engine.applyMaster(on)
        if (!on) stopSpeaking()
    }

    private fun handle(outcome: TriggerOutcome) {
        val rule = outcome.rule
        when (outcome) {
            is TriggerOutcome.RunQuick -> {
                // Belt and braces: the engine already checked this.
                if (!TriggerValidator.canRunWithoutAsking(outcome.actionId)) {
                    notifier.offerQuick(rule, outcome.actionId)
                    return
                }
                runQuick(rule, outcome.actionId, tapped = false)
            }
            is TriggerOutcome.OfferQuick -> notifier.offerQuick(rule, outcome.actionId)
            is TriggerOutcome.Speak -> speak(rule, outcome.text)
            is TriggerOutcome.OfferPhoneTask -> notifier.offerPhoneTask(rule, outcome.goal)
        }
    }

    /** From the "Do it" button, or a background-safe auto run. Re-checks the master switch. */
    fun runQuick(rule: TriggerRule, actionId: String, tapped: Boolean) {
        if (!enabled()) return
        val spec = QuickActions.byId[actionId] ?: return
        val subject = "event_trigger:${rule.id}:${spec.id}"
        val how = if (tapped) "owner tapped Do it" else "run without asking (harmless)"
        if (!auditLog.record(AuditEvent(AuditEventType.APPROVAL_APPROVED, subject, how))) {
            engine.report(rule, "failed", "The activity log is full, so ${spec.label} did not run.")
            return
        }
        val result = runCatching {
            runner.run(QuickMatch(spec, source = QuickMatchSource.RULES, phrase = "trigger: ${rule.name}"))
        }.getOrElse { ai.droidcommand.quickcommands.QuickRunResult(false, "Could not run ${spec.label}.") }
        auditLog.record(
            AuditEvent(if (result.ok) AuditEventType.ACCESS_GRANTED else AuditEventType.ACCESS_DENIED, subject, result.message),
        )
        engine.report(rule, if (result.ok) "ran" else "failed", result.message)
        if (!tapped) notifier.ran(rule, result.message)
    }

    fun findRule(id: String): TriggerRule? = engine.list().firstOrNull { it.id == id }

    private fun speak(rule: TriggerRule, text: String) {
        auditLog.record(AuditEvent(AuditEventType.ACCESS_GRANTED, "event_trigger:${rule.id}:speak", "read a notification aloud"))
        val existing = tts
        if (existing != null) {
            existing.speak(text, TextToSpeech.QUEUE_ADD, null, "trigger-${rule.id}")
            return
        }
        tts = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.speak(text, TextToSpeech.QUEUE_ADD, null, "trigger-${rule.id}")
            } else {
                engine.report(rule, "failed", "Text-to-speech is not available.")
            }
        }
    }

    private fun stopSpeaking() {
        tts?.stop()
        tts?.shutdown()
        tts = null
    }
}

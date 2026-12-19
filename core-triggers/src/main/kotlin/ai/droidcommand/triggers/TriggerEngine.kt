package ai.droidcommand.triggers

import ai.droidcommand.quickcommands.ExcludedQuickLaunch
import ai.droidcommand.quickcommands.QuickActions

/**
 * Owns trigger CRUD and turns one [TriggerEvent] into zero or more
 * [TriggerOutcome]s. Pure JVM: the app does the Android side.
 *
 * Guards, in order: master switch off → nothing; this app's own notifications,
 * excluded apps and ongoing notifications → ignored; paused rules skipped; each
 * rule has a cooldown and a daily cap; all rules share an hourly cap; one event
 * fires at most [TriggerLimits.MAX_RULES_PER_EVENT] rules. Rate counters live in
 * memory, so a process restart resets them (the caps only get stricter in practice
 * because Android rarely kills a bound notification listener).
 */
class TriggerEngine(
    private val store: TriggerStore,
    private val enabled: () -> Boolean,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private val firedAt = HashMap<String, ArrayDeque<Long>>()
    private val globalFired = ArrayDeque<Long>()
    private val history = ArrayDeque<TriggerFiring>()

    fun list(): List<TriggerRule> = store.list()

    fun history(): List<TriggerFiring> = synchronized(lock) { history.toList().asReversed() }

    fun create(name: String, condition: TriggerCondition, action: TriggerAction): TriggerDraft {
        val draft = TriggerValidator.create(name, condition, action, store.list().size, clock())
        if (draft is TriggerDraft.Ok) store.save(draft.rule)
        return draft
    }

    fun pause(id: String, paused: Boolean): Boolean {
        val rule = store.get(id) ?: return false
        store.save(rule.copy(paused = paused))
        return true
    }

    fun delete(id: String): Boolean {
        synchronized(lock) { firedAt.remove(id) }
        return store.delete(id)
    }

    /** Master switch turned off: forget rate state and history. Rules stay saved but inert. */
    fun applyMaster(on: Boolean) {
        if (on) return
        synchronized(lock) {
            firedAt.clear()
            globalFired.clear()
            history.clear()
        }
    }

    fun onEvent(event: TriggerEvent): List<TriggerOutcome> {
        if (!enabled()) return emptyList()
        if (event is TriggerEvent.NotificationPosted && ignored(event)) return emptyList()
        val candidates = store.list().filter { !it.paused && matches(it.condition, event) }
        if (candidates.isEmpty()) return emptyList()
        val now = clock()
        val out = mutableListOf<TriggerOutcome>()
        synchronized(lock) {
            prune(globalFired, now - HOUR_MS)
            for (rule in candidates) {
                val times = firedAt.getOrPut(rule.id) { ArrayDeque() }
                prune(times, now - DAY_MS)
                val last = times.lastOrNull()
                when {
                    out.size >= TriggerLimits.MAX_RULES_PER_EVENT ->
                        note(rule, now, "skipped", "Too many triggers matched one event.")
                    last != null && now - last < TriggerLimits.COOLDOWN_MS ->
                        note(rule, now, "skipped", "Fired less than a minute ago.")
                    times.size >= TriggerLimits.MAX_FIRINGS_PER_RULE_PER_DAY ->
                        note(rule, now, "skipped", "Hit ${TriggerLimits.MAX_FIRINGS_PER_RULE_PER_DAY} firings today.")
                    globalFired.size >= TriggerLimits.MAX_FIRINGS_PER_HOUR ->
                        note(rule, now, "skipped", "All triggers hit ${TriggerLimits.MAX_FIRINGS_PER_HOUR} firings this hour.")
                    else -> {
                        val outcome = outcomeFor(rule, event)
                        if (outcome != null) {
                            times.addLast(now)
                            globalFired.addLast(now)
                            note(rule, now, label(outcome), describe(outcome))
                            out += outcome
                        }
                    }
                }
            }
        }
        return out
    }

    /** The app reports how an outcome went (ran, failed, dismissed) for the on-screen history. */
    fun report(rule: TriggerRule, outcome: String, detail: String) {
        synchronized(lock) { note(rule, clock(), outcome, detail) }
    }

    private fun ignored(event: TriggerEvent.NotificationPosted): Boolean =
        event.ongoing ||
            event.packageName.equals(TriggerValidator.OWN_PACKAGE, ignoreCase = true) ||
            ExcludedQuickLaunch.isExcludedPackage(event.packageName)

    private fun matches(condition: TriggerCondition, event: TriggerEvent): Boolean = when (condition) {
        is TriggerCondition.NotificationFrom ->
            event is TriggerEvent.NotificationPosted &&
                event.packageName.equals(condition.packageName, ignoreCase = true) &&
                (
                    condition.contains.isBlank() ||
                        event.title.contains(condition.contains, ignoreCase = true) ||
                        event.text.contains(condition.contains, ignoreCase = true)
                )
        is TriggerCondition.PowerChange -> event is TriggerEvent.Power && event.connected == condition.connected
    }

    private fun outcomeFor(rule: TriggerRule, event: TriggerEvent): TriggerOutcome? = when (val a = rule.action) {
        is TriggerAction.QuickCommand -> {
            val spec = QuickActions.byId[a.actionId]
            when {
                spec == null -> null
                a.runWithoutAsking && TriggerValidator.canRunWithoutAsking(spec.id) -> TriggerOutcome.RunQuick(rule, spec.id)
                else -> TriggerOutcome.OfferQuick(rule, spec.id)
            }
        }
        TriggerAction.SpeakNotification -> (event as? TriggerEvent.NotificationPosted)?.let {
            val spoken = listOf(it.title.trim(), it.text.trim()).filter { s -> s.isNotEmpty() }
                .joinToString(". ")
                .replace('\n', ' ')
                .take(TriggerLimits.MAX_SPOKEN_CHARS)
            if (spoken.isBlank()) null else TriggerOutcome.Speak(rule, spoken)
        }
        is TriggerAction.OfferPhoneTask -> TriggerOutcome.OfferPhoneTask(rule, a.goal)
    }

    private fun label(outcome: TriggerOutcome): String = when (outcome) {
        is TriggerOutcome.RunQuick -> "ran"
        is TriggerOutcome.OfferQuick -> "offered"
        is TriggerOutcome.Speak -> "spoke"
        is TriggerOutcome.OfferPhoneTask -> "offered"
    }

    // Never copy notification text into history; only the rule and the action.
    private fun describe(outcome: TriggerOutcome): String = when (outcome) {
        is TriggerOutcome.RunQuick -> "Ran ${QuickActions.byId[outcome.actionId]?.label ?: outcome.actionId} without asking."
        is TriggerOutcome.OfferQuick -> "Asked before ${QuickActions.byId[outcome.actionId]?.label ?: outcome.actionId}."
        is TriggerOutcome.Speak -> "Read the notification aloud."
        is TriggerOutcome.OfferPhoneTask -> "Offered the phone task."
    }

    private fun note(rule: TriggerRule, at: Long, outcome: String, detail: String) {
        if (history.size >= TriggerLimits.MAX_HISTORY) history.removeFirst()
        history.addLast(TriggerFiring(rule.id, rule.name, at, outcome, detail.take(200)))
    }

    private fun prune(times: ArrayDeque<Long>, before: Long) {
        while (times.isNotEmpty() && times.first() <= before) times.removeFirst()
    }

    private companion object {
        const val HOUR_MS = 3_600_000L
        const val DAY_MS = 86_400_000L
    }
}

package ai.droidcommand.app.triggers

import ai.droidcommand.triggers.TriggerLimits
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One-shot navigation from a trigger notification tap. Goal opens Phone control pre-filled; nothing starts. */
object TriggerNavInbox {
    sealed class Target {
        data object Triggers : Target()
        data class PhoneTask(val goal: String) : Target()
    }

    private val pending = MutableStateFlow<Target?>(null)
    val state: StateFlow<Target?> = pending.asStateFlow()

    private val pendingGoal = MutableStateFlow<String?>(null)

    fun offerTriggers() {
        pending.value = Target.Triggers
    }

    fun offerGoal(goal: String) {
        val clean = goal.trim().take(TriggerLimits.MAX_GOAL_CHARS)
        if (clean.isEmpty()) return
        pendingGoal.value = clean
        pending.value = Target.PhoneTask(clean)
    }

    fun consume(): Target? {
        val value = pending.value
        pending.value = null
        return value
    }

    /** Phone control reads this once to pre-fill its goal box. */
    fun consumeGoal(): String? {
        val value = pendingGoal.value
        pendingGoal.value = null
        return value
    }
}

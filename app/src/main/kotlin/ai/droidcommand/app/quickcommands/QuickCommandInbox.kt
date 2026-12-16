package ai.droidcommand.app.quickcommands

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Hands a Quick Settings tile tap to Chat, once. */
object QuickCommandInbox {
    const val EXTRA = "ai.droidcommand.app.extra.FOCUS_QUICK_COMMAND"

    private val pending = MutableStateFlow(false)
    val state: StateFlow<Boolean> = pending.asStateFlow()

    fun offer(focus: Boolean) {
        if (focus) pending.value = true
    }

    fun consume(): Boolean {
        val value = pending.value
        pending.value = false
        return value
    }
}

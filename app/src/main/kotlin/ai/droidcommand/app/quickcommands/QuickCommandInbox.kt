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

/** Hands one spoken quick command from the voice fast path to the quick-command card, once. Nothing runs from here. */
object QuickVoiceInbox {
    private val pending = MutableStateFlow<ai.droidcommand.quickcommands.QuickMatch?>(null)
    val state: StateFlow<ai.droidcommand.quickcommands.QuickMatch?> = pending.asStateFlow()

    fun offer(match: ai.droidcommand.quickcommands.QuickMatch) {
        pending.value = match
    }

    fun consume(): ai.droidcommand.quickcommands.QuickMatch? {
        val value = pending.value
        pending.value = null
        return value
    }
}

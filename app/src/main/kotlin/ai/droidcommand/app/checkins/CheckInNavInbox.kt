package ai.droidcommand.app.checkins

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One-shot navigation to a check-in result from a notification tap. */
object CheckInNavInbox {
    private val pending = MutableStateFlow<String?>(null)
    val state: StateFlow<String?> = pending.asStateFlow()

    fun offer(noteId: String) {
        val id = noteId.trim()
        if (id.isNotEmpty()) pending.value = id
    }

    fun consume(): String? {
        val value = pending.value
        pending.value = null
        return value
    }
}

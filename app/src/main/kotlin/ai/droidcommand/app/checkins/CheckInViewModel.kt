package ai.droidcommand.app.checkins

import ai.droidcommand.checkins.CheckIn
import ai.droidcommand.checkins.CheckInDraft
import ai.droidcommand.checkins.CheckInLimits
import ai.droidcommand.checkins.CheckInNote
import ai.droidcommand.checkins.CheckInSchedule
import ai.droidcommand.config.AssistantCapabilitySettingsStore
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject

data class CheckInUi(
    val enabled: Boolean = false,
    val items: List<CheckIn> = emptyList(),
    val history: List<CheckInNote> = emptyList(),
    val selectedNoteId: String? = null,
    val error: String? = null,
    val notice: String? = null,
    val pendingDeleteId: String? = null,
)

@HiltViewModel
class CheckInViewModel @Inject constructor(
    private val runtime: CheckInRuntime,
    private val capabilities: AssistantCapabilitySettingsStore,
) : ViewModel() {
    private val mutable = MutableStateFlow(CheckInUi())
    val state: StateFlow<CheckInUi> = mutable.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        val enabled = capabilities.load().scheduledCheckInsEnabled
        mutable.update {
            it.copy(
                enabled = enabled,
                items = runtime.coordinator.list(),
                history = runtime.coordinator.history(),
                error = null,
            )
        }
    }

    fun create(prompt: String, schedule: CheckInSchedule): Boolean {
        return when (val draft = runtime.coordinator.create(prompt, schedule)) {
            is CheckInDraft.Ok -> {
                refresh()
                true
            }
            is CheckInDraft.Invalid -> {
                mutable.update { it.copy(error = draft.message) }
                false
            }
        }
    }

    fun update(id: String, prompt: String, schedule: CheckInSchedule, paused: Boolean): Boolean {
        return when (val draft = runtime.coordinator.update(id, prompt, schedule, paused)) {
            is CheckInDraft.Ok -> {
                refresh()
                true
            }
            is CheckInDraft.Invalid -> {
                mutable.update { it.copy(error = draft.message) }
                false
            }
        }
    }

    fun pause(id: String, paused: Boolean) {
        runtime.coordinator.pause(id, paused)
        refresh()
    }

    fun askDelete(id: String) = mutable.update { it.copy(pendingDeleteId = id) }

    fun cancelDelete() = mutable.update { it.copy(pendingDeleteId = null) }

    fun confirmDelete() {
        val id = mutable.value.pendingDeleteId ?: return
        runtime.coordinator.delete(id)
        mutable.update { it.copy(pendingDeleteId = null) }
        refresh()
    }

    fun openNote(id: String) = mutable.update { it.copy(selectedNoteId = id) }

    fun closeNote() = mutable.update { it.copy(selectedNoteId = null) }

    fun selectedNote(): CheckInNote? = mutable.value.selectedNoteId?.let { runtime.coordinator.note(it) }

    fun atCap(): Boolean = mutable.value.items.size >= CheckInLimits.MAX_CHECK_INS
}

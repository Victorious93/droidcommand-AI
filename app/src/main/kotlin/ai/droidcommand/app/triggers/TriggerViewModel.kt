package ai.droidcommand.app.triggers

import ai.droidcommand.triggers.TriggerAction
import ai.droidcommand.triggers.TriggerCondition
import ai.droidcommand.triggers.TriggerDraft
import ai.droidcommand.triggers.TriggerFiring
import ai.droidcommand.triggers.TriggerLimits
import ai.droidcommand.triggers.TriggerRule
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject

data class TriggerUi(
    val enabled: Boolean = false,
    val hasAccess: Boolean = false,
    val canNotify: Boolean = false,
    val items: List<TriggerRule> = emptyList(),
    val history: List<TriggerFiring> = emptyList(),
    val error: String? = null,
    val pendingDeleteId: String? = null,
)

@HiltViewModel
class TriggerViewModel @Inject constructor(
    private val runtime: TriggerRuntime,
    private val notifier: TriggerNotifier,
) : ViewModel() {
    private val mutable = MutableStateFlow(TriggerUi())
    val state: StateFlow<TriggerUi> = mutable.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        mutable.update {
            it.copy(
                enabled = runtime.enabled(),
                hasAccess = runCatching { runtime.hasNotificationAccess() }.getOrDefault(false),
                canNotify = notifier.canNotify(),
                items = runtime.engine.list(),
                history = runtime.engine.history(),
            )
        }
    }

    fun create(name: String, condition: TriggerCondition, action: TriggerAction): Boolean =
        when (val draft = runtime.engine.create(name, condition, action)) {
            is TriggerDraft.Ok -> {
                mutable.update { it.copy(error = null) }
                refresh()
                true
            }
            is TriggerDraft.Invalid -> {
                mutable.update { it.copy(error = draft.message) }
                false
            }
        }

    fun pause(id: String, paused: Boolean) {
        runtime.engine.pause(id, paused)
        refresh()
    }

    fun askDelete(id: String) = mutable.update { it.copy(pendingDeleteId = id) }

    fun cancelDelete() = mutable.update { it.copy(pendingDeleteId = null) }

    fun confirmDelete() {
        val id = mutable.value.pendingDeleteId ?: return
        runtime.engine.delete(id)
        mutable.update { it.copy(pendingDeleteId = null) }
        refresh()
    }

    fun clearError() = mutable.update { it.copy(error = null) }

    fun atCap(): Boolean = mutable.value.items.size >= TriggerLimits.MAX_RULES
}

package ai.droidcommand.app.quickcommands

import ai.droidcommand.quickcommands.QuickDecision
import ai.droidcommand.quickcommands.QuickInterpret
import ai.droidcommand.quickcommands.QuickMatch
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class QuickCommandUiState(
    val enabled: Boolean = false,
    val draft: String = "",
    val busy: Boolean = false,
    val notice: String? = null,
    val pending: QuickMatch? = null,
    val showSkipOption: Boolean = false,
    val skipChecked: Boolean = false,
)

@HiltViewModel
class QuickCommandViewModel @Inject constructor(
    private val runtime: QuickCommandRuntime,
) : ViewModel() {
    private val mutable = MutableStateFlow(QuickCommandUiState(enabled = runtime.enabled()))
    val state: StateFlow<QuickCommandUiState> = mutable.asStateFlow()

    fun refresh() {
        mutable.update { it.copy(enabled = runtime.enabled()) }
    }

    fun onDraftChange(value: String) {
        mutable.update { it.copy(draft = value.take(200)) }
    }

    fun setSkipChecked(checked: Boolean) {
        mutable.update { it.copy(skipChecked = checked) }
    }

    fun focusFromTile() {
        refresh()
        mutable.update {
            it.copy(notice = "Type a short command below. Nothing runs until you tap Do it.")
        }
    }

    fun submit() {
        val phrase = mutable.value.draft.trim()
        if (phrase.isEmpty() || mutable.value.busy) return
        viewModelScope.launch(Dispatchers.Default) {
            mutable.update { it.copy(busy = true, notice = null, pending = null, skipChecked = false) }
            val (interpreted, decision) = runtime.engine.submit(phrase)
            when (interpreted) {
                is QuickInterpret.Disabled ->
                    mutable.update { it.copy(busy = false, enabled = false, notice = interpreted.reason) }
                is QuickInterpret.NoMatch ->
                    mutable.update { it.copy(busy = false, enabled = true, notice = interpreted.reason) }
                is QuickInterpret.Matched -> when (decision) {
                    is QuickDecision.NeedsConfirm ->
                        mutable.update {
                            it.copy(
                                busy = false,
                                enabled = true,
                                pending = decision.match,
                                showSkipOption = decision.showSkipOption,
                                notice = decision.match.confirmText(),
                            )
                        }
                    is QuickDecision.ReadyToRun -> finishRun(decision)
                    is QuickDecision.Denied, null ->
                        mutable.update { it.copy(busy = false, notice = "That command was not run.") }
                }
            }
        }
    }

    /** From the voice fast path: show the usual card for [match]. The owner still taps Do it. */
    fun showFromVoice(match: QuickMatch) {
        mutable.update {
            it.copy(
                busy = false,
                enabled = runtime.enabled(),
                pending = match,
                showSkipOption = match.action.allowsSkip,
                skipChecked = false,
                notice = match.confirmText(),
            )
        }
    }

    fun confirm() {
        val match = mutable.value.pending ?: return
        val skip = mutable.value.skipChecked
        viewModelScope.launch(Dispatchers.Default) {
            mutable.update { it.copy(busy = true) }
            val decision = runtime.engine.approve(match, skipThisHarmless = skip)
            if (decision is QuickDecision.ReadyToRun) {
                finishRun(decision)
            } else {
                mutable.update { it.copy(busy = false, pending = null, notice = "That command was not run.") }
            }
        }
    }

    fun onCameraDenied() {
        mutable.update {
            it.copy(busy = false, notice = "Allow camera access to use the flashlight.")
        }
    }

    fun deny() {
        val match = mutable.value.pending ?: return
        viewModelScope.launch(Dispatchers.Default) {
            runtime.engine.deny(match)
            mutable.update {
                it.copy(busy = false, pending = null, skipChecked = false, notice = "Not run.")
            }
        }
    }

    private fun finishRun(decision: QuickDecision.ReadyToRun) {
        val result = runtime.engine.run(decision)
        mutable.update {
            it.copy(
                busy = false,
                pending = null,
                skipChecked = false,
                draft = if (result.ok) "" else it.draft,
                notice = result.message,
            )
        }
    }
}

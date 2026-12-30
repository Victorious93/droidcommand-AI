package ai.droidcommand.app.ui.models

import ai.droidcommand.app.fleetworker.FleetWorkerController
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

/** Demo commands require an explicit confirmation for the last checked pairing. */
@HiltViewModel
class NightSchoolViewModel @Inject constructor(private val controller: FleetWorkerController) : ViewModel() {
    private val _state = MutableStateFlow(NightSchoolUi())
    val state: StateFlow<NightSchoolUi> = _state.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) { _state.update { it.copy(view = controller.trainingStatusView) } }
    }

    private var pending: Pair<String, String>? = null

    fun confirm(target: NightSchoolUi) {
        if (!target.canControl || target != _state.value) return
        val pairing = target.view.pairing ?: return
        val id = target.activeId ?: pending?.takeIf { it.first == pairing && it.second != target.view.receipt?.runId }?.second
            ?: ("synthetic-demo" + UUID.randomUUID().toString().replace("-", "").take(28))
        if (target.activeId == null) pending = pairing to id
        _state.value = target.copy(checking = true)
        viewModelScope.launch {
            val next = runCatching {
                kotlinx.coroutines.withContext(Dispatchers.IO) { controller.trainingDemo(pairing, id, target.activeId != null) }
            }.getOrNull()
            if (next != null) pending = null
            _state.value = if (next == null) target.copy(uncertain = true) else NightSchoolUi(next)
        }
    }

    fun check() {
        if (_state.value.checking) return
        _state.update { it.copy(checking = true, uncertain = false) }
        viewModelScope.launch(Dispatchers.IO) {
            val v = runCatching { controller.checkTrainingStatus() }.getOrElse { controller.trainingStatusView.copy(connectionLost = true) }
            _state.update { it.copy(view = v, checking = false) }
        }
    }
}

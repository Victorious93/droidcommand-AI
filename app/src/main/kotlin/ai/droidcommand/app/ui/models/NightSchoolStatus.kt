package ai.droidcommand.app.ui.models

import ai.droidcommand.app.fleetworker.FleetWorkerController
import ai.droidcommand.fleet.worker.TrainingStatusTracker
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

/**
 * Read-only Night School status from the paired PC. One request per tap of Check; it never starts, cancels or selects a
 * training run and sends nothing but the phone's own fleet credential. Not run on a device.
 */
@HiltViewModel
class NightSchoolViewModel @Inject constructor(private val controller: FleetWorkerController) : ViewModel() {
    private val _state = MutableStateFlow(NightSchoolUi())
    val state: StateFlow<NightSchoolUi> = _state.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) { _state.update { it.copy(view = controller.trainingStatusView) } }
    }

    fun check() {
        if (_state.value.checking) return
        _state.update { it.copy(checking = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val v = runCatching { controller.checkTrainingStatus() }.getOrElse { controller.trainingStatusView }
            _state.update { it.copy(view = v, checking = false) }
        }
    }
}

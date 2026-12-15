package ai.droidcommand.app.localshare

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

@HiltViewModel
class LocalShareViewModel @Inject constructor(
    private val controller: LocalShareController,
) : ViewModel() {
    val state: StateFlow<LocalShareUiState> = controller.state

    fun confirmEnable() = controller.setEnabled(true)

    fun disable() = controller.setEnabled(false)

    fun setPort(port: Int) = controller.setPort(port)

    fun createToken(appName: String) = controller.createToken(appName)

    fun clearLastCreated() = controller.clearLastCreated()

    fun revokeToken(id: String) = controller.revokeToken(id)

    fun refresh() = controller.refresh()
}

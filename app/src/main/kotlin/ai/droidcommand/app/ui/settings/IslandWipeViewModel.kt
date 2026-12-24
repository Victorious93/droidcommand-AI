package ai.droidcommand.app.ui.settings

import ai.droidcommand.app.fleetworker.IslandWipeLog
import ai.droidcommand.fleet.messenger.ExternalNodeCatalog
import ai.droidcommand.fleet.messenger.FleetMessengerController
import ai.droidcommand.fleet.messenger.IslandWipeLogEntry
import ai.droidcommand.fleet.messenger.IslandWipeState
import ai.droidcommand.fleet.messenger.IslandWipeTimer
import ai.droidcommand.fleet.messenger.LiveCallResult
import ai.droidcommand.fleet.messenger.MutablePairedNodeStore
import ai.droidcommand.fleet.messenger.PackageIdentityResolver
import ai.droidcommand.fleet.messenger.PairedNodeGateway
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import javax.inject.Inject

data class IslandWipeUi(
    val state: IslandWipeState? = null,
    val hoursText: String = IslandWipeTimer.DEFAULT_HOURS.toString(),
    val busy: Boolean = false,
    val note: String? = null,
    val log: List<IslandWipeLogEntry> = emptyList(),
)

/**
 * DroidCommand as the control panel for VictorLaunch's Island inactivity wipe. It only reads and asks; VictorLaunch
 * counts down, erases, and shows its own Allow screen for every change. The log of requests stays on this phone.
 */
@HiltViewModel
class IslandWipeViewModel @Inject constructor(
    @ApplicationContext context: Context,
    store: MutablePairedNodeStore,
    resolver: PackageIdentityResolver,
    gateway: PairedNodeGateway,
) : ViewModel() {
    private val controller = FleetMessengerController(store, resolver, gateway)
    private val wipeLog = IslandWipeLog(context)

    private val mutable = MutableStateFlow(IslandWipeUi(log = wipeLog.load()))
    val state: StateFlow<IslandWipeUi> = mutable.asStateFlow()

    fun onHoursChanged(text: String) {
        mutable.update { it.copy(hoursText = text.filter(Char::isDigit).take(3)) }
    }

    fun refresh() {
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true, note = null) }
        viewModelScope.launch(Dispatchers.IO) {
            val result = controller.callOwnerGrantedRead(VICTORLAUNCH, ExternalNodeCatalog.VICTOR_LAUNCH_WIPE_TIMER_GET, buildJsonObject { })
            val parsed = (result as? LiveCallResult.Success)?.let { IslandWipeTimer.parseState(it.payload) }
            parsed?.takeIf { it.available }?.let {
                wipeLog.rememberRemoteWipe(it.remoteWipeEnabled)
                wipeLog.rememberPhoneWipe(it.phoneWipeEnabled)
            }
            mutable.update {
                it.copy(
                    busy = false,
                    log = wipeLog.load(),
                    state = parsed ?: it.state,
                    hoursText = parsed?.takeIf { s -> s.enabled }?.timeoutHours?.toString() ?: it.hoursText,
                    note = if (parsed == null) "Couldn't read VictorLaunch: ${plain(result)}" else null,
                )
            }
        }
    }

    fun turnOn() = ask(enabled = true)

    fun turnOff() = ask(enabled = false)

    private fun ask(enabled: Boolean) {
        if (mutable.value.busy) return
        val hours = if (enabled) mutable.value.hoursText.toLongOrNull() ?: -1L else mutable.value.state?.timeoutHours ?: IslandWipeTimer.DEFAULT_HOURS
        val params = IslandWipeTimer.setParameters(enabled, hours).getOrElse { e ->
            mutable.update { it.copy(note = e.message) }
            return
        }
        val action = if (enabled) "Turn on, $hours hours" else "Turn off"
        mutable.update { it.copy(busy = true, note = "Allow it on VictorLaunch's screen. It asks before changing anything.") }
        viewModelScope.launch(Dispatchers.IO) {
            val result = controller.callApprovalGated(VICTORLAUNCH, ExternalNodeCatalog.VICTOR_LAUNCH_WIPE_TIMER_SET, params)
            val outcome =
                when (result) {
                    is LiveCallResult.Success -> "done"
                    is LiveCallResult.Timeout -> "no answer yet (VictorLaunch may still be waiting for Allow)"
                    else -> plain(result)
                }
            val log = wipeLog.add(action, outcome)
            val parsed = (result as? LiveCallResult.Success)?.let { IslandWipeTimer.parseState(it.payload) }
            mutable.update {
                it.copy(
                    busy = false,
                    log = log,
                    state = parsed ?: it.state,
                    note = if (result is LiveCallResult.Success) null else "$action: $outcome. Tap Refresh to see where it stands.",
                )
            }
        }
    }

    fun remoteWipeOn() = askRemote(enabled = true)

    fun remoteWipeOff() = askRemote(enabled = false)

    /** The remote-wipe switch lives in VictorLaunch, which asks Allow on its own screen before changing it. */
    private fun askRemote(enabled: Boolean) {
        if (mutable.value.busy) return
        val action = if (enabled) "Turn on the remote wipe" else "Turn off the remote wipe"
        mutable.update { it.copy(busy = true, note = "Allow it on VictorLaunch's screen. It asks before changing anything.") }
        viewModelScope.launch(Dispatchers.IO) {
            val result = controller.callApprovalGated(VICTORLAUNCH, ExternalNodeCatalog.VICTOR_LAUNCH_REMOTE_WIPE_SET, IslandWipeTimer.remoteWipeParameters(enabled))
            val outcome =
                when (result) {
                    is LiveCallResult.Success -> "done"
                    is LiveCallResult.Timeout -> "no answer yet (VictorLaunch may still be waiting for Allow)"
                    else -> plain(result)
                }
            val log = wipeLog.add(action, outcome)
            val parsed = (result as? LiveCallResult.Success)?.let { IslandWipeTimer.parseState(it.payload) }
            parsed?.takeIf { it.available }?.let { wipeLog.rememberRemoteWipe(it.remoteWipeEnabled) }
            mutable.update {
                it.copy(
                    busy = false,
                    log = log,
                    state = parsed ?: it.state,
                    note = if (result is LiveCallResult.Success) null else "$action: $outcome. Tap Refresh to see where it stands.",
                )
            }
        }
    }

    fun phoneWipeOn(timer: Boolean) = askPhone(enabled = true, timer = timer)

    fun phoneWipeOff() = askPhone(enabled = false, timer = false)

    /** The rooted whole-phone wipe lives in VictorLaunch too; it needs root there and asks Allow before changing. */
    private fun askPhone(enabled: Boolean, timer: Boolean) {
        if (mutable.value.busy) return
        val action =
            when {
                !enabled -> "Turn off the whole-phone wipe"
                timer -> "Turn on the whole-phone wipe, timer included"
                else -> "Turn on the whole-phone wipe"
            }
        mutable.update { it.copy(busy = true, note = "Allow it on VictorLaunch's screen. Your root manager may ask first.") }
        viewModelScope.launch(Dispatchers.IO) {
            val result = controller.callApprovalGated(VICTORLAUNCH, ExternalNodeCatalog.VICTOR_LAUNCH_PHONE_WIPE_SET, IslandWipeTimer.phoneWipeParameters(enabled, timer))
            val outcome =
                when (result) {
                    is LiveCallResult.Success -> "done"
                    is LiveCallResult.Timeout -> "no answer yet (VictorLaunch may still be waiting for Allow)"
                    else -> plain(result)
                }
            val log = wipeLog.add(action, outcome)
            val parsed = (result as? LiveCallResult.Success)?.let { IslandWipeTimer.parseState(it.payload) }
            parsed?.takeIf { it.available }?.let { wipeLog.rememberPhoneWipe(it.phoneWipeEnabled) }
            mutable.update {
                it.copy(
                    busy = false,
                    log = log,
                    state = parsed ?: it.state,
                    note = if (result is LiveCallResult.Success) null else "$action: $outcome. Tap Refresh to see where it stands.",
                )
            }
        }
    }

    private fun plain(result: LiveCallResult): String =
        when (result) {
            is LiveCallResult.RemoteError -> when (result.category) {
                "confirmation_required" -> "declined on VictorLaunch"
                "unauthorized" -> "VictorLaunch doesn't trust this DroidCommand (pair it in VictorLaunch first)"
                "not_available" -> result.message
                "unsupported_op" -> "this VictorLaunch doesn't have the inactivity wipe yet"
                else -> result.message
            }
            is LiveCallResult.Untrusted -> "VictorLaunch isn't paired or its signature doesn't match"
            is LiveCallResult.Gated -> result.message
            is LiveCallResult.Timeout -> "no answer from VictorLaunch"
            is LiveCallResult.Failed -> result.message
            else -> result.summary()
        }

    private companion object {
        const val VICTORLAUNCH = "victorlaunch"
    }
}

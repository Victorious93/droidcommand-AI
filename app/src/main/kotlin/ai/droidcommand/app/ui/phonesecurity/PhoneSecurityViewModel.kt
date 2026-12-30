package ai.droidcommand.app.ui.phonesecurity

import ai.droidcommand.app.fleet.VictorSuiteBrokerClient
import ai.droidcommand.app.phonesecurity.AndroidRiskyApps
import ai.droidcommand.app.phonesecurity.VirusTotalKey
import ai.droidcommand.app.root.VictorSuiteSuClientCheck
import ai.droidcommand.config.EncryptedSecretsVault
import ai.droidcommand.fleet.messenger.ExternalNodeCatalog
import ai.droidcommand.fleet.messenger.FleetMessengerController
import ai.droidcommand.fleet.messenger.IslandWipeState
import ai.droidcommand.fleet.messenger.IslandWipeTimer
import ai.droidcommand.fleet.messenger.LiveCallResult
import ai.droidcommand.fleet.messenger.MutablePairedNodeStore
import ai.droidcommand.fleet.messenger.PackageIdentityResolver
import ai.droidcommand.fleet.messenger.PairedNodeGateway
import ai.droidcommand.fleet.worker.BrokerOneShot
import ai.droidcommand.root.SuClientReport
import ai.droidcommand.security.PhoneSecurityFinding
import ai.droidcommand.security.RiskyAppsReview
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

data class PhoneSecurityUi(
    val root: SuClientReport? = null,
    val rootBusy: Boolean = false,
    val island: IslandWipeState? = null,
    val islandProblem: String? = null,
    val islandBusy: Boolean = false,
    val apps: List<PhoneSecurityFinding>? = null,
    val appsBusy: Boolean = false,
    val virusTotalKeySaved: Boolean = false,
    val virusTotalKeyProblem: String? = null,
)

/**
 * The two checks on the Phone security page that ask another app. Each runs only on the owner's tap: root through
 * VictorSuite, which asks Allow on its own screen before running `su -v`, and Island through VictorLaunch's read-only
 * wipe status. Neither changes anything. Not run on a device.
 */
@HiltViewModel
class PhoneSecurityViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    store: MutablePairedNodeStore,
    resolver: PackageIdentityResolver,
    gateway: PairedNodeGateway,
    private val vault: EncryptedSecretsVault,
) : ViewModel() {
    private val launch = FleetMessengerController(store, resolver, gateway)
    private val mutable = MutableStateFlow(PhoneSecurityUi(virusTotalKeySaved = VirusTotalKey.read(vault) != null))
    val state: StateFlow<PhoneSecurityUi> = mutable.asStateFlow()

    fun checkRoot() {
        if (mutable.value.rootBusy) return
        mutable.update { it.copy(rootBusy = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val report = VictorSuiteSuClientCheck { BrokerOneShot(VictorSuiteBrokerClient(context)) }.detect()
            mutable.update { it.copy(root = report, rootBusy = false) }
        }
    }

    /** Saves the owner's own VirusTotal key in the encrypted vault, for the share-menu Check this screen. */
    fun saveVirusTotalKey(key: String) {
        val problem = VirusTotalKey.save(vault, key)
        mutable.update { it.copy(virusTotalKeySaved = VirusTotalKey.read(vault) != null, virusTotalKeyProblem = problem) }
    }

    fun removeVirusTotalKey() {
        VirusTotalKey.remove(vault)
        mutable.update { it.copy(virusTotalKeySaved = false, virusTotalKeyProblem = null) }
    }

    /** Lists installed apps on this phone only and reports the powers they hold; nothing is sent or changed. */
    fun checkApps() {
        if (mutable.value.appsBusy) return
        mutable.update { it.copy(appsBusy = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val r = AndroidRiskyApps.read(context)
            val findings = RiskyAppsReview.review(r.apps, context.packageName, r.notificationListReadable)
            mutable.update { it.copy(apps = findings, appsBusy = false) }
        }
    }

    fun checkIsland() {
        if (mutable.value.islandBusy) return
        mutable.update { it.copy(islandBusy = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val result = launch.callOwnerGrantedRead(VICTORLAUNCH, ExternalNodeCatalog.VICTOR_LAUNCH_WIPE_TIMER_GET, buildJsonObject { })
            val parsed = (result as? LiveCallResult.Success)?.let { IslandWipeTimer.parseState(it.payload) }
            mutable.update {
                it.copy(
                    islandBusy = false,
                    island = parsed ?: it.island,
                    islandProblem = if (parsed == null) problem(result) else null,
                )
            }
        }
    }

    private fun problem(result: LiveCallResult): String = when (result) {
        is LiveCallResult.Success -> "its reply wasn't readable"
        is LiveCallResult.RemoteError -> when (result.category) {
            "unauthorized" -> "VictorLaunch doesn't trust this DroidCommand (pair it in VictorLaunch first)"
            "unsupported_op" -> "this VictorLaunch doesn't report Island status yet"
            else -> result.message
        }
        is LiveCallResult.Untrusted -> "VictorLaunch isn't paired or its signature doesn't match"
        is LiveCallResult.Timeout -> "no answer from VictorLaunch"
        is LiveCallResult.Gated -> result.message
        is LiveCallResult.Failed -> result.message
        else -> result.summary()
    }

    private companion object {
        const val VICTORLAUNCH = "victorlaunch"
    }
}

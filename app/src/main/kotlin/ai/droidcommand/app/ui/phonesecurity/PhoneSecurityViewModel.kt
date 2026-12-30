package ai.droidcommand.app.ui.phonesecurity

import ai.droidcommand.app.fleet.VictorSuiteBrokerClient
import ai.droidcommand.app.phonesecurity.AdGuardHomeClient
import ai.droidcommand.app.phonesecurity.AndroidRiskyApps
import ai.droidcommand.app.phonesecurity.AppFingerprints
import ai.droidcommand.app.phonesecurity.KnownBadSecrets
import ai.droidcommand.app.phonesecurity.MalwareBazaarClient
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
import ai.droidcommand.security.BazaarMatch
import ai.droidcommand.security.KnownBad
import ai.droidcommand.security.PhoneSecurityFinding
import ai.droidcommand.security.RiskyAppsReview
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
    val abuseChKeySaved: Boolean = false,
    val abuseChKeyProblem: String? = null,
    val knownBad: List<PhoneSecurityFinding>? = null,
    val knownBadProgress: String? = null,
    val adGuardSaved: Boolean = false,
    val adGuardProblem: String? = null,
    val adGuard: List<PhoneSecurityFinding>? = null,
    val adGuardBusy: Boolean = false,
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
    private val mutable = MutableStateFlow(
        PhoneSecurityUi(
            virusTotalKeySaved = VirusTotalKey.read(vault) != null,
            abuseChKeySaved = KnownBadSecrets.read(vault, KnownBadSecrets.ABUSE_CH_KEY) != null,
            adGuardSaved = KnownBadSecrets.read(vault, KnownBadSecrets.ADGUARD_ADDRESS) != null,
        ),
    )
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

    fun saveAbuseChKey(key: String) {
        val problem = KnownBadSecrets.saveAbuseChKey(vault, key)
        mutable.update { it.copy(abuseChKeySaved = KnownBadSecrets.read(vault, KnownBadSecrets.ABUSE_CH_KEY) != null, abuseChKeyProblem = problem) }
    }

    fun removeAbuseChKey() {
        KnownBadSecrets.remove(vault, KnownBadSecrets.ABUSE_CH_KEY)
        mutable.update { it.copy(abuseChKeySaved = false, abuseChKeyProblem = null) }
    }

    fun saveAdGuard(address: String, user: String, password: String) {
        val problem = KnownBadSecrets.saveAdGuard(vault, address, user, password)
        mutable.update { it.copy(adGuardSaved = KnownBadSecrets.read(vault, KnownBadSecrets.ADGUARD_ADDRESS) != null, adGuardProblem = problem) }
    }

    fun removeAdGuard() {
        KnownBadSecrets.remove(vault, KnownBadSecrets.ADGUARD_ADDRESS, KnownBadSecrets.ADGUARD_USER, KnownBadSecrets.ADGUARD_PASSWORD)
        mutable.update { it.copy(adGuardSaved = false, adGuardProblem = null, adGuard = null) }
    }

    /**
     * On the owner's tap: fingerprints each app they installed and asks MalwareBazaar whether that exact file is known
     * malware. Only the SHA-256 leaves the phone. Stops at the first key or limit problem rather than retrying.
     */
    fun checkKnownBad() {
        if (mutable.value.knownBadProgress != null) return
        val key = KnownBadSecrets.read(vault, KnownBadSecrets.ABUSE_CH_KEY) ?: return
        mutable.update { it.copy(knownBadProgress = "Reading your apps…") }
        viewModelScope.launch(Dispatchers.IO) {
            val apps = AndroidRiskyApps.userApps(context)
            val client = MalwareBazaarClient(key)
            val results = linkedMapOf<String, BazaarMatch>()
            var unread = 0
            for ((i, app) in apps.withIndex()) {
                mutable.update { it.copy(knownBadProgress = "Checked $i of ${apps.size}…") }
                val sha = AppFingerprints.sha256(app.apkPath)
                if (sha == null) {
                    unread++
                    continue
                }
                val reply = client.lookup(sha)
                val match = KnownBad.readBazaar(reply.status, reply.body)
                results[app.label.ifBlank { app.packageName }] = match
                if (match is BazaarMatch.Problem) break
                delay(PAUSE_MS)
            }
            mutable.update { it.copy(knownBad = KnownBad.review(results, unread), knownBadProgress = null) }
        }
    }

    /** On the owner's tap: reads AdGuard Home's protection status and blocked counts from their Pi. Changes nothing there. */
    fun checkAdGuard() {
        if (mutable.value.adGuardBusy) return
        val base = KnownBadSecrets.read(vault, KnownBadSecrets.ADGUARD_ADDRESS) ?: return
        val user = KnownBadSecrets.read(vault, KnownBadSecrets.ADGUARD_USER) ?: return
        val password = KnownBadSecrets.read(vault, KnownBadSecrets.ADGUARD_PASSWORD) ?: return
        mutable.update { it.copy(adGuardBusy = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val client = AdGuardHomeClient(base, user, password)
            val status = client.status()
            val problem = AdGuardHomeClient.problem(status.status)
            val stats = if (problem == null) client.stats() else null
            val statsProblem = stats?.let { AdGuardHomeClient.problem(it.status) }
            val findings = KnownBad.adGuardReview(status.body, stats?.body, problem ?: statsProblem)
            mutable.update { it.copy(adGuard = findings, adGuardBusy = false) }
        }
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

private const val PAUSE_MS = 250L

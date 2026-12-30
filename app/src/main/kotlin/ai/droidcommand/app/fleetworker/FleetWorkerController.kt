package ai.droidcommand.app.fleetworker

import ai.droidcommand.activity.ActivityLog
import ai.droidcommand.agent.ToolRunner
import ai.droidcommand.app.automation.AutomationKeyRegistry
import ai.droidcommand.app.automation.AutomationOnlyToolRunner
import ai.droidcommand.app.automation.AutomationRunner
import ai.droidcommand.app.automation.FileAuditSink
import ai.droidcommand.app.automation.FileRunLedger
import ai.droidcommand.app.automation.VictorTaskerFleetDispatch
import ai.droidcommand.app.automation.VictorTaskerFleetSettings
import ai.droidcommand.app.automation.VictorTaskerWorkflowRegistry
import ai.droidcommand.app.automation.VictorTaskerWorkflowRunner
import ai.droidcommand.app.fleet.VictorSuiteBrokerClient
import ai.droidcommand.app.prefs.AdvancedPrefs
import ai.droidcommand.app.victoriousos.VictoriousOsBinderClient
import ai.droidcommand.config.EncryptedSecretsVault
import ai.droidcommand.fleet.worker.HashFilesOperation
import ai.droidcommand.fleet.worker.HttpsFleetTransport
import ai.droidcommand.fleet.messenger.FleetMessengerController
import ai.droidcommand.fleet.messenger.MutablePairedNodeStore
import ai.droidcommand.fleet.messenger.PackageIdentityResolver
import ai.droidcommand.fleet.messenger.PairedNodeGateway
import ai.droidcommand.fleet.worker.LiveFeatures
import ai.droidcommand.fleet.worker.LiveProtocol
import ai.droidcommand.fleet.worker.PairingPayload
import ai.droidcommand.security.ApprovalPrompt
import ai.droidcommand.security.JsonFileAuditLog
import ai.droidcommand.security.SecurityPolicy
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

/**
 * The Android side of the optional fleet worker: owns the [FleetWorkerEngine], starts and stops the foreground service, and is
 * what the Settings screen and the service talk to. **Nothing starts unless the owner turned the worker on**; the engine itself
 * is only built when something asks for it (the Settings section, or a resume that the owner's own switch allowed).
 *
 * Never run on a device. The wiring compiles and the engine is JVM-tested; the service lifecycle, Keystore identity and live
 * battery/thermal readings are not.
 */
@Singleton
class FleetWorkerController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: FleetWorkerSettings,
    private val appPrompt: ApprovalPrompt,
    private val policy: SecurityPolicy,
    private val auditLog: JsonFileAuditLog,
    private val activityLog: ActivityLog,
    private val vault: EncryptedSecretsVault,
    private val offers: ComposeBatchOfferPrompt,
    private val victoriousOs: VictoriousOsBinderClient,
    // Provider: the app's tool runner is only needed when an owner-offered workflow actually runs.
    private val toolRunner: Provider<ToolRunner>,
    private val advanced: AdvancedPrefs,
    // The VictorLaunch bridge, used only when a checked remote wipe of Island arrives.
    private val pairedStore: Provider<MutablePairedNodeStore>,
    private val identities: Provider<PackageIdentityResolver>,
    private val gateway: Provider<PairedNodeGateway>,
) {
    val identity: KeystoreWorkerIdentity by lazy { KeystoreWorkerIdentity() }
    private val stateStore by lazy { VaultWorkerStateStore(vault) }
    private val shellBroker by lazy { VictorSuiteBrokerClient(context) }
    private val automationDir by lazy { File(context.filesDir, "automation") }
    private val islandWipe by lazy {
        VictorLaunchIslandWipe({ FleetMessengerController(pairedStore.get(), identities.get(), gateway.get()) }, IslandWipeLog(context))
    }
    private val phoneWipe by lazy {
        VictorLaunchPhoneWipe({ FleetMessengerController(pairedStore.get(), identities.get(), gateway.get()) }, IslandWipeLog(context))
    }

    private fun offeredSettings() = VictorTaskerFleetSettings.load(context)
    private fun savedWorkflows() = runCatching { VictorTaskerWorkflowRegistry(automationDir).load() }.getOrDefault(emptyList())
    private fun savedKeys() = runCatching { AutomationKeyRegistry(automationDir).load() }.getOrDefault(emptyList())

    /**
     * Optional VictorLinux → VictorTasker route. Off until the owner turns it on and offers a workflow. Steps run through
     * the app's secure executor restricted to the automation-key tools, with the executable allowlist and per-step approval.
     */
    private val workflowOperation by lazy {
        VictorTaskerWorkflowOperation(
            settings = ::offeredSettings,
            workflows = ::savedWorkflows,
            keys = ::savedKeys,
            runner = {
                VictorTaskerWorkflowRunner(
                    AutomationRunner(AutomationOnlyToolRunner(toolRunner.get())) { advanced.shellAllowlist() },
                    FileRunLedger(automationDir),
                    FileAuditSink(automationDir),
                )
            },
            ownerApproval = appPrompt,
        )
    }

    private val engine: FleetWorkerEngine by lazy {
        FleetWorkerEngine(
            settings = settings,
            store = stateStore,
            identity = identity,
            probe = AndroidCapabilityProbe(context, { settings.workerEnabled.value }, shellBroker) {
                mapOf(
                    VictorTaskerFleetDispatch.OP to VictorTaskerFleetDispatch.operationState(offeredSettings(), savedWorkflows(), savedKeys()),
                    LiveProtocol.OP_REMOTE_WIPE to islandWipe.operationState(),
                    LiveProtocol.OP_REMOTE_PHONE_WIPE to phoneWipe.operationState(),
                )
            },
            transportFor = { url, spki -> HttpsFleetTransport(url, spki) },
            appPrompt = appPrompt,
            policy = policy,
            auditLog = auditLog,
            activityLog = activityLog,
            offers = offers,
            workRoot = File(context.filesDir, "fleet-worker"),
            deviceName = Build.MODEL?.take(60) ?: "Android phone",
            appVersion = "droidcommand-${versionName()}".take(60),
            operations = listOf(HashFilesOperation(), workflowOperation),
            liveFactory = { send, relay ->
                LiveFeatures(
                    deviceId = { stateStore.load().deviceId },
                    broker = shellBroker,
                    drafts = null,
                    relay = relay,
                    sendStatus = send,
                    islandWipe = islandWipe,
                    coordinatorSpki = { stateStore.load().coordinatorSpkiSha256 },
                    phoneWipe = phoneWipe,
                )
            },
            vosResources = { if (settings.workerEnabled.value) victoriousOs.fleetResourcesOrNull() else null },
        )
    }

    val status: StateFlow<FleetWorkerStatus> get() = engine.status

    fun shouldRun(): Boolean = engine.shouldRun()

    /** True when the worker was turned on. It stays off if this phone is not paired (there is nobody to talk to). */
    fun setWorkerEnabled(on: Boolean): Boolean {
        if (on && !engine.status.value.paired) return false
        settings.setWorkerEnabled(on)
        engine.applySettings()
        if (on) startService() else stopService()
        return true
    }

    fun setBatchApprovalEnabled(on: Boolean) {
        settings.setBatchApprovalEnabled(on)
        engine.applySettings()
    }

    /** Blocking (network). The owner has already compared the coordinator's fingerprint on screen. */
    fun pair(payload: PairingPayload): PairOutcome = engine.pair(payload)

    fun unpair() {
        // Close live VictorSuite sessions while the authenticated AIDL binding
        // still exists, then disconnect the shell service and stop the worker.
        engine.unpair()
        stopService()
    }

    /** Called when the app comes to the foreground: brings the service back only if the owner's switch is on. */
    fun resumeIfEnabled() {
        if (settings.workerEnabled.value && engine.shouldRun()) startService()
    }

    /** The service's loop. Returns when [stop] says so or the owner switches the worker off. */
    fun runLoopForService(stop: () -> Boolean) = engine.runLoop(stop)

    fun refresh() = engine.refresh()

    /** Read-only Night School / training status from the paired PC; call off the main thread. */
    fun checkTrainingStatus(): ai.droidcommand.fleet.worker.TrainingStatusTracker.View = engine.checkTrainingStatus()

    /** The last-known training status for the current pairing, without asking the PC. */
    fun trainingDemo(pairing: String, runId: String, cancel: Boolean) = engine.trainingDemo(pairing, runId, cancel)

    val trainingStatusView: ai.droidcommand.fleet.worker.TrainingStatusTracker.View get() = engine.trainingStatus.view

    /**
     * Explicit owner-triggered, read-only diagnostics, safe even before pairing.
     * Uses a separate short-lived Binder client so the diagnostic cannot close
     * the active fleet worker's terminal sessions on release.
     *
     * Run from an IO dispatcher: service binding may wait for Android callbacks.
     */
    fun checkVictorSuiteBroker(): ai.droidcommand.fleet.worker.BrokerStatus {
        val probe = VictorSuiteBrokerClient(context)
        return try {
            probe.status()
        } finally {
            probe.disconnect()
        }
    }

    private fun versionName(): String =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "unknown"

    private fun startService() {
        // Bind only for an owner-enabled Fleet worker; stock ROMs safely return unavailable.
        victoriousOs.bind()
        try {
            ContextCompat.startForegroundService(context, Intent(context, FleetWorkerService::class.java))
        } catch (e: Exception) {
            // Android refuses a foreground service start from the background; the owner's switch stays on and the next time
            // the app is opened it tries again.
            engine.reportProblem("Could not start the background service: ${e.message?.take(100)}")
        }
    }

    private fun stopService() {
        context.stopService(Intent(context, FleetWorkerService::class.java))
        // The FleetWorker already stopped its live terminal sessions before
        // this is called. Release the AIDL binding to avoid leaking it.
        shellBroker.disconnect()
        victoriousOs.unbind()
    }
}

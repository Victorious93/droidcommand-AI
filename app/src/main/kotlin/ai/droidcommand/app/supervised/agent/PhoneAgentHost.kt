package ai.droidcommand.app.supervised.agent

import ai.droidcommand.app.supervised.SupervisedRuntime
import ai.droidcommand.config.AssistantCapabilitySettingsStore
import ai.droidcommand.screen.agentbridge.BridgeMode
import ai.droidcommand.screen.agentbridge.DockController
import ai.droidcommand.screen.agentbridge.DockTapRules
import ai.droidcommand.screen.agentbridge.OwnerAnswer
import ai.droidcommand.screen.agentbridge.OwnerApprover
import ai.droidcommand.screen.agentbridge.PhoneAgentBridge
import ai.droidcommand.screen.agentbridge.PhoneMcpHttpServer
import ai.droidcommand.screen.agentbridge.PhoneMcpProtocol
import ai.droidcommand.screen.supervised.PendingStep
import ai.droidcommand.security.EmergencyStop
import ai.droidcommand.security.VolumeDownEmergencyStop
import ai.droidcommand.shizuku.PrivilegedShell
import android.content.Context
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The phone side of "Phone control for coding agents": the loopback MCP endpoint that Claude Code in VictorSuite calls
 * (`http://127.0.0.1:47821/mcp`), in this app's process. It runs only while both switches are on (Supervised phone
 * control and Phone control for coding agents); [sync] starts or stops it and is called when either switch changes and
 * when DroidCommand screen control (the accessibility service) connects, which also happens after a reboot.
 *
 * All rules live in [PhoneAgentBridge] (core-screen-adapter): the owner allows each session and each step on the phone
 * through [AgentApprovals]. The bearer token is this app's private random value; the owner hands it to Claude Code with
 * the "Connect Claude Code" button, which runs `claude mcp add` in a terminal they can see.
 *
 * Dock mode uses the same port with its own key and its own bridge: a computer on the USB cable (`adb forward`) runs
 * ordinary steps without a tap on the phone. [DockController] decides when that is allowed; the hand-back rules are the
 * same ones, plus [DockTapRules].
 */
@Singleton
class PhoneAgentHost @Inject constructor(
    @ApplicationContext private val context: Context,
    private val runtime: SupervisedRuntime,
    private val emergencyStop: EmergencyStop,
    shell: PrivilegedShell,
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val cancelled = AtomicBoolean(false)

    private val bridge = PhoneAgentBridge(
        enabled = ::enabled,
        access = runtime.access,
        approver = AgentApprovals.approver(context),
        stepLog = runtime.stepLog,
        executor = runtime.executor,
        stopped = { cancelled.get() },
        onSessionOpened = {
            cancelled.set(false)
            emergencyStop.beginRun(PHONE_RUN, "phone-agent")
        },
    )

    /** Panel and stay-awake calls go through Shizuku and block, so they never run on the main thread. */
    private val dockWork = Executors.newSingleThreadExecutor { Thread(it, "dock-mode").apply { isDaemon = true } }
    private val dock = DockController(
        switchOn = ::dockEnabled,
        cable = { readDockCable(context) },
        panel = AndroidDockPanel(context, shell, prefs),
    )
    private val dockBridge: PhoneAgentBridge = PhoneAgentBridge(
        enabled = { dock.allowed() },
        access = runtime.access,
        // The owner's consent for dock mode is the switch and the key; nothing asks per step.
        approver = object : OwnerApprover {
            override fun approveSession(client: String, timeoutMs: Long) = OwnerAnswer.ALLOWED

            override fun approveStep(client: String, step: PendingStep, timeoutMs: Long) = OwnerAnswer.ALLOWED
        },
        stepLog = runtime.stepLog,
        executor = runtime.executor,
        stopped = { dock.held },
        onSessionOpened = { emergencyStop.beginRun(DOCK_RUN, "phone-dock") },
        mode = BridgeMode(
            approvalLabel = "dock",
            stepNote = "Dock mode: ordinary steps run without asking the owner.",
            offMessage = { dock.refusal() ?: PhoneAgentBridge.OFF_MESSAGE },
            refuseStep = DockTapRules::refusal,
            onScreenShared = { dock.darken() },
            onHandBack = { dock.light() },
            leaveOwnApp = true,
        ),
    )
    private val dockWatcher = DockWatcher(
        context,
        onCableChanged = { dockWork.execute { dock.refresh() } },
        onScreenOff = {
            dockWork.execute {
                dock.screenWentOff()
                if (dock.held) dockBridge.revoke()
            }
        },
        onScreenOn = { dockWork.execute { dock.screenCameOn() } },
    )
    private val server = PhoneMcpHttpServer(
        PhoneMcpProtocol(bridge),
        ::token,
        dockProtocol = PhoneMcpProtocol(dockBridge, dock = dock),
        dockToken = ::dockKey,
    )

    init {
        emergencyStop.addListener {
            cancelled.set(true)
            AgentApprovals.cancelAll()
            bridge.revoke()
            bridge.end("Owner stopped")
            emergencyStop.endRun(PHONE_RUN)
            dockBridge.revoke()
            dockWork.execute { dock.ownerTookScreen() }
            emergencyStop.endRun(DOCK_RUN)
        }
    }

    @Volatile
    var lastError: String? = null
        private set

    fun enabled(): Boolean = runtime.capabilities.load().let { it.supervisedPhoneControlEnabled && it.agentPhoneControlEnabled }

    fun dockEnabled(): Boolean = runtime.capabilities.load().let { it.supervisedPhoneControlEnabled && it.dockModeEnabled }

    fun running(): Boolean = server.isRunning()

    fun url(): String = "http://${PhoneMcpHttpServer.HOST}:${PhoneMcpHttpServer.DEFAULT_PORT}${PhoneMcpHttpServer.PATH}"

    @Synchronized
    fun sync() {
        if (!enabled()) {
            cancelled.set(false)
            emergencyStop.endRun(PHONE_RUN)
            bridge.revoke()
            bridge.end("Phone control for coding agents was turned off.")
        }
        if (dockEnabled()) {
            dockWatcher.start()
        } else {
            dockWatcher.stop()
            dockBridge.revoke()
            emergencyStop.endRun(DOCK_RUN)
        }
        // Applies stay-awake on a good cable, and lights the screen again when dock mode is off.
        dockWork.execute { dock.refresh() }
        if (!enabled() && !dockEnabled()) {
            server.stop()
            lastError = null
            return
        }
        if (server.isRunning()) return
        lastError = try {
            server.start()
            null
        } catch (e: Exception) {
            "Could not open 127.0.0.1:${PhoneMcpHttpServer.DEFAULT_PORT}: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    /** The bearer token, made on first use. 64 hex characters, so it is safe to put in a shell command. */
    @Synchronized
    fun token(): String = prefs.getString(KEY_TOKEN, null)?.takeIf { TOKEN.matches(it) } ?: newToken()

    /** The dock computer's key, made on first use. Separate from the coding-agent token, so each can be replaced alone. */
    @Synchronized
    fun dockKey(): String = prefs.getString(KEY_DOCK, null)?.takeIf { TOKEN.matches(it) } ?: newDockKey()

    @Synchronized
    fun newDockKey(): String {
        val hex = randomHex()
        dockBridge.revoke()
        prefs.edit().putString(KEY_DOCK, hex).apply()
        return hex
    }

    private fun randomHex(): String = ByteArray(32).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

    /** Makes a new token; Claude Code must be connected again. */
    @Synchronized
    fun newToken(): String {
        val hex = randomHex()
        bridge.revoke()
        prefs.edit().putString(KEY_TOKEN, hex).apply()
        bridge.end("A new key was made.")
        return hex
    }

    companion object {
        private const val PREFS = "phone_agent_control"
        private const val KEY_TOKEN = "token"
        private const val PHONE_RUN = "phone-agent"
        private const val KEY_DOCK = "dock_key"
        private const val DOCK_RUN = "phone-dock"
        private val TOKEN = Regex("^[0-9a-f]{64}$")
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface PhoneAgentHostEntryPoint {
    fun phoneAgentHost(): PhoneAgentHost

    /** For the instrumented test that turns the two switches on and puts them back. */
    fun capabilitySettings(): AssistantCapabilitySettingsStore

    fun emergencyStop(): EmergencyStop

    fun volumeDownEmergencyStop(): VolumeDownEmergencyStop
}

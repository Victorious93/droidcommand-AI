package ai.droidcommand.app.supervised.agent

import ai.droidcommand.app.supervised.SupervisedRuntime
import ai.droidcommand.config.AssistantCapabilitySettingsStore
import ai.droidcommand.screen.agentbridge.PhoneAgentBridge
import ai.droidcommand.screen.agentbridge.PhoneMcpHttpServer
import ai.droidcommand.screen.agentbridge.PhoneMcpProtocol
import ai.droidcommand.security.EmergencyStop
import ai.droidcommand.security.VolumeDownEmergencyStop
import android.content.Context
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.security.SecureRandom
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
 */
@Singleton
class PhoneAgentHost @Inject constructor(
    @ApplicationContext private val context: Context,
    private val runtime: SupervisedRuntime,
    private val emergencyStop: EmergencyStop,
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
    private val server = PhoneMcpHttpServer(PhoneMcpProtocol(bridge), ::token)

    init {
        emergencyStop.addListener {
            cancelled.set(true)
            AgentApprovals.cancelAll()
            bridge.revoke()
            bridge.end("Owner stopped")
            emergencyStop.endRun(PHONE_RUN)
        }
    }

    @Volatile
    var lastError: String? = null
        private set

    fun enabled(): Boolean = runtime.capabilities.load().let { it.supervisedPhoneControlEnabled && it.agentPhoneControlEnabled }

    fun running(): Boolean = server.isRunning()

    fun url(): String = "http://${PhoneMcpHttpServer.HOST}:${PhoneMcpHttpServer.DEFAULT_PORT}${PhoneMcpHttpServer.PATH}"

    @Synchronized
    fun sync() {
        if (!enabled()) {
            cancelled.set(false)
            emergencyStop.endRun(PHONE_RUN)
            bridge.revoke()
            server.stop()
            bridge.end("Phone control for coding agents was turned off.")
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

    /** Makes a new token; Claude Code must be connected again. */
    @Synchronized
    fun newToken(): String {
        val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val hex = bytes.joinToString("") { "%02x".format(it) }
        bridge.revoke()
        prefs.edit().putString(KEY_TOKEN, hex).apply()
        bridge.end("A new key was made.")
        return hex
    }

    companion object {
        private const val PREFS = "phone_agent_control"
        private const val KEY_TOKEN = "token"
        private const val PHONE_RUN = "phone-agent"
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

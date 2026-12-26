package ai.droidcommand.app.mode

import ai.droidcommand.activity.ActivityActor
import ai.droidcommand.activity.ActivityLog
import ai.droidcommand.activity.ActivityRecordingToolRunner
import ai.droidcommand.activity.ActivityRun
import ai.droidcommand.agent.AgentMode
import ai.droidcommand.agent.AgentStateMachine
import ai.droidcommand.agent.Initiator
import ai.droidcommand.agent.ToolExecutor
import ai.droidcommand.agent.ToolRegistry
import ai.droidcommand.agent.ToolSpec
import ai.droidcommand.agent.describe
import ai.droidcommand.app.activity.endFromResult
import ai.droidcommand.security.ApprovalPrompt
import ai.droidcommand.security.EmergencyStop
import ai.droidcommand.security.JsonFileAuditLog
import ai.droidcommand.security.OutstandingRemoteWork
import ai.droidcommand.security.SecureToolExecutor
import ai.droidcommand.security.SecurityPolicy
import ai.droidcommand.security.SecurityPolicyEnforcer
import ai.droidcommand.security.StopRecord
import ai.droidcommand.security.StopSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

data class PilotUiState(
    val tools: List<ToolSpec> = emptyList(),
    val running: Boolean = false,
    val result: String? = null,
    val error: String? = null,
    val keyCaptureNote: String? = null,
    val outstandingRemote: List<OutstandingRemoteWork> = emptyList(),
)

/**
 * Runs one Pilot instruction at a time through [PilotInstruction] and the same approval, policy and
 * audit gate the Tools screens use. The tool list is whatever the registry offers to Pilot as the
 * device owner — Forge-only tools are not shown and would be rejected by the session if named anyway.
 *
 * A run holds [EngineModes] busy until it returns, including while an approval dialog is open.
 *
 * Stop (on-screen, notification, floating, voice, or opt-in double Volume Down) goes through
 * [EmergencyStop] so model calls, pending approvals and queued actions are cancelled together.
 */
@Singleton
class PilotController @Inject constructor(
    private val registry: ToolRegistry,
    private val policy: SecurityPolicy,
    private val approvalPrompt: ApprovalPrompt,
    private val auditLog: JsonFileAuditLog,
    private val modes: EngineModes,
    private val activityLog: ActivityLog,
    private val emergencyStop: EmergencyStop = EmergencyStop(),
    private val notifier: RunStopNotifier = NoOpRunStopNotifier,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cancelFlag = AtomicBoolean(false)
    private var runJob: Job? = null
    private val lock = Any()
    private var nextRunId = 0

    /** Identity of the run that currently owns [EngineModes] busy; null if no run is active. */
    private var activeRunId: Int? = null
    private val mutableState = MutableStateFlow(
        PilotUiState(tools = registry.list(AgentMode.PILOT, Initiator.DEVICE_OWNER)),
    )
    val state: StateFlow<PilotUiState> = mutableState

    init {
        emergencyStop.addListener(::onEmergencyStop)
    }

    fun run(toolName: String, argumentText: String) {
        if (mutableState.value.running) return
        val tool = mutableState.value.tools.firstOrNull { it.name == toolName }
        if (tool == null) {
            mutableState.update { it.copy(error = "Choose a tool first.") }
            return
        }
        val input = when (val parsed = PilotArguments.parse(argumentText)) {
            is PilotArguments.Invalid -> {
                mutableState.update { it.copy(error = parsed.message, result = null) }
                return
            }
            is PilotArguments.Ok -> parsed.input
        }
        if (!modes.tryBegin(AgentMode.PILOT)) {
            mutableState.update { it.copy(error = modes.state.value.switchError) }
            return
        }
        cancelFlag.set(false)
        val runId = synchronized(lock) {
            nextRunId += 1
            activeRunId = nextRunId
            nextRunId
        }
        val token = "pilot-$runId"
        emergencyStop.beginRun(token, "pilot")
        notifier.show("Pilot")
        mutableState.update {
            it.copy(
                running = true,
                error = null,
                result = null,
                keyCaptureNote = keyCaptureNote(),
                outstandingRemote = emergencyStop.unacknowledgedRemote(),
            )
        }
        // One Pilot instruction is one row on the Activity screen; the arguments are recorded redacted, never the typed text.
        val activityRun = ActivityRun.start(ActivityActor("dc:pilot", "Pilot"), "Pilot: ${tool.name}", activityLog)
        runJob = scope.launch {
            try {
                val instruction = PilotInstruction(registry) { machine ->
                    ActivityRecordingToolRunner(secureRunner(machine), activityRun, activityLog)
                }
                val stopped = { cancelFlag.get() || activeRunId != runId || !emergencyStop.stillThisRun(token) }
                val result = instruction.run(tool.name, input, isCancelled = stopped)
                activityRun.endFromResult(tool.name, result, stopped = stopped())
                synchronized(lock) {
                    if (activeRunId != runId) return@launch
                    if (stopped()) {
                        mutableState.update { it.copy(result = "Stopped.", error = null, outstandingRemote = emergencyStop.unacknowledgedRemote()) }
                    } else {
                        mutableState.update { it.copy(result = result.describe()) }
                    }
                }
            } catch (e: Exception) {
                val stoppedNow = cancelFlag.get() || activeRunId != runId || !emergencyStop.stillThisRun(token)
                if (stoppedNow) {
                    activityRun.cancel(emergencyStop.lastStop()?.reason ?: "Stopped")
                } else {
                    activityRun.fail(e.message ?: e.javaClass.simpleName)
                }
                if (activeRunId == runId && !stoppedNow) {
                    mutableState.update { it.copy(error = e.message ?: e.javaClass.simpleName) }
                }
            } finally {
                emergencyStop.endRun(token)
                notifier.hide()
                finishRun(runId)
            }
        }
    }

    /** Asks the running Pilot tool to stop as soon as it checks cancellation. */
    fun stop() = stop(StopSource.ON_SCREEN)

    fun stop(source: StopSource) {
        if (!mutableState.value.running) return
        emergencyStop.stop(source)
    }

    fun acknowledgeRemote(id: String) {
        emergencyStop.acknowledgeRemote(id)
        mutableState.update { it.copy(outstandingRemote = emergencyStop.unacknowledgedRemote()) }
    }

    private fun onEmergencyStop(@Suppress("UNUSED_PARAMETER") record: StopRecord) {
        if (!mutableState.value.running) return
        val runId = synchronized(lock) { activeRunId } ?: return
        cancelFlag.set(true)
        runJob?.cancel()
        notifier.hide()
        mutableState.update {
            it.copy(
                running = false,
                result = "Stopped.",
                error = null,
                keyCaptureNote = keyCaptureNote(),
                outstandingRemote = emergencyStop.unacknowledgedRemote(),
            )
        }
        finishRun(runId)
    }

    /**
     * Ends [runId] exactly once. A later run has a new id, so an old `finally` cannot clear
     * the newer run's busy flag.
     */
    private fun finishRun(runId: Int) {
        synchronized(lock) {
            if (activeRunId != runId) return
            activeRunId = null
            runJob = null
            modes.endTask()
        }
        mutableState.update { it.copy(running = false) }
    }

    private fun keyCaptureNote(): String? {
        val status = emergencyStop.keyCapture()
        return if (status.available) null else status.unavailableReason.ifBlank { null }
    }

    private fun secureRunner(machine: AgentStateMachine): SecureToolExecutor {
        val delegate = ToolExecutor(registry, machine)
        return SecureToolExecutor(
            registry,
            delegate,
            machine,
            SecurityPolicyEnforcer(policy),
            approvalPrompt,
            auditLog = auditLog,
        )
    }
}

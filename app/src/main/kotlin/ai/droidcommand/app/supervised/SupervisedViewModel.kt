package ai.droidcommand.app.supervised

import ai.droidcommand.screen.supervised.AfterObservation
import ai.droidcommand.screen.supervised.AfterPlan
import ai.droidcommand.screen.supervised.ApproveDecision
import ai.droidcommand.screen.supervised.CaptureResult
import ai.droidcommand.screen.supervised.PendingStep
import ai.droidcommand.screen.supervised.PerformResult
import ai.droidcommand.screen.supervised.ScreenObservation
import ai.droidcommand.screen.supervised.SupervisedDecision
import ai.droidcommand.screen.supervised.SupervisedReceipt
import ai.droidcommand.screen.supervised.SupervisedRun
import ai.droidcommand.security.AuditEvent
import ai.droidcommand.security.AuditEventType
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SupervisedUi(
    val enabled: Boolean = false,
    val available: Boolean = false,
    val unavailable: String = "",
    val goal: String = "",
    val status: String = "",
    val error: String? = null,
    val pending: PendingStep? = null,
    val beforePath: String? = null,
    val afterPath: String? = null,
    val history: List<SupervisedReceipt> = emptyList(),
    val busy: Boolean = false,
    val running: Boolean = false,
)

@HiltViewModel
class SupervisedViewModel @Inject constructor(
    private val runtime: SupervisedRuntime,
) : ViewModel() {
    private val mutable = MutableStateFlow(SupervisedUi())
    val state: StateFlow<SupervisedUi> = mutable.asStateFlow()
    private var session: SupervisedRun? = null

    init {
        refresh()
    }

    fun refresh() {
        val enabled = runtime.enabled()
        val available = runtime.access.isAvailable()
        mutable.update {
            it.copy(
                enabled = enabled,
                available = available,
                unavailable = if (available) "" else runtime.access.unavailableMessage(),
                history = runtime.stepLog.all().asReversed(),
            )
        }
    }

    fun setGoal(text: String) {
        mutable.update { it.copy(goal = text.take(500), error = null) }
    }

    fun start(hideApp: () -> Unit, showApp: () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            refresh()
            val ui = mutable.value
            if (!ui.enabled) {
                mutable.update { it.copy(error = "Turn this on under Advanced → Built-in features first.") }
                return@launch
            }
            if (!runtime.access.isAvailable()) {
                mutable.update { it.copy(error = runtime.access.unavailableMessage(), available = false) }
                return@launch
            }
            val run = SupervisedRun(enabled = { runtime.enabled() })
            when (val started = run.start(ui.goal)) {
                is SupervisedDecision.Denied -> mutable.update { it.copy(error = started.reason, running = false) }
                SupervisedDecision.ReadScreen -> {
                    session = run
                    mutable.update { it.copy(running = true, error = null, pending = null, status = "Reading the screen…", busy = true) }
                    hideApp()
                    try {
                        delay(700)
                        readAndPropose(run)
                    } finally {
                        showApp()
                    }
                }
                is SupervisedDecision.Stopped -> mutable.update { it.copy(error = started.reason, running = false, busy = false) }
                is SupervisedDecision.LimitReached -> mutable.update { it.copy(status = started.reason, running = false, busy = false) }
            }
        }
    }

    fun approve(hideApp: () -> Unit, showApp: () -> Unit) {
        val pending = mutable.value.pending ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val run = session ?: return@launch
            when (val decision = run.approve(pending.id)) {
                is ApproveDecision.Denied -> {
                    log(pending, "denied", decision.reason, pending.observation.screenshotPath, null)
                    mutable.update { it.copy(error = decision.reason, pending = null, running = run.pending != null, busy = false) }
                }
                is ApproveDecision.Run -> {
                    mutable.update { it.copy(busy = true, status = "Running the approved step…", error = null) }
                    if (!audit(AuditEventType.APPROVAL_APPROVED, pending.action.summary())) {
                        run.stop("The activity log is full.")
                        mutable.update { it.copy(error = "The activity log is full. Nothing was tapped.", busy = false, running = false, pending = null) }
                        return@launch
                    }
                    hideApp()
                    try {
                        delay(700)
                        val performed = runtime.access.perform(decision.pending.action)
                        delay(400)
                        when (performed) {
                            is PerformResult.Failed -> {
                                log(pending, "approved", performed.reason, pending.observation.screenshotPath, null)
                                run.executed(false, performed.reason)
                                mutable.update { it.copy(error = performed.reason, busy = false, running = false, pending = null) }
                            }
                            is PerformResult.Ok -> {
                                log(pending, "approved", performed.detail, pending.observation.screenshotPath, performed.afterPath)
                                when (val next = run.executed(true, performed.detail)) {
                                    SupervisedDecision.ReadScreen -> {
                                        mutable.update { it.copy(afterPath = performed.afterPath, pending = null, status = "Reading the screen…") }
                                        readAndPropose(run)
                                    }
                                    is SupervisedDecision.LimitReached ->
                                        mutable.update { it.copy(status = next.reason, running = false, busy = false, pending = null, afterPath = performed.afterPath) }
                                    is SupervisedDecision.Stopped ->
                                        mutable.update { it.copy(status = next.reason, running = false, busy = false, pending = null) }
                                    is SupervisedDecision.Denied ->
                                        mutable.update { it.copy(error = next.reason, busy = false, pending = null) }
                                }
                            }
                        }
                    } finally {
                        showApp()
                    }
                }
            }
            refresh()
        }
    }

    fun stop() {
        session?.stop("Owner stopped")
        session = null
        mutable.update { it.copy(running = false, busy = false, pending = null, status = "Stopped.") }
        runtime.auditLog.record(AuditEvent(AuditEventType.APPROVAL_DENIED, SUBJECT, "Owner stopped"))
    }

    private fun readAndPropose(run: SupervisedRun) {
        when (val captured = runtime.access.capture()) {
            is CaptureResult.Failed -> {
                run.stop(captured.reason)
                mutable.update { it.copy(error = captured.reason, busy = false, running = false, pending = null) }
            }
            is CaptureResult.Ok -> {
                when (val after = run.ingestObservation(captured.observation)) {
                    is AfterObservation.HandBack -> {
                        logHandBack(after.reason, captured.observation.screenshotPath)
                        mutable.update { it.copy(status = after.reason, running = false, busy = false, pending = null, beforePath = captured.observation.screenshotPath) }
                    }
                    is AfterObservation.LimitReached ->
                        mutable.update { it.copy(status = after.reason, running = false, busy = false, pending = null) }
                    is AfterObservation.Stopped ->
                        mutable.update { it.copy(status = after.reason, running = false, busy = false, pending = null) }
                    is AfterObservation.Denied ->
                        mutable.update { it.copy(error = after.reason, busy = false) }
                    is AfterObservation.AskModel -> askModel(run, after.prompt, captured.observation)
                }
            }
        }
    }

    private fun askModel(run: SupervisedRun, prompt: String, observation: ScreenObservation) {
        mutable.update { it.copy(status = "Asking the model for one step…", beforePath = observation.screenshotPath) }
        when (val reply = runtime.ask.complete(prompt)) {
            is SupervisedAskResult.Failed -> {
                run.stop(reply.message)
                mutable.update { it.copy(error = reply.message, busy = false, running = false) }
            }
            is SupervisedAskResult.Text -> when (val planned = run.ingestModel(reply.reply, observation)) {
                is AfterPlan.AwaitingApproval -> {
                    log(planned.pending, "proposed", "waiting for owner", observation.screenshotPath, null)
                    mutable.update {
                        it.copy(
                            pending = planned.pending,
                            busy = false,
                            status = "Step ${planned.pending.index}: ${planned.pending.action.summary()}",
                            beforePath = observation.screenshotPath,
                        )
                    }
                }
                is AfterPlan.Finished -> mutable.update { it.copy(status = planned.reason, running = false, busy = false, pending = null) }
                is AfterPlan.HandBack -> {
                    logHandBack(planned.reason, observation.screenshotPath)
                    mutable.update { it.copy(status = planned.reason, running = false, busy = false, pending = null) }
                }
                is AfterPlan.Invalid -> mutable.update { it.copy(error = planned.reason, busy = false, status = "The model reply was not a single step. Tap Stop, then Start again.") }
                is AfterPlan.LimitReached -> mutable.update { it.copy(status = planned.reason, running = false, busy = false) }
                is AfterPlan.Stopped -> mutable.update { it.copy(status = planned.reason, running = false, busy = false) }
                is AfterPlan.Denied -> mutable.update { it.copy(error = planned.reason, busy = false) }
            }
        }
    }

    private fun log(pending: PendingStep, approval: String, result: String, before: String?, after: String?) {
        val receipt = SupervisedReceipt(
            runId = session?.runId.orEmpty(),
            stepIndex = pending.index,
            proposed = pending.action.summary(),
            approval = approval,
            result = result,
            beforeThumb = before.orEmpty(),
            afterThumb = after.orEmpty(),
            atMs = System.currentTimeMillis(),
        )
        runtime.stepLog.append(receipt)
        val type = when (approval) {
            "approved" -> AuditEventType.APPROVAL_APPROVED
            "denied" -> AuditEventType.APPROVAL_DENIED
            else -> AuditEventType.ACCESS_GRANTED
        }
        runtime.auditLog.record(AuditEvent(type, SUBJECT, "${receipt.proposed} | $approval | $result | before=${receipt.beforeThumb} | after=${receipt.afterThumb}"))
    }

    private fun logHandBack(reason: String, before: String?) {
        runtime.stepLog.append(
            SupervisedReceipt(
                runId = session?.runId.orEmpty(),
                stepIndex = (session?.stepsTaken ?: 0) + 1,
                proposed = "hand_back",
                approval = "handed_back",
                result = reason,
                beforeThumb = before.orEmpty(),
                afterThumb = "",
                atMs = System.currentTimeMillis(),
            ),
        )
        runtime.auditLog.record(AuditEvent(AuditEventType.ACCESS_DENIED, SUBJECT, reason))
    }

    private fun audit(type: AuditEventType, detail: String): Boolean =
        runtime.auditLog.record(AuditEvent(type, SUBJECT, detail))

    private companion object {
        const val SUBJECT = "supervised-phone-control"
    }
}

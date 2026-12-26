package ai.droidcommand.app.supervised

import ai.droidcommand.app.mode.NoOpRunStopNotifier
import ai.droidcommand.app.mode.RunStopNotifier
import ai.droidcommand.screen.supervised.AfterObservation
import ai.droidcommand.screen.supervised.AfterPlan
import ai.droidcommand.screen.supervised.ApproveDecision
import ai.droidcommand.screen.supervised.CaptureResult
import ai.droidcommand.screen.supervised.FirstStepCheckResult
import ai.droidcommand.screen.supervised.FirstStepMatchCheck
import ai.droidcommand.screen.supervised.ImportResult
import ai.droidcommand.screen.supervised.PendingStep
import ai.droidcommand.screen.supervised.PerformResult
import ai.droidcommand.screen.supervised.PhoneRecording
import ai.droidcommand.screen.supervised.RecordedStep
import ai.droidcommand.screen.supervised.RecordingCapture
import ai.droidcommand.screen.supervised.RecordingCodec
import ai.droidcommand.screen.supervised.ReplayDecision
import ai.droidcommand.screen.supervised.ReplayRun
import ai.droidcommand.screen.supervised.ScreenObservation
import ai.droidcommand.screen.supervised.SecretRedaction
import ai.droidcommand.screen.supervised.SupervisedDecision
import ai.droidcommand.screen.supervised.SupervisedReceipt
import ai.droidcommand.screen.supervised.SupervisedRun
import ai.droidcommand.security.AuditEvent
import ai.droidcommand.security.AuditEventType
import ai.droidcommand.security.EmergencyStop
import ai.droidcommand.security.StopRecord
import ai.droidcommand.security.StopSource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SupervisedUi(
    val enabled: Boolean = false,
    val previews: Boolean = false,
    val autoScroll: Boolean = false,
    val recordAndReplay: Boolean = false,
    val available: Boolean = false,
    val unavailable: String = "",
    val goal: String = "",
    val status: String = "",
    val error: String? = null,
    val pending: PendingStep? = null,
    val beforePath: String? = null,
    val afterPath: String? = null,
    val screenshotOmittedNotice: String? = null,
    val history: List<SupervisedReceipt> = emptyList(),
    val busy: Boolean = false,
    val running: Boolean = false,
    val saveName: String = "",
    val capturedCount: Int = 0,
    val canSave: Boolean = false,
    val recordings: List<PhoneRecording> = emptyList(),
    val replaySteps: List<RecordedStep> = emptyList(),
    val openedRecordingId: String? = null,
    val previewingReplay: Boolean = false,
    val screenCheck: FirstStepCheckResult? = null,
    val importJson: String = "",
    val exportJson: String? = null,
    val confirmDeleteId: String? = null,
    val renameId: String? = null,
    val renameText: String = "",
)

@HiltViewModel
class SupervisedViewModel @Inject constructor(
    private val runtime: SupervisedRuntime,
    private val emergencyStop: EmergencyStop,
    private val notifier: RunStopNotifier = NoOpRunStopNotifier,
) : ViewModel() {
    private val mutable = MutableStateFlow(SupervisedUi())
    val state: StateFlow<SupervisedUi> = mutable.asStateFlow()

    @Volatile
    private var work: Job? = null

    @Volatile
    private var session: SupervisedRun? = null

    @Volatile
    private var replay: ReplayRun? = null
    private val captured = mutableListOf<RecordedStep>()
    private val onEmergencyStop: (StopRecord) -> Unit = { record -> haltLocal(record) }

    init {
        emergencyStop.addListener(onEmergencyStop)
    }

    private val firstStepCheck = FirstStepMatchCheck(
        supervisedEnabled = { runtime.enabled() },
        recordAndReplayEnabled = { runtime.recordAndReplayEnabled() },
        accessAvailable = { runtime.access.isAvailable() },
        capture = { runtime.access.capture() },
    )

    @Volatile
    private var peekingForCheck = false

    @Volatile
    private var uiForeground = true

    init {
        refresh()
    }

    fun refresh() {
        val enabled = runtime.enabled()
        val available = runtime.access.isAvailable()
        mutable.update {
            it.copy(
                enabled = enabled,
                autoScroll = runtime.trustedAutonomyEnabled(),
                recordAndReplay = runtime.recordAndReplayEnabled(),
                available = available,
                unavailable = if (available) "" else runtime.access.unavailableMessage(),
                history = runtime.stepLog.all().asReversed(),
                recordings = runtime.recordings.all(),
                capturedCount = captured.size,
            )
        }
    }

    fun setPreviews(on: Boolean) {
        mutable.update { if (it.running || it.busy) it else it.copy(previews = on) }
    }

    private fun capture() = if (mutable.value.previews) runtime.access.capturePreview() else runtime.access.capture()

    private fun mayScroll() = runtime.trustedAutonomyEnabled() && StopOverlay.available()

    override fun onCleared() {
        emergencyStop.removeListener(onEmergencyStop)
        haltLocal(record = null)
        firstStepCheck.leaveForeground()
        super.onCleared()
    }

    /**
     * The match preview is only for the screen that is open. Leaving the
     * foreground expires it. A brief hide used to read the app underneath
     * does not count.
     */
    fun onUiForeground(foreground: Boolean) {
        uiForeground = foreground
        if (peekingForCheck) return
        if (foreground) {
            firstStepCheck.enterForeground()
        } else {
            firstStepCheck.leaveForeground()
            mutable.update { it.copy(screenCheck = null) }
        }
    }

    /**
     * Read-only. Does not tap, ask a model, start replay, or keep the dump.
     * Replay still re-checks and still needs Approve on every step.
     */
    fun checkCurrentScreen(id: String, hideApp: () -> Unit, showApp: () -> Unit) {
        if (work?.isCompleted == false) return
        work = viewModelScope.launch(Dispatchers.IO) {
            refresh()
            val recording = runtime.recordings.get(id)
            val canPeek = recording != null &&
                runtime.enabled() &&
                runtime.recordAndReplayEnabled() &&
                runtime.access.isAvailable()
            peekingForCheck = canPeek
            try {
                if (canPeek) {
                    firstStepCheck.enterForeground()
                    hideApp()
                    delay(700)
                }
                val result = firstStepCheck.check(recording)
                mutable.update {
                    it.copy(
                        openedRecordingId = id,
                        replaySteps = recording?.steps ?: it.replaySteps,
                        screenCheck = result,
                        error = null,
                    )
                }
            } finally {
                if (canPeek) showApp()
                peekingForCheck = false
            }
        }
    }

    fun setGoal(text: String) {
        mutable.update { it.copy(goal = text.take(500), error = null) }
    }

    fun setSaveName(text: String) {
        mutable.update { it.copy(saveName = text.take(RecordingCodec.MAX_NAME_CHARS)) }
    }

    fun setImportJson(text: String) {
        mutable.update { it.copy(importJson = text.take(RecordingCodec.MAX_BYTES)) }
    }

    fun start(hideApp: () -> Unit, showApp: () -> Unit) {
        if (work?.isCompleted == false) return
        work = viewModelScope.launch(Dispatchers.IO) {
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
            replay?.stop("Owner started a new run")
            replay = null
            captured.clear()
            val run = SupervisedRun(
                enabled = { runtime.enabled() },
                trustedAutonomy = ::mayScroll,
            )
            when (val started = run.start(ui.goal)) {
                is SupervisedDecision.Denied -> mutable.update { it.copy(error = started.reason, running = false) }
                SupervisedDecision.ReadScreen -> {
                    if (!isActive) return@launch
                    session = run
                    emergencyStop.beginRun(run.runId, "supervised")
                    notifier.show("Phone control")
                    if (runtime.trustedAutonomyEnabled()) StopOverlay.show { stop(StopSource.FLOATING) }
                    mutable.update {
                        it.copy(
                            running = true,
                            error = null,
                            pending = null,
                            status = "Reading the screen…",
                            busy = true,
                            canSave = false,
                            beforePath = null,
                            afterPath = null,
                            capturedCount = 0,
                            previewingReplay = false,
                            replaySteps = emptyList(),
                            openedRecordingId = null,
                            screenCheck = null,
                        )
                    }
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
        if (replay != null) {
            approveReplay(hideApp, showApp)
            return
        }
        val pending = mutable.value.pending ?: return
        if (work?.isCompleted == false) return
        work = viewModelScope.launch(Dispatchers.IO) {
            val run = session ?: return@launch
            if (run.pending !== pending) return@launch
            when (val decision = run.approve(pending.id)) {
                is ApproveDecision.Denied -> {
                    StopOverlay.hide()
                    log(pending, "denied", decision.reason, pending.observation.screenshotPath, null)
                    mutable.update { it.copy(error = decision.reason, pending = null, running = run.pending != null, busy = false) }
                }
                is ApproveDecision.Run -> {
                    mutable.update { it.copy(busy = true, status = "Running the approved step…", error = null) }
                    if (!audit(AuditEventType.APPROVAL_APPROVED, pending.action.auditSummary())) {
                        StopOverlay.hide()
                        run.stop("The activity log is full.")
                        mutable.update { it.copy(error = "The activity log is full. Nothing was tapped.", busy = false, running = false, pending = null) }
                        return@launch
                    }
                    hideApp()
                    try {
                        delay(700)
                        val performed = runtime.executor.execute(decision.pending) {
                            isActive && session === run && runtime.enabled() &&
                                run.isLive(run.runId) && emergencyStop.allowDispatch(run.runId)
                        }
                        delay(400)
                        when (performed) {
                            is PerformResult.Failed -> {
                                StopOverlay.hide()
                                log(pending, "approved", performed.reason, pending.observation.screenshotPath, null)
                                run.executed(false, performed.reason)
                                mutable.update { it.copy(error = performed.reason, busy = false, running = false, pending = null) }
                            }
                            is PerformResult.Ok -> {
                                log(pending, "approved", performed.detail, pending.observation.screenshotPath, performed.afterPath)
                                RecordingCapture.fromApproved(
                                    decision.pending,
                                    pending.observation.screenshotPath.orEmpty(),
                                    performed.afterPath.orEmpty(),
                                )?.let { captured += it }
                                when (val next = run.executed(true, performed.detail)) {
                                    SupervisedDecision.ReadScreen -> {
                                        mutable.update {
                                            it.copy(
                                                afterPath = performed.afterPath,
                                                pending = null,
                                                status = "Reading the screen…",
                                                capturedCount = captured.size,
                                            )
                                        }
                                        readAndPropose(run)
                                    }
                                    is SupervisedDecision.LimitReached ->
                                        finishControl(next.reason, performed.afterPath)
                                    is SupervisedDecision.Stopped ->
                                        finishControl(next.reason, performed.afterPath)
                                    is SupervisedDecision.Denied ->
                                        mutable.update { it.copy(error = next.reason, busy = false, pending = null, capturedCount = captured.size) }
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

    fun stop() = stop(StopSource.ON_SCREEN)

    fun stop(source: StopSource) {
        if (session != null || replay != null || work?.isActive == true) {
            emergencyStop.stop(source)
            return
        }
        haltLocal(record = null)
    }

    private fun haltLocal(record: StopRecord?) {
        work?.cancel()
        StopOverlay.hide()
        notifier.hide()
        val reason = record?.reason ?: "Owner stopped"
        val hadRun = session != null || replay != null
        session?.let { run ->
            emergencyStop.endRun(run.runId)
            run.stop(reason)
        }
        session = null
        replay?.stop(reason)
        replay = null
        mutable.update {
            it.copy(
                running = false,
                busy = false,
                pending = null,
                status = "Stopped.",
                previewingReplay = false,
                screenCheck = null,
                canSave = runtime.recordAndReplayEnabled() && captured.isNotEmpty(),
                capturedCount = captured.size,
                saveName = it.saveName.ifBlank { it.goal.take(RecordingCodec.MAX_NAME_CHARS) },
            )
        }
        if (record == null && hadRun) {
            runtime.auditLog.record(AuditEvent(AuditEventType.RUN_STOPPED, SUBJECT, reason))
        }
    }

    fun saveRecording() {
        if (!runtime.recordAndReplayEnabled()) {
            mutable.update { it.copy(error = "Turn on Record and replay under Advanced → Built-in features.") }
            return
        }
        if (captured.isEmpty()) {
            mutable.update { it.copy(error = "There are no steps to save. Finish a supervised run first.") }
            return
        }
        val name = mutable.value.saveName.trim().ifBlank { mutable.value.goal.trim() }.ifBlank { "Recording" }
        val recording = PhoneRecording(
            id = "rec-${System.currentTimeMillis()}",
            name = name.take(RecordingCodec.MAX_NAME_CHARS),
            goal = mutable.value.goal,
            createdAtMs = System.currentTimeMillis(),
            sourceRunId = session?.runId.orEmpty(),
            enabled = true,
            imported = false,
            steps = captured.toList().mapIndexed { i, step -> step.copy(index = i + 1) },
        )
        runtime.recordings.save(recording)
        runtime.auditLog.record(AuditEvent(AuditEventType.ACCESS_GRANTED, REPLAY_SUBJECT, "Saved recording ${recording.id} (${recording.steps.size} steps)"))
        captured.clear()
        mutable.update {
            it.copy(
                canSave = false,
                capturedCount = 0,
                status = "Saved “${recording.name}” on this phone.",
                recordings = runtime.recordings.all(),
            )
        }
    }

    fun beginReplay(id: String) {
        val recording = runtime.recordings.get(id) ?: return
        mutable.update {
            it.selectedHint(recording).copy(
                openedRecordingId = recording.id,
                previewingReplay = false,
                screenCheck = null,
                error = if (!recording.enabled) {
                    "This recording is off. Look at the steps below, then turn it on before replaying."
                } else {
                    null
                },
            )
        }
    }

    private fun SupervisedUi.selectedHint(recording: PhoneRecording): SupervisedUi = copy(
        status = "Recording “${recording.name}”: ${recording.steps.size} steps.",
        replaySteps = recording.steps,
    )

    fun startReplay(id: String) {
        if (work?.isCompleted == false) return
        work = viewModelScope.launch(Dispatchers.IO) {
            refresh()
            if (!runtime.recordAndReplayEnabled()) {
                mutable.update { it.copy(error = "Turn on Supervised phone control and Record and replay first.") }
                return@launch
            }
            if (!runtime.access.isAvailable()) {
                mutable.update { it.copy(error = runtime.access.unavailableMessage(), available = false) }
                return@launch
            }
            val recording = runtime.recordings.get(id) ?: run {
                mutable.update { it.copy(error = "That recording is gone.") }
                return@launch
            }
            StopOverlay.hide()
            session?.stop("Owner started a replay")
            session = null
            val run = ReplayRun(enabled = { runtime.recordAndReplayEnabled() })
            when (val started = run.start(recording)) {
                is ReplayDecision.Denied -> mutable.update { it.copy(error = started.reason) }
                is ReplayDecision.ShowSteps -> {
                    replay = run
                    mutable.update {
                        it.copy(
                            openedRecordingId = recording.id,
                            replaySteps = started.steps,
                            previewingReplay = true,
                            screenCheck = null,
                            running = true,
                            pending = null,
                            error = null,
                            status = "Check every step, then tap Replay. You will still approve each one.",
                            busy = false,
                        )
                    }
                }
                ReplayDecision.ReadScreen, is ReplayDecision.Finished, is ReplayDecision.Stopped ->
                    mutable.update { it.copy(error = "Unexpected replay start.") }
            }
        }
    }

    fun confirmReplay(hideApp: () -> Unit, showApp: () -> Unit) {
        if (work?.isCompleted == false) return
        work = viewModelScope.launch(Dispatchers.IO) {
            val run = replay ?: return@launch
            when (val next = run.confirmPreview()) {
                ReplayDecision.ReadScreen -> {
                    mutable.update {
                        it.copy(
                            previewingReplay = false,
                            screenCheck = null,
                            busy = true,
                            status = "Reading the screen…",
                            error = null,
                        )
                    }
                    hideApp()
                    try {
                        delay(700)
                        replayRead(run)
                    } finally {
                        showApp()
                    }
                }
                is ReplayDecision.Denied -> mutable.update { it.copy(error = next.reason, busy = false) }
                is ReplayDecision.Stopped -> mutable.update { it.copy(status = next.reason, running = false, busy = false, previewingReplay = false) }
                is ReplayDecision.ShowSteps, is ReplayDecision.Finished -> Unit
            }
        }
    }

    fun setRecordingEnabled(id: String, enabled: Boolean) {
        runtime.recordings.setEnabled(id, enabled)
        refresh()
    }

    fun requestDelete(id: String) {
        mutable.update { it.copy(confirmDeleteId = id) }
    }

    fun dismissDelete() {
        mutable.update { it.copy(confirmDeleteId = null) }
    }

    fun confirmDelete() {
        val id = mutable.value.confirmDeleteId ?: return
        runtime.recordings.delete(id)
        runtime.auditLog.record(AuditEvent(AuditEventType.ACCESS_DENIED, REPLAY_SUBJECT, "Deleted recording $id"))
        mutable.update {
            it.copy(
                confirmDeleteId = null,
                recordings = runtime.recordings.all(),
                replaySteps = emptyList(),
                openedRecordingId = null,
                previewingReplay = false,
                screenCheck = null,
                status = "Recording deleted.",
            )
        }
    }

    fun beginRename(id: String) {
        val current = runtime.recordings.get(id) ?: return
        mutable.update { it.copy(renameId = id, renameText = current.name) }
    }

    fun setRenameText(text: String) {
        mutable.update { it.copy(renameText = text.take(RecordingCodec.MAX_NAME_CHARS)) }
    }

    fun confirmRename() {
        val id = mutable.value.renameId ?: return
        runtime.recordings.rename(id, mutable.value.renameText)
        mutable.update { it.copy(renameId = null, renameText = "", recordings = runtime.recordings.all()) }
    }

    fun dismissRename() {
        mutable.update { it.copy(renameId = null, renameText = "") }
    }

    fun exportRecording(id: String) {
        mutable.update { it.copy(exportJson = runtime.recordings.exportJson(id)) }
    }

    fun dismissExport() {
        mutable.update { it.copy(exportJson = null) }
    }

    fun importRecording() {
        if (!runtime.recordAndReplayEnabled()) {
            mutable.update { it.copy(error = "Turn on Record and replay first.") }
            return
        }
        val json = mutable.value.importJson
        when (val result = runtime.recordings.importJson(json, "rec-${System.currentTimeMillis()}")) {
            is ImportResult.Rejected -> mutable.update { it.copy(error = result.reason) }
            is ImportResult.Ok -> {
                runtime.auditLog.record(
                    AuditEvent(AuditEventType.ACCESS_GRANTED, REPLAY_SUBJECT, "Imported recording ${result.recording.id} (off until you turn it on)"),
                )
                mutable.update {
                    it.copy(
                        importJson = "",
                        recordings = runtime.recordings.all(),
                        replaySteps = result.recording.steps,
                        openedRecordingId = result.recording.id,
                        screenCheck = null,
                        error = null,
                        status = "Imported “${result.recording.name}” (off). Check the steps, then turn it on before first use.",
                    )
                }
            }
        }
    }

    private fun approveReplay(hideApp: () -> Unit, showApp: () -> Unit) {
        val pending = mutable.value.pending ?: return
        if (work?.isCompleted == false) return
        work = viewModelScope.launch(Dispatchers.IO) {
            val run = replay ?: return@launch
            if (run.pending !== pending) return@launch
            when (val decision = run.approve(pending.id)) {
                is ApproveDecision.Denied -> {
                    logReplay(pending, "denied", decision.reason, pending.observation.screenshotPath, null)
                    mutable.update { it.copy(error = decision.reason, pending = null, running = false, busy = false) }
                }
                is ApproveDecision.Run -> {
                    mutable.update { it.copy(busy = true, status = "Running the approved step…", error = null) }
                    if (!audit(AuditEventType.APPROVAL_APPROVED, "replay ${pending.action.auditSummary()}")) {
                        StopOverlay.hide()
                        run.stop("The activity log is full.")
                        mutable.update { it.copy(error = "The activity log is full. Nothing was tapped.", busy = false, running = false, pending = null) }
                        return@launch
                    }
                    hideApp()
                    try {
                        delay(700)
                        val performed = runtime.executor.execute(decision.pending) {
                            isActive && replay === run && runtime.recordAndReplayEnabled()
                        }
                        delay(400)
                        when (performed) {
                            is PerformResult.Failed -> {
                                logReplay(pending, "approved", performed.reason, pending.observation.screenshotPath, null)
                                run.executed(false, performed.reason)
                                mutable.update { it.copy(error = performed.reason, busy = false, running = false, pending = null) }
                            }
                            is PerformResult.Ok -> {
                                logReplay(pending, "approved", performed.detail, pending.observation.screenshotPath, performed.afterPath)
                                when (val next = run.executed(true, performed.detail)) {
                                    ReplayDecision.ReadScreen -> {
                                        mutable.update { it.copy(afterPath = performed.afterPath, pending = null, status = "Reading the screen…") }
                                        replayRead(run)
                                    }
                                    is ReplayDecision.Finished ->
                                        mutable.update { it.copy(status = next.reason, running = false, busy = false, pending = null, afterPath = performed.afterPath) }
                                    is ReplayDecision.Stopped ->
                                        mutable.update { it.copy(status = next.reason, running = false, busy = false, pending = null) }
                                    is ReplayDecision.Denied ->
                                        mutable.update { it.copy(error = next.reason, busy = false, pending = null) }
                                    is ReplayDecision.ShowSteps -> Unit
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

    private fun finishControl(reason: String, afterPath: String?, omitted: String? = null) {
        StopOverlay.hide()
        notifier.hide()
        session?.runId?.let { emergencyStop.endRun(it) }
        mutable.update {
            it.copy(
                status = reason,
                running = false,
                busy = false,
                pending = null,
                afterPath = afterPath,
                screenshotOmittedNotice = omitted ?: it.screenshotOmittedNotice,
                capturedCount = captured.size,
                canSave = runtime.recordAndReplayEnabled() && captured.isNotEmpty(),
                saveName = it.saveName.ifBlank { it.goal.take(RecordingCodec.MAX_NAME_CHARS) },
            )
        }
    }

    private fun readAndPropose(run: SupervisedRun) {
        if (session !== run) return
        val capturedScreen = capture()
        if (session !== run) return
        when (capturedScreen) {
            is CaptureResult.Failed -> {
                run.stop(capturedScreen.reason)
                StopOverlay.hide()
                mutable.update { it.copy(error = capturedScreen.reason, busy = false, running = false, pending = null) }
            }
            is CaptureResult.Ok -> {
                when (val after = run.ingestObservation(capturedScreen.observation)) {
                    is AfterObservation.HandBack -> {
                        val safe = SecretRedaction.protectObservation(capturedScreen.observation)
                        logHandBack(after.reason, safe.screenshotPath)
                        finishControl(after.reason, safe.screenshotPath, safe.screenshotOmittedNotice)
                    }
                    is AfterObservation.LimitReached -> finishControl(after.reason, null)
                    is AfterObservation.Stopped -> finishControl(after.reason, null)
                    is AfterObservation.Denied ->
                        mutable.update { it.copy(error = after.reason, busy = false) }
                    is AfterObservation.AskModel -> askModel(run, after.prompt, after.observation)
                    is AfterObservation.AwaitingApproval ->
                        mutable.update { it.copy(error = "Unexpected replay card during a supervised run.", busy = false) }
                }
            }
        }
    }

    private fun replayRead(run: ReplayRun) {
        if (replay !== run) return
        val capturedScreen = capture()
        if (replay !== run) return
        when (capturedScreen) {
            is CaptureResult.Failed -> {
                // Fails closed; uses the expected-result reason when a check was waiting.
                val stopped = run.screenUnavailable(capturedScreen.reason)
                val shown = (stopped as? ReplayDecision.Stopped)?.reason ?: capturedScreen.reason
                StopOverlay.hide()
                mutable.update { it.copy(error = shown, busy = false, running = false, pending = null) }
            }
            is CaptureResult.Ok -> {
                when (val after = run.ingestObservation(capturedScreen.observation)) {
                    is AfterObservation.AwaitingApproval -> {
                        val safe = SecretRedaction.protectObservation(capturedScreen.observation)
                        logReplay(after.pending, "proposed", "waiting for owner", safe.screenshotPath, null)
                        mutable.update {
                            it.copy(
                                pending = after.pending,
                                busy = false,
                                status = "Step ${after.pending.index}: ${after.pending.action.auditSummary()}",
                                beforePath = safe.screenshotPath,
                                screenshotOmittedNotice = safe.screenshotOmittedNotice,
                            )
                        }
                    }
                    is AfterObservation.HandBack -> {
                        val safe = SecretRedaction.protectObservation(capturedScreen.observation)
                        logReplayHandBack(after.reason, safe.screenshotPath)
                        mutable.update {
                            it.copy(
                                status = after.reason,
                                running = false,
                                busy = false,
                                pending = null,
                                beforePath = safe.screenshotPath,
                                screenshotOmittedNotice = safe.screenshotOmittedNotice,
                            )
                        }
                    }
                    is AfterObservation.Stopped ->
                        mutable.update { it.copy(status = after.reason, running = false, busy = false, pending = null) }
                    is AfterObservation.LimitReached ->
                        mutable.update { it.copy(status = after.reason, running = false, busy = false, pending = null) }
                    is AfterObservation.Denied ->
                        mutable.update { it.copy(error = after.reason, busy = false) }
                    is AfterObservation.AskModel ->
                        mutable.update { it.copy(error = "Replay does not call a model.", busy = false, running = false) }
                }
            }
        }
    }

    private fun askModel(run: SupervisedRun, prompt: String, observation: ScreenObservation) {
        mutable.update {
            it.copy(
                status = "Asking the model for one step…",
                beforePath = observation.screenshotPath,
                screenshotOmittedNotice = observation.screenshotOmittedNotice,
            )
        }
        if (session !== run || !run.isLive(run.runId) || !emergencyStop.acceptModelReply(run.runId)) return
        if (!runtime.enabled()) return finishControl("Phone control is off.", null)
        val reply = runtime.ask.complete(prompt)
        if (session !== run || !run.isLive(run.runId) || !emergencyStop.acceptModelReply(run.runId)) return
        when (reply) {
            is SupervisedAskResult.Failed -> {
                run.stop(reply.message)
                StopOverlay.hide()
                mutable.update { it.copy(error = reply.message, busy = false, running = false) }
            }
            is SupervisedAskResult.Text -> when (val planned = run.ingestModel(reply.reply, observation)) {
                is AfterPlan.AwaitingApproval -> {
                    log(planned.pending, "proposed", "waiting for owner", observation.screenshotPath, null)
                    mutable.update {
                        it.copy(
                            pending = planned.pending,
                            busy = false,
                            status = "Step ${planned.pending.index}: ${planned.pending.action.auditSummary()}",
                            beforePath = observation.screenshotPath,
                            screenshotOmittedNotice = observation.screenshotOmittedNotice,
                        )
                    }
                }
                is AfterPlan.AutoRun -> autoRun(run, planned.pending, planned.reason)
                is AfterPlan.Finished -> finishControl(planned.reason, null)
                is AfterPlan.HandBack -> {
                    logHandBack("Model returned control to owner.", observation.screenshotPath)
                    finishControl(planned.reason, null)
                }
                is AfterPlan.Invalid -> finishControl(planned.reason, null)
                is AfterPlan.LimitReached -> finishControl(planned.reason, null)
                is AfterPlan.Stopped -> finishControl(planned.reason, null)
                is AfterPlan.Denied -> finishControl(planned.reason, null)
            }
        }
    }

    /**
     * Trusted autonomy: [SupervisedRun] graded this step LOW and already moved it to Executing. The app stays
     * hidden, the step is recorded as "auto" in the step log and audit log, then the next screen is read.
     * The floating Stop button ([StopOverlay]) or the in-app Stop ends the run before the next step.
     */
    private fun autoRun(run: SupervisedRun, pending: PendingStep, reason: String) {
        if (session !== run) return
        mutable.update { it.copy(status = "Step ${pending.index} (auto): ${pending.action.auditSummary()}", pending = null, error = null) }
        if (!audit(AuditEventType.ACCESS_GRANTED, "auto (trusted autonomy): ${pending.action.auditSummary()} | $reason")) {
            run.stop("The activity log is full.")
            finishControl("The activity log is full. Nothing was tapped.", null)
            return
        }
        val performed = runtime.executor.execute(pending, automatic = true) {
            session === run && mayScroll() && work?.isActive == true &&
                run.isLive(run.runId) && emergencyStop.allowDispatch(run.runId)
        }
        if (session !== run) return
        Thread.sleep(AUTO_SETTLE_MS)
        if (session !== run) return
        when (performed) {
            is PerformResult.Failed -> {
                log(pending, "auto", performed.reason, pending.observation.screenshotPath, null)
                run.executed(false, performed.reason)
                mutable.update { it.copy(error = performed.reason) }
                finishControl(performed.reason, null)
            }
            is PerformResult.Ok -> {
                log(pending, "auto", performed.detail, pending.observation.screenshotPath, performed.afterPath)
                RecordingCapture.fromApproved(
                    pending,
                    pending.observation.screenshotPath.orEmpty(),
                    performed.afterPath.orEmpty(),
                )?.let { captured += it }
                when (val next = run.executed(true, performed.detail)) {
                    SupervisedDecision.ReadScreen -> {
                        mutable.update { it.copy(afterPath = performed.afterPath, status = "Reading the screen…", capturedCount = captured.size) }
                        readAndPropose(run)
                    }
                    is SupervisedDecision.LimitReached -> finishControl(next.reason, performed.afterPath)
                    is SupervisedDecision.Stopped -> finishControl(next.reason, performed.afterPath)
                    is SupervisedDecision.Denied -> finishControl(next.reason, performed.afterPath)
                }
            }
        }
    }

    private fun log(pending: PendingStep, approval: String, result: String, before: String?, after: String?) {
        writeReceipt(
            session?.runId.orEmpty(),
            pending,
            approval,
            result,
            safeThumb(pending.observation, before),
            after,
            SUBJECT,
        )
    }

    private fun logReplay(pending: PendingStep, approval: String, result: String, before: String?, after: String?) {
        writeReceipt(
            replay?.runId.orEmpty(),
            pending,
            approval,
            result,
            safeThumb(pending.observation, before),
            after,
            REPLAY_SUBJECT,
        )
    }

    private fun safeThumb(observation: ScreenObservation, path: String?): String? =
        if (SecretRedaction.mustOmitScreenshot(observation)) null else path

    private fun writeReceipt(
        runId: String,
        pending: PendingStep,
        approval: String,
        result: String,
        before: String?,
        after: String?,
        subject: String,
    ) {
        val receipt = SupervisedReceipt(
            runId = runId,
            stepIndex = pending.index,
            proposed = SecretRedaction.redactText(pending.action.auditSummary()),
            approval = approval,
            result = SecretRedaction.redactText(result),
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
        runtime.auditLog.record(AuditEvent(type, subject, "${receipt.proposed} | $approval | ${receipt.result}"))
    }

    private fun logHandBack(reason: String, before: String?) {
        runtime.stepLog.append(
            SupervisedReceipt(
                runId = session?.runId.orEmpty(),
                stepIndex = (session?.stepsTaken ?: 0) + 1,
                proposed = "hand_back",
                approval = "handed_back",
                result = SecretRedaction.redactText(reason),
                beforeThumb = before.orEmpty(),
                afterThumb = "",
                atMs = System.currentTimeMillis(),
            ),
        )
        runtime.auditLog.record(AuditEvent(AuditEventType.ACCESS_DENIED, SUBJECT, SecretRedaction.redactText(reason)))
    }

    private fun logReplayHandBack(reason: String, before: String?) {
        runtime.stepLog.append(
            SupervisedReceipt(
                runId = replay?.runId.orEmpty(),
                stepIndex = (replay?.stepsTaken ?: 0) + 1,
                proposed = "hand_back",
                approval = "handed_back",
                result = SecretRedaction.redactText(reason),
                beforeThumb = before.orEmpty(),
                afterThumb = "",
                atMs = System.currentTimeMillis(),
            ),
        )
        runtime.auditLog.record(AuditEvent(AuditEventType.ACCESS_DENIED, REPLAY_SUBJECT, SecretRedaction.redactText(reason)))
    }

    private fun audit(type: AuditEventType, detail: String): Boolean =
        runtime.auditLog.record(AuditEvent(type, SUBJECT, detail))

    private companion object {
        const val SUBJECT = "supervised-phone-control"
        const val REPLAY_SUBJECT = "record-and-replay"

        /** Pause after an auto-run step so the next app screen can settle before it is read. */
        const val AUTO_SETTLE_MS = 900L
    }
}

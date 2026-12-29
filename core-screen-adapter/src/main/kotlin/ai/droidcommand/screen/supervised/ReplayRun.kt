package ai.droidcommand.screen.supervised

/**
 * Replays a [PhoneRecording] with no AI model. The owner must see every step
 * first, then approve **each** step on the same card as supervised control.
 * There is no auto-run, batch approve, background, or scheduled replay.
 */
class ReplayRun(
    private val enabled: () -> Boolean,
    private val stepTimeoutMs: Long = SupervisedLimits.STEP_TIMEOUT_MS,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    var state: ReplayState = ReplayState.Idle
        private set
    var recording: PhoneRecording? = null
        private set
    var runId: String = ""
        private set
    var stepsTaken: Int = 0
        private set

    /** Step that just ran and whose optional expected result is waiting for the next screen read. */
    private var checkingStep: RecordedStep? = null

    /** Last expected-result check outcome, for logs. Never holds screen text. */
    var lastExpectedResult: ExpectedResultCheck.Result? = null
        private set

    /** True while replay is waiting to read the screen after a step that has an expected result. */
    val awaitingExpectedResult: Boolean
        get() = checkingStep != null && state is ReplayState.Reading

    val pending: PendingStep?
        get() = (state as? ReplayState.AwaitingApproval)?.pending

    fun start(recording: PhoneRecording): ReplayDecision {
        if (state is ReplayState.AwaitingApproval || state is ReplayState.Reading || state is ReplayState.Previewing) {
            return ReplayDecision.Denied("A replay is already waiting. Stop it first.")
        }
        if (!enabled()) {
            return ReplayDecision.Denied(
                "Record and replay is off. Turn on Supervised phone control and Record and replay under Advanced → Built-in features.",
            )
        }
        if (!recording.enabled) {
            return ReplayDecision.Denied(
                "This recording is off. Look at the steps, then turn it on before replaying.",
            )
        }
        if (recording.steps.isEmpty()) return ReplayDecision.Denied("This recording has no steps.")
        this.recording = recording
        runId = "replay-${nowMs()}"
        stepsTaken = 0
        checkingStep = null
        lastExpectedResult = null
        state = ReplayState.Previewing(recording)
        return ReplayDecision.ShowSteps(recording.steps)
    }

    /** Owner has seen the whole list and tapped Replay. */
    fun confirmPreview(): ReplayDecision {
        if (!enabled()) return stopAs("The switch was turned off.")
        val current = state as? ReplayState.Previewing
            ?: return ReplayDecision.Denied("Show the step list first.")
        if (current.recording.steps.isEmpty()) return ReplayDecision.Denied("This recording has no steps.")
        state = ReplayState.Reading(deadlineMs = nowMs() + stepTimeoutMs)
        return ReplayDecision.ReadScreen
    }

    fun ingestObservation(observation: ScreenObservation): AfterObservation {
        if (!enabled()) return stopAfter("The switch was turned off.")
        val current = state
        if (current is ReplayState.Stopped || current is ReplayState.Done ||
            current is ReplayState.HandedBack || current is ReplayState.Mismatch
        ) {
            return AfterObservation.Stopped(current.message())
        }
        if (current is ReplayState.Previewing) {
            return AfterObservation.Denied("Show the step list and tap Replay first. Nothing was tapped.")
        }
        if (current !is ReplayState.Reading) {
            return AfterObservation.Denied("No replay is waiting for a screen.")
        }
        if (nowMs() > current.deadlineMs) {
            return stopAfter("This step timed out.")
        }
        val rec = recording ?: return stopAfter("No recording is loaded.")
        checkingStep?.let { done ->
            checkingStep = null
            val expect = done.expect
            val result = if (expect == null) {
                ExpectedResultCheck.screenUnavailable()
            } else {
                ExpectedResultCheck.evaluate(expect, observation)
            }
            lastExpectedResult = result
            if (!result.passed) {
                state = ReplayState.Mismatch(result.reason)
                return AfterObservation.HandBack(result.reason)
            }
        }
        if (stepsTaken >= rec.steps.size) {
            val msg = "Replay finished."
            state = ReplayState.Done(msg)
            return AfterObservation.LimitReached(rec.steps.size, msg)
        }
        HandBackDetector.inspect(observation)?.let { finding ->
            state = ReplayState.HandedBack(finding.reason)
            return AfterObservation.HandBack(finding.reason)
        }
        val recorded = rec.steps[stepsTaken]
        val matched: LabeledElement? = if (recorded.kind == RecordedKind.TAP) {
            when (val match = ElementMatcher.match(recorded.target, observation)) {
                is ElementMatcher.Result.Hit -> match.element
                is ElementMatcher.Result.Miss -> {
                    state = ReplayState.Mismatch(match.reason)
                    return AfterObservation.HandBack(match.reason)
                }
                is ElementMatcher.Result.Ambiguous -> {
                    state = ReplayState.Mismatch(match.reason)
                    return AfterObservation.HandBack(match.reason)
                }
            }
        } else {
            null
        }
        if (recorded.kind == RecordedKind.TYPE) {
            if (SecretRedaction.mustOmit(recorded.text.orEmpty(), observation)) {
                val msg = "Refusing to type a password, code, or card number. Do this step yourself."
                state = ReplayState.HandedBack(msg)
                return AfterObservation.HandBack(msg)
            }
        }
        val action = recorded.toAction(matched)
            ?: run {
                val msg = "This step cannot be replayed. Do it yourself."
                state = ReplayState.Mismatch(msg)
                return AfterObservation.HandBack(msg)
            }
        HandBackDetector.inspectAction(action, observation)?.let { finding ->
            state = ReplayState.HandedBack(finding.reason)
            return AfterObservation.HandBack(finding.reason)
        }
        val pending = PendingStep(
            id = "replay-step-${stepsTaken + 1}",
            index = stepsTaken + 1,
            action = action,
            observation = observation,
            proposedAtMs = nowMs(),
        )
        state = ReplayState.AwaitingApproval(pending)
        return AfterObservation.AwaitingApproval(pending)
    }

    /**
     * Same owner tap as supervised control. [stepId] must be the pending card.
     */
    fun approve(stepId: String): ApproveDecision {
        if (!enabled()) return ApproveDecision.Denied("The switch was turned off.")
        if (state is ReplayState.Previewing) {
            return ApproveDecision.Denied("Show the step list and tap Replay first. Nothing was tapped.")
        }
        val pending = (state as? ReplayState.AwaitingApproval)?.pending
            ?: return ApproveDecision.Denied("There is no step waiting for approval.")
        if (pending.id != stepId) return ApproveDecision.Denied("That is not the current step.")
        if (nowMs() > pending.proposedAtMs + stepTimeoutMs) {
            state = ReplayState.Stopped("This step timed out before you approved it.")
            return ApproveDecision.Denied("This step timed out.")
        }
        HandBackDetector.inspectAction(pending.action, pending.observation)?.let { finding ->
            state = ReplayState.HandedBack(finding.reason)
            return ApproveDecision.Denied(finding.reason)
        }
        if (pending.action is PhoneAction.Tap) {
            val recorded = recording?.steps?.getOrNull(stepsTaken)
            when (val match = ElementMatcher.match(recorded?.target, pending.observation)) {
                is ElementMatcher.Result.Hit -> Unit
                is ElementMatcher.Result.Miss -> {
                    state = ReplayState.Mismatch(match.reason)
                    return ApproveDecision.Denied(match.reason)
                }
                is ElementMatcher.Result.Ambiguous -> {
                    state = ReplayState.Mismatch(match.reason)
                    return ApproveDecision.Denied(match.reason)
                }
            }
        }
        state = ReplayState.Executing(pending)
        return ApproveDecision.Run(pending)
    }

    fun executed(success: Boolean, detail: String): ReplayDecision {
        val executing = state as? ReplayState.Executing
            ?: return ReplayDecision.Denied("No step was running.")
        stepsTaken += 1
        if (!success) {
            state = ReplayState.Stopped(detail)
            return ReplayDecision.Stopped(detail)
        }
        val rec = recording
        val justDone = rec?.steps?.getOrNull(stepsTaken - 1)
        if (justDone?.expect != null) {
            // Read the screen once more so the expected result can be checked,
            // even after the last step. Nothing is tapped by this read.
            checkingStep = justDone
            state = ReplayState.Reading(deadlineMs = nowMs() + stepTimeoutMs)
            return ReplayDecision.ReadScreen
        }
        checkingStep = null
        if (rec == null || stepsTaken >= rec.steps.size) {
            val msg = "Replay finished (${executing.pending.index} steps)."
            state = ReplayState.Done(msg)
            return ReplayDecision.Finished(msg)
        }
        state = ReplayState.Reading(deadlineMs = nowMs() + stepTimeoutMs)
        return ReplayDecision.ReadScreen
    }

    /**
     * The screen could not be read after a step (no screen access or capture
     * failed). If that step had an expected result, the check fails closed.
     */
    fun screenUnavailable(reason: String): ReplayDecision {
        if (checkingStep != null) {
            checkingStep = null
            val result = ExpectedResultCheck.screenUnavailable()
            lastExpectedResult = result
            state = ReplayState.Mismatch(result.reason)
            return ReplayDecision.Stopped(result.reason)
        }
        return stop(reason)
    }

    fun stop(reason: String = "Owner stopped"): ReplayDecision {
        checkingStep = null
        state = ReplayState.Stopped(reason)
        return ReplayDecision.Stopped(reason)
    }

    private fun stopAs(reason: String): ReplayDecision {
        state = ReplayState.Stopped(reason)
        return ReplayDecision.Stopped(reason)
    }

    private fun stopAfter(reason: String): AfterObservation {
        state = ReplayState.Stopped(reason)
        return AfterObservation.Stopped(reason)
    }
}

sealed class ReplayState {
    object Idle : ReplayState()
    data class Previewing(val recording: PhoneRecording) : ReplayState()
    data class Reading(val deadlineMs: Long) : ReplayState()
    data class AwaitingApproval(val pending: PendingStep) : ReplayState()
    data class Executing(val pending: PendingStep) : ReplayState()
    data class Done(val reason: String) : ReplayState()
    data class HandedBack(val reason: String) : ReplayState()
    data class Mismatch(val reason: String) : ReplayState()
    data class Stopped(val reason: String) : ReplayState()

    fun message(): String = when (this) {
        Idle -> "Idle"
        is Previewing -> "Review ${recording.steps.size} steps"
        is Reading -> "Reading the screen"
        is AwaitingApproval -> pending.action.summary()
        is Executing -> "Running ${pending.action.summary()}"
        is Done -> reason
        is HandedBack -> reason
        is Mismatch -> reason
        is Stopped -> reason
    }
}

sealed class ReplayDecision {
    data class ShowSteps(val steps: List<RecordedStep>) : ReplayDecision()
    object ReadScreen : ReplayDecision()
    data class Finished(val reason: String) : ReplayDecision()
    data class Denied(val reason: String) : ReplayDecision()
    data class Stopped(val reason: String) : ReplayDecision()
}

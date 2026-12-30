package ai.droidcommand.screen.supervised

/**
 * One owner-driven run. Nothing executes until [approve] is called for the
 * current pending step. There is no batch approve and no resume after a stop.
 *
 * Trusted autonomy: when [trustedAutonomy] returns true (the owner's separate, default-off switch), a step that
 * [StepRiskClassifier] grades [StepRisk.LOW] is returned as [AfterPlan.AutoRun] and moves straight to Executing.
 * At most [maxAutoStepsInARow] steps run that way before the owner must tap once. [HandBackDetector] always runs
 * first, so a hand-back is never turned into an auto-run. With the switch off the behaviour is unchanged.
 */
class SupervisedRun(
    private val enabled: () -> Boolean,
    private val maxSteps: Int = SupervisedLimits.MAX_STEPS,
    private val stepTimeoutMs: Long = SupervisedLimits.STEP_TIMEOUT_MS,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val trustedAutonomy: () -> Boolean = { false },
    private val maxAutoStepsInARow: Int = StepRiskClassifier.MAX_AUTO_STEPS_IN_A_ROW,
) {
    private val recentScrolls = ArrayDeque<Pair<ScrollDirection, List<LabeledElement>>>()

    /** The last step that ran without error, with the screen it ran on, and how many times in a row that exact pair has run. */
    private var lastRan: Pair<Any, ScreenKey>? = null
    private var lastRanCount = 0

    /**
     * Steps in a row (whatever they were) after which the next reading showed the same screen as the one the step ran on.
     * [unchangedComparedAt] is the [stepsTaken] value the streak was last updated for, so a retried model reply for the
     * same reading never counts twice.
     */
    private var unchangedStreak = 0
    private var unchangedComparedAt = 0

    /** The screens the last steps ran on, oldest first, kept to [ALTERNATION_WINDOW] entries. */
    private val recentScreens = ArrayDeque<ScreenKey>()

    @Volatile
    var state: SupervisedState = SupervisedState.Idle
        private set
    var goal: String = ""
        private set
    var runId: String = ""
        private set
    var stepsTaken: Int = 0
        private set

    /** Auto-run steps since the owner last tapped Approve. */
    var autoStepsInARow: Int = 0
        private set

    val pending: PendingStep?
        get() = (state as? SupervisedState.AwaitingApproval)?.pending

    fun start(goalText: String): SupervisedDecision {
        if (state is SupervisedState.AwaitingApproval || state is SupervisedState.Reading) {
            return SupervisedDecision.Denied("A run is already waiting. Stop it first.")
        }
        if (!enabled()) {
            return SupervisedDecision.Denied("Supervised phone control is off. Turn it on under Advanced → Built-in features.")
        }
        val trimmed = goalText.trim()
        if (trimmed.isEmpty()) return SupervisedDecision.Denied("Type what you want done first.")
        if (trimmed.length > SupervisedLimits.MAX_GOAL_CHARS) {
            return SupervisedDecision.Denied("That goal is too long (max ${SupervisedLimits.MAX_GOAL_CHARS} characters).")
        }
        goal = trimmed
        runId = "run-${nowMs()}"
        stepsTaken = 0
        recentScrolls.clear()
        lastRan = null
        lastRanCount = 0
        unchangedStreak = 0
        unchangedComparedAt = 0
        recentScreens.clear()
        autoStepsInARow = 0
        state = SupervisedState.Reading(deadlineMs = nowMs() + stepTimeoutMs)
        return SupervisedDecision.ReadScreen
    }

    fun ingestObservation(observation: ScreenObservation): AfterObservation {
        if (!enabled()) return stopAs(SupervisedState.Stopped("The switch was turned off."), AfterObservation.Stopped("The switch was turned off."))
        val current = state
        if (current is SupervisedState.Stopped || current is SupervisedState.Done || current is SupervisedState.HandedBack) {
            return AfterObservation.Stopped(current.message())
        }
        if (current !is SupervisedState.Reading) {
            return AfterObservation.Denied("No run is waiting for a screen.")
        }
        if (nowMs() > current.deadlineMs) {
            return stopAs(SupervisedState.Stopped("This step timed out."), AfterObservation.Stopped("This step timed out."))
        }
        if (stepsTaken >= maxSteps) {
            val msg = "Stopped after $maxSteps steps."
            return stopAs(SupervisedState.Done(msg), AfterObservation.LimitReached(maxSteps, msg))
        }
        HandBackDetector.inspect(observation)?.let { finding ->
            state = SupervisedState.HandedBack(finding.reason)
            return AfterObservation.HandBack(finding.reason)
        }
        val safe = SecretRedaction.protectObservation(observation)
        state = SupervisedState.Reading(deadlineMs = nowMs() + stepTimeoutMs)
        return AfterObservation.AskModel(StepPlanner.prompt(goal, safe, stepsTaken, maxSteps), safe)
    }

    fun ingestModel(raw: String, observation: ScreenObservation): AfterPlan = ingestPlan(observation) { StepPlanner.parse(raw, observation) }

    /** [ingestModel] for a step whose fields are already separated (an MCP tool call): same checks, same states. */
    fun ingestModelFields(fields: Map<String, String>, observation: ScreenObservation): AfterPlan =
        ingestPlan(observation) { StepPlanner.fromFields(fields, observation) }

    private fun ingestPlan(observation: ScreenObservation, plan: () -> PlanResult): AfterPlan {
        if (!enabled()) return stopPlan("The switch was turned off.")
        val current = state
        if (current is SupervisedState.Stopped || current is SupervisedState.Done || current is SupervisedState.HandedBack) {
            return AfterPlan.Stopped(current.message())
        }
        if (current !is SupervisedState.Reading) {
            return AfterPlan.Denied("No run is waiting for a step.")
        }
        if (nowMs() > current.deadlineMs) {
            return stopPlan("This step timed out.")
        }
        if (stepsTaken >= maxSteps) {
            val msg = "Stopped after $maxSteps steps."
            state = SupervisedState.Done(msg)
            return AfterPlan.LimitReached(maxSteps, msg)
        }
        return when (val parsed = plan()) {
            is PlanResult.Invalid -> AfterPlan.Invalid(parsed.reason)
            is PlanResult.Ok -> when (val action = parsed.action) {
                is PhoneAction.Done -> {
                    state = SupervisedState.Done(action.reason)
                    AfterPlan.Finished(action.reason)
                }
                is PhoneAction.HandBack -> {
                    state = SupervisedState.HandedBack(action.reason)
                    AfterPlan.HandBack(action.reason)
                }
                else -> {
                    HandBackDetector.inspectAction(action, observation)?.let { finding ->
                        state = SupervisedState.HandedBack(finding.reason)
                        return AfterPlan.HandBack(finding.reason)
                    }
                    // The same step already ran [MAX_UNCHANGED_REPEATS] times and the screen is exactly as it was: stop
                    // proposing it. Hand the phone back instead of tapping or typing again.
                    if (lastRanCount >= MAX_UNCHANGED_REPEATS && lastRan == actionKey(action) to ScreenKey.of(observation)) {
                        val reason = "The same step ran $lastRanCount times and the screen did not change. Check the app and do this step yourself."
                        state = SupervisedState.HandedBack(reason)
                        return AfterPlan.HandBack(reason)
                    }
                    // Three steps in a row, even different ones, each left the screen as it was: nothing is working.
                    if (noteUnchanged(ScreenKey.of(observation)) >= MAX_UNCHANGED_REPEATS) {
                        val reason = "Three steps in a row did not change the screen. Check the app and do this step yourself."
                        state = SupervisedState.HandedBack(reason)
                        return AfterPlan.HandBack(reason)
                    }
                    // The run keeps flipping between two screens (A, B, A, B, A, B): each step undoes the last. Stop
                    // before another step is proposed, whatever the steps were.
                    if (alternatesBetweenTwoScreens(ScreenKey.of(observation))) {
                        val reason = "The phone keeps switching between the same two screens. Check the app and do this step yourself."
                        state = SupervisedState.HandedBack(reason)
                        return AfterPlan.HandBack(reason)
                    }
                    val pending = PendingStep(
                        id = "step-${stepsTaken + 1}",
                        index = stepsTaken + 1,
                        action = action,
                        observation = observation,
                        proposedAtMs = nowMs(),
                    )
                    val grade = StepRiskClassifier.grade(action, observation)
                    if (trustedAutonomy() && grade.risk == StepRisk.LOW && autoStepsInARow < maxAutoStepsInARow) {
                        if (action is PhoneAction.Scroll) {
                            val signature = action.direction to observation.elements
                            if (signature in recentScrolls) return stopPlan("Scrolling repeated a screen. Check the app before continuing.")
                            recentScrolls.addLast(signature)
                            if (recentScrolls.size > 4) recentScrolls.removeFirst()
                        }
                        autoStepsInARow += 1
                        state = SupervisedState.Executing(pending)
                        AfterPlan.AutoRun(pending, grade.reason)
                    } else {
                        state = SupervisedState.AwaitingApproval(pending)
                        AfterPlan.AwaitingApproval(pending, grade)
                    }
                }
            }
        }
    }

    /**
     * Owner tap. Never implied. [stepId] must be the pending card; a stale or
     * extra id is refused so there is no batch-approve path.
     */
    fun approve(stepId: String): ApproveDecision {
        if (!enabled()) return ApproveDecision.Denied("The switch was turned off.")
        if (state is SupervisedState.Stopped) return ApproveDecision.Denied("The run was stopped.")
        val pending = (state as? SupervisedState.AwaitingApproval)?.pending
            ?: return ApproveDecision.Denied("There is no step waiting for approval.")
        if (pending.id != stepId) return ApproveDecision.Denied("That is not the current step.")
        if (nowMs() > pending.proposedAtMs + stepTimeoutMs) {
            state = SupervisedState.Stopped("This step timed out before you approved it.")
            return ApproveDecision.Denied("This step timed out.")
        }
        HandBackDetector.inspectAction(pending.action, pending.observation)?.let { finding ->
            state = SupervisedState.HandedBack(finding.reason)
            return ApproveDecision.Denied(finding.reason)
        }
        autoStepsInARow = 0
        recentScrolls.clear()
        if (state is SupervisedState.Stopped) return ApproveDecision.Denied("The run was stopped.")
        state = SupervisedState.Executing(pending)
        return ApproveDecision.Run(pending)
    }

    /** True only while this exact [expectedRunId] is still the live run and not stopped. */
    fun isLive(expectedRunId: String): Boolean =
        expectedRunId == runId &&
            state !is SupervisedState.Stopped &&
            state !is SupervisedState.Done &&
            state !is SupervisedState.HandedBack &&
            state !is SupervisedState.Idle

    fun executed(success: Boolean, detail: String): SupervisedDecision {
        val executing = state as? SupervisedState.Executing
            ?: return SupervisedDecision.Denied("No step was running.")
        stepsTaken += 1
        if (!success) {
            state = SupervisedState.Stopped(detail)
            return SupervisedDecision.Stopped(detail)
        }
        val ran = actionKey(executing.pending.action) to ScreenKey.of(executing.pending.observation)
        lastRanCount = if (ran == lastRan) lastRanCount + 1 else 1
        lastRan = ran
        recentScreens.addLast(ScreenKey.of(executing.pending.observation))
        if (recentScreens.size > ALTERNATION_WINDOW - 1) recentScreens.removeFirst()
        if (stepsTaken >= maxSteps) {
            val msg = "Stopped after $maxSteps steps."
            state = SupervisedState.Done(msg)
            return SupervisedDecision.LimitReached(maxSteps, msg)
        }
        state = SupervisedState.Reading(deadlineMs = nowMs() + stepTimeoutMs)
        return SupervisedDecision.ReadScreen
    }

    /**
     * Updates and returns the count of steps in a row that left the screen unchanged. Compares the reading [now] with the
     * screen the last step ran on, once per executed step; a changed screen, or no step yet, resets it to zero.
     */
    private fun noteUnchanged(now: ScreenKey): Int {
        if (unchangedComparedAt != stepsTaken) {
            unchangedComparedAt = stepsTaken
            unchangedStreak = if (lastRan?.second == now) unchangedStreak + 1 else 0
        }
        return unchangedStreak
    }

    /**
     * True when the screens of the last steps plus [now] make exactly [ALTERNATION_WINDOW] readings that alternate between
     * two different screens. The same screen over and over is not alternation; that is the unchanged-screen check.
     */
    private fun alternatesBetweenTwoScreens(now: ScreenKey): Boolean {
        if (recentScreens.size < ALTERNATION_WINDOW - 1) return false
        val window = recentScreens.toList() + now
        val a = window[0]
        val b = window[1]
        if (a == b) return false
        return window.withIndex().all { (i, key) -> key == if (i % 2 == 0) a else b }
    }

    fun stop(reason: String = "Owner stopped"): SupervisedDecision {
        state = SupervisedState.Stopped(reason)
        return SupervisedDecision.Stopped(reason)
    }

    private fun stopAs(next: SupervisedState, result: AfterObservation): AfterObservation {
        state = next
        return result
    }

    private fun stopPlan(reason: String): AfterPlan {
        state = SupervisedState.Stopped(reason)
        return AfterPlan.Stopped(reason)
    }
}

/** The step without its free-text reason: a model that rewords the reason is still repeating the step. */
private fun actionKey(a: PhoneAction): Any = when (a) {
    is PhoneAction.Tap -> Triple("tap", a.elementId, a.x to a.y)
    is PhoneAction.Type -> "type" to a.text
    is PhoneAction.Scroll -> "scroll" to a.direction
    is PhoneAction.OpenApp -> "open" to a.packageName
    is PhoneAction.Back -> "back"
    is PhoneAction.Home -> "home"
    is PhoneAction.Done -> "done"
    is PhoneAction.HandBack -> "handback"
}

/**
 * What "the screen did not change" means: same app, same labelled elements. Capture time and screenshot path are
 * ignored, and so is the system status-bar clock, which ticks every minute and says nothing about progress.
 */
internal data class ScreenKey(val packageName: String, val elements: List<LabeledElement>) {
    companion object {
        fun of(o: ScreenObservation) = ScreenKey(o.packageName, o.elements.filterNot(::isStatusBarClock))
    }
}

/**
 * The status-bar clock: an element of the system UI package whose resource name is "clock" (for example
 * `com.android.systemui:id/clock`). A clock inside an app is the app's content and is not matched.
 */
internal fun isStatusBarClock(e: LabeledElement): Boolean =
    e.packageName == "com.android.systemui" && e.resourceId.substringAfterLast('/').equals("clock", ignoreCase = true)

/** Times one step may run in a row on an unchanged screen before the next proposal of it is handed back. */
private const val MAX_UNCHANGED_REPEATS = 3

/** Screen readings (the last steps' screens plus the current one) that must alternate A, B, A, B, A, B to hand the run back. */
private const val ALTERNATION_WINDOW = 6

data class PendingStep(
    val id: String,
    val index: Int,
    val action: PhoneAction,
    val observation: ScreenObservation,
    val proposedAtMs: Long,
) {
    fun approvalText(): String {
        val target = when (action) {
            is PhoneAction.Type -> "Insert ${kotlinx.serialization.json.JsonPrimitive(action.text)} into " +
                (observation.focusedField()?.resourceId?.ifBlank { null } ?: "the focused field")
            is PhoneAction.Tap -> "Tap ${observation.element(action.elementId)?.displayLabel()?.take(120)}"
            else -> action.auditSummary()
        }
        return "${observation.packageName}\n$target"
    }
}

sealed class SupervisedState {
    object Idle : SupervisedState()
    data class Reading(val deadlineMs: Long) : SupervisedState()
    data class AwaitingApproval(val pending: PendingStep) : SupervisedState()
    data class Executing(val pending: PendingStep) : SupervisedState()
    data class Done(val reason: String) : SupervisedState()
    data class HandedBack(val reason: String) : SupervisedState()
    data class Stopped(val reason: String) : SupervisedState()

    fun message(): String = when (this) {
        Idle -> "Idle"
        is Reading -> "Reading the screen"
        is AwaitingApproval -> pending.action.summary()
        is Executing -> "Running ${pending.action.summary()}"
        is Done -> reason
        is HandedBack -> reason
        is Stopped -> reason
    }
}

sealed class SupervisedDecision {
    object ReadScreen : SupervisedDecision()
    data class Denied(val reason: String) : SupervisedDecision()
    data class Stopped(val reason: String) : SupervisedDecision()
    data class LimitReached(val max: Int, val reason: String) : SupervisedDecision()
}

sealed class AfterObservation {
    data class AskModel(val prompt: String, val observation: ScreenObservation) : AfterObservation()
    data class AwaitingApproval(val pending: PendingStep) : AfterObservation()
    data class HandBack(val reason: String) : AfterObservation()
    data class LimitReached(val max: Int, val reason: String) : AfterObservation()
    data class Stopped(val reason: String) : AfterObservation()
    data class Denied(val reason: String) : AfterObservation()
}

sealed class AfterPlan {
    /** [grade] says why it was not auto-run (null when no grade applies, e.g. a replay card). */
    data class AwaitingApproval(val pending: PendingStep, val grade: StepGrade? = null) : AfterPlan()

    /** Trusted autonomy: graded LOW, already Executing. Perform it, then call [SupervisedRun.executed]. */
    data class AutoRun(val pending: PendingStep, val reason: String) : AfterPlan()
    data class Finished(val reason: String) : AfterPlan()
    data class HandBack(val reason: String) : AfterPlan()
    data class Invalid(val reason: String) : AfterPlan()
    data class LimitReached(val max: Int, val reason: String) : AfterPlan()
    data class Stopped(val reason: String) : AfterPlan()
    data class Denied(val reason: String) : AfterPlan()
}

sealed class ApproveDecision {
    data class Run(val pending: PendingStep) : ApproveDecision()
    data class Denied(val reason: String) : ApproveDecision()
}

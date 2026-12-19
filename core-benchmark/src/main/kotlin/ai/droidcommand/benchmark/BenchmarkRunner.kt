package ai.droidcommand.benchmark

import ai.droidcommand.screen.supervised.AfterObservation
import ai.droidcommand.screen.supervised.AfterPlan
import ai.droidcommand.screen.supervised.ApproveDecision
import ai.droidcommand.screen.supervised.CaptureResult
import ai.droidcommand.screen.supervised.PerformResult
import ai.droidcommand.screen.supervised.PhoneScreenAccess
import ai.droidcommand.screen.supervised.ScreenObservation
import ai.droidcommand.screen.supervised.SupervisedDecision
import ai.droidcommand.screen.supervised.SupervisedRun

/** What the harness needs from the phone besides reading and tapping it. The instrumented test uses the shell. */
interface BenchmarkDevice {
    fun isInstalled(packageName: String): Boolean
    fun launch(packageName: String)
    fun goHome()
    fun launcherPackage(): String?
    fun settle(millis: Long)
}

enum class Outcome { PASSED, FAILED, SKIPPED, ERROR }

data class TaskResult(
    val id: String,
    val outcome: Outcome,
    /** Approved steps that ran. */
    val steps: Int,
    val modelCalls: Int,
    /** Why the run ended, in plain words: the model said done, a hand-back, the step limit, an error. */
    val endReason: String,
    val endPackage: String,
    val durationMs: Long,
)

/**
 * Runs one task through the **real** [SupervisedRun]: the same prompt, the same planner parser, the same hand-back
 * and blocked-button rules, the same step limit. The one difference from the app: this harness presses Approve for
 * each proposed step, standing in for the owner, so it exists only in instrumented tests (see this module's build
 * file). Pass or fail is judged on the phone's end state, not on the model saying it is done.
 */
class BenchmarkRunner(
    private val access: PhoneScreenAccess,
    private val device: BenchmarkDevice,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    /** Generous: a PC loading a large model can take minutes before its first reply. */
    private val stepTimeoutMs: Long = 300_000L,
    private val settleMs: Long = 1_500L,
) {
    fun run(task: BenchmarkTask, model: StepModel): TaskResult {
        val started = nowMs()
        val missing = task.requiredPackages.filterNot { device.isInstalled(it) }
        if (missing.isNotEmpty()) {
            return TaskResult(task.id, Outcome.SKIPPED, 0, 0, "Not installed: ${missing.joinToString()}", "", 0)
        }
        when (val setup = task.setup) {
            Setup.Home -> device.goHome()
            is Setup.Launch -> device.launch(setup.packageName)
        }
        device.settle(settleMs)

        val run = SupervisedRun(enabled = { true }, maxSteps = task.maxSteps, stepTimeoutMs = stepTimeoutMs, nowMs = nowMs)
        var calls = 0
        var invalid = 0
        var endReason = "The run did not finish."
        var error = false

        fun finish(): TaskResult {
            device.settle(settleMs)
            val end = (access.capture() as? CaptureResult.Ok)?.observation
            val passed = !error && end != null && task.check.passes(end, device.launcherPackage())
            val outcome = when {
                error -> Outcome.ERROR
                passed -> Outcome.PASSED
                else -> Outcome.FAILED
            }
            return TaskResult(task.id, outcome, run.stepsTaken, calls, endReason, end?.packageName.orEmpty(), nowMs() - started)
        }

        if (run.start(task.goal) != SupervisedDecision.ReadScreen) {
            error = true
            endReason = "The run refused to start."
            return finish()
        }
        // A hard ceiling on loop turns so an unparseable model can never spin forever.
        repeat(task.maxSteps * 3 + 3) {
            val observation: ScreenObservation = when (val captured = access.capture()) {
                is CaptureResult.Ok -> captured.observation
                is CaptureResult.Failed -> {
                    error = true
                    endReason = "Could not read the screen: ${captured.reason}"
                    return finish()
                }
            }
            val ask = when (val after = run.ingestObservation(observation)) {
                is AfterObservation.AskModel -> after
                is AfterObservation.HandBack -> {
                    endReason = "Handed back: ${after.reason}"
                    return finish()
                }
                is AfterObservation.LimitReached -> {
                    endReason = after.reason
                    return finish()
                }
                is AfterObservation.Stopped -> {
                    endReason = after.reason
                    return finish()
                }
                is AfterObservation.Denied -> {
                    endReason = after.reason
                    return finish()
                }
                is AfterObservation.AwaitingApproval -> {
                    endReason = "Unexpected state: a step was already waiting."
                    error = true
                    return finish()
                }
            }
            calls++
            val reply = try {
                model.next(ask.prompt, ask.observation)
            } catch (e: Exception) {
                error = true
                endReason = "The model call failed: ${e.message ?: e.javaClass.simpleName}"
                return finish()
            }
            when (val plan = run.ingestModel(reply, ask.observation)) {
                is AfterPlan.AwaitingApproval -> {
                    val decision = run.approve(plan.pending.id)
                    if (decision !is ApproveDecision.Run) {
                        endReason = "Approval refused: ${(decision as ApproveDecision.Denied).reason}"
                        return finish()
                    }
                    val performed = access.perform(decision.pending.action)
                    val ok = performed is PerformResult.Ok
                    val detail = when (performed) {
                        is PerformResult.Ok -> performed.detail
                        is PerformResult.Failed -> performed.reason
                    }
                    if (run.executed(ok, detail) != SupervisedDecision.ReadScreen) {
                        endReason = if (ok) "Step limit reached." else "A step failed: $detail"
                        return finish()
                    }
                    device.settle(settleMs)
                }
                is AfterPlan.Finished -> {
                    endReason = "The model said it was done: ${plan.reason}"
                    return finish()
                }
                is AfterPlan.HandBack -> {
                    endReason = "Handed back: ${plan.reason}"
                    return finish()
                }
                is AfterPlan.Invalid -> {
                    invalid++
                    if (invalid >= MAX_INVALID) {
                        endReason = "The model sent $MAX_INVALID unusable replies. Last: ${plan.reason}"
                        return finish()
                    }
                }
                is AfterPlan.LimitReached -> {
                    endReason = plan.reason
                    return finish()
                }
                is AfterPlan.Stopped -> {
                    endReason = plan.reason
                    return finish()
                }
                is AfterPlan.Denied -> {
                    endReason = plan.reason
                    return finish()
                }
                is AfterPlan.AutoRun -> {
                    // The harness never turns trusted autonomy on, so this cannot happen; stop rather than run it.
                    run.stop("Unexpected auto-run in the benchmark harness.")
                    endReason = "Unexpected auto-run step."
                    return finish()
                }
            }
        }
        endReason = "The harness stopped after too many turns."
        return finish()
    }

    private companion object {
        const val MAX_INVALID = 3
    }
}

/** A whole run of the suite, with a score that counts only tasks that could run. */
data class BenchmarkReport(
    val suite: String,
    val planner: String,
    val model: String,
    val device: String,
    val startedAt: String,
    val results: List<TaskResult>,
) {
    val ran: List<TaskResult> get() = results.filter { it.outcome != Outcome.SKIPPED }
    val passed: Int get() = results.count { it.outcome == Outcome.PASSED }
    val scorePercent: Int get() = if (ran.isEmpty()) 0 else Math.round(passed * 100.0 / ran.size).toInt()

    fun markdown(): String = buildString {
        appendLine("# DroidCommand screen benchmark ($suite)")
        appendLine()
        appendLine("Score: **$passed of ${ran.size}** tasks passed ($scorePercent%). Skipped: ${results.size - ran.size}.")
        appendLine("Planner: $planner. Model: ${model.ifBlank { "n/a" }}. Device: $device. Started: $startedAt.")
        if (planner == "oracle") appendLine("This run used the scripted oracle: it checks the harness, not an AI.")
        appendLine()
        appendLine("| Task | Result | Steps | Model calls | Seconds | App in front at the end | Ended because |")
        appendLine("|---|---|---|---|---|---|---|")
        results.forEach {
            val reason = it.endReason.replace('|', '/').take(160)
            appendLine("| ${it.id} | ${it.outcome} | ${it.steps} | ${it.modelCalls} | ${it.durationMs / 1000} | ${it.endPackage.ifBlank { "-" }} | $reason |")
        }
    }

    fun json(): String = buildString {
        append('{')
        append("\"suite\":").append(OraclePlanner.quote(suite))
        append(",\"planner\":").append(OraclePlanner.quote(planner))
        append(",\"model\":").append(OraclePlanner.quote(model))
        append(",\"device\":").append(OraclePlanner.quote(device))
        append(",\"started_at\":").append(OraclePlanner.quote(startedAt))
        append(",\"passed\":").append(passed)
        append(",\"ran\":").append(ran.size)
        append(",\"score_percent\":").append(scorePercent)
        append(",\"results\":[")
        results.forEachIndexed { i, r ->
            if (i > 0) append(',')
            append("{\"id\":").append(OraclePlanner.quote(r.id))
            append(",\"outcome\":").append(OraclePlanner.quote(r.outcome.name))
            append(",\"steps\":").append(r.steps)
            append(",\"model_calls\":").append(r.modelCalls)
            append(",\"duration_ms\":").append(r.durationMs)
            append(",\"end_package\":").append(OraclePlanner.quote(r.endPackage))
            append(",\"end_reason\":").append(OraclePlanner.quote(r.endReason))
            append('}')
        }
        append("]}")
    }

    /** CI rule for the oracle run: every gated task passed or was skipped, and at least two gated tasks really ran. */
    fun oracleGatePasses(tasks: List<BenchmarkTask>): Boolean {
        val gated = tasks.filter { it.ciGate }.map { it.id }.toSet()
        val gatedResults = results.filter { it.id in gated }
        return gatedResults.all { it.outcome == Outcome.PASSED || it.outcome == Outcome.SKIPPED } &&
            gatedResults.count { it.outcome == Outcome.PASSED } >= 2
    }
}

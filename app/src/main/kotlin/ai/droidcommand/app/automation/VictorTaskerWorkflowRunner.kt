package ai.droidcommand.app.automation

import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** How one bounded attempt ended. */
sealed class VictorTaskerAttempt {
    data class Finished(val result: AutomationRunResult) : VictorTaskerAttempt()

    data object TimedOut : VictorTaskerAttempt()

    data object Cancelled : VictorTaskerAttempt()
}

/**
 * Runs one attempt with a time limit. The block receives a cancellation check that turns true when the owner
 * cancels or the limit passes; the secure executor checks it after the approval dialog and before the tool runs, so
 * an approval given after the limit cannot start the command.
 */
fun interface VictorTaskerStepTimer {
    fun attempt(timeoutMillis: Long, isCancelled: () -> Boolean, block: (isCancelled: () -> Boolean) -> AutomationRunResult): VictorTaskerAttempt
}

/** Runs the block on its own daemon thread and stops waiting at the limit or on cancellation. */
class ThreadStepTimer(private val pollMillis: Long = 50) : VictorTaskerStepTimer {
    override fun attempt(
        timeoutMillis: Long,
        isCancelled: () -> Boolean,
        block: (isCancelled: () -> Boolean) -> AutomationRunResult,
    ): VictorTaskerAttempt {
        val abandoned = AtomicBoolean(false)
        val outcome = AtomicReference<AutomationRunResult?>(null)
        val failure = AtomicReference<Throwable?>(null)
        val stepCancelled = { abandoned.get() || isCancelled() }
        val thread = Thread({
            try {
                outcome.set(block(stepCancelled))
            } catch (t: Throwable) {
                failure.set(t)
            }
        }, "victortasker-step").apply { isDaemon = true }
        val deadline = System.nanoTime() + timeoutMillis * 1_000_000
        thread.start()
        while (thread.isAlive) {
            if (isCancelled()) {
                abandoned.set(true)
                return VictorTaskerAttempt.Cancelled
            }
            val remainingMillis = (deadline - System.nanoTime()) / 1_000_000
            if (remainingMillis <= 0) {
                abandoned.set(true)
                return VictorTaskerAttempt.TimedOut
            }
            thread.join(minOf(pollMillis, remainingMillis).coerceAtLeast(1))
        }
        failure.get()?.let { return VictorTaskerAttempt.Finished(AutomationRunResult(false, it.message ?: "The step failed.")) }
        val result = outcome.get() ?: AutomationRunResult(false, "The step returned no result.")
        return if (result.cancelled) VictorTaskerAttempt.Cancelled else VictorTaskerAttempt.Finished(result)
    }
}

/**
 * Plays a [VictorTaskerWorkflow]. Every attempt of every step goes through [AutomationRunner], which enforces the
 * executable allowlist and the secure, approval-gated tool path, so the owner approves each attempt.
 *
 * - Missing keys or an invalid workflow are refused before anything runs.
 * - Conditions are checked against the last step that actually ran; routes jump forward only, so a run visits each
 *   step at most once and always ends.
 * - Retries are capped at [VictorTaskerStepOptions.MAX_ATTEMPTS] and only for shell steps the tool itself reported as
 *   failed. Refusals (denied approval, allowlist, policy), time-outs, cancellations and AI steps are never retried.
 * - Each step has its own time limit, bounded again by the workflow's total limit. A timed-out step stops the run.
 * - [VictorTaskerRunLedger] keys each step `runId:index`: running the same run id again skips steps that already
 *   succeeded and refuses ones that might already have run, so a re-delivered request cannot double-run a step.
 * - [VictorTaskerAuditSink] gets a record for every start, outcome, retry, skip and the end of the run. If a start
 *   record cannot be stored the step does not run.
 */
class VictorTaskerWorkflowRunner(
    private val keyRunner: AutomationRunner,
    private val ledger: VictorTaskerRunLedger = InMemoryRunLedger(),
    private val auditSink: VictorTaskerAuditSink = VictorTaskerAuditSink.None,
    private val timer: VictorTaskerStepTimer = ThreadStepTimer(),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    fun run(
        workflow: VictorTaskerWorkflow,
        keys: List<AutomationKey>,
        runId: String = UUID.randomUUID().toString(),
        isCancelled: () -> Boolean = { false },
    ): AutomationRunResult {
        VictorTaskerWorkflowCodec.problem(workflow)?.let {
            return AutomationRunResult(false, "Invalid workflow ($it); no steps were executed.", refused = true)
        }
        val byId = keys.associateBy { it.id }
        for (id in workflow.stepIds) {
            if (id !in byId) {
                return AutomationRunResult(false, "Missing automation key '$id'; no steps were executed.", refused = true)
            }
        }
        val run = Run(workflow, runId, isCancelled)
        val total = workflow.stepIds.size
        val deadline = clock() + workflow.totalTimeoutSeconds * 1_000L
        var previous: Previous? = null
        var index = 0
        while (index < total) {
            val step = byId.getValue(workflow.stepIds[index])
            val options = workflow.optionsFor(index)
            if (isCancelled()) return run.end(cancelled("Cancelled before step ${index + 1}/$total."), index, step.label)
            if (clock() >= deadline) {
                run.audit(index, step.label, 0, VictorTaskerStepAudit.Event.TIMED_OUT, "workflow time limit")
                return run.end(timedOut("The workflow time limit passed before step ${index + 1}/$total."), index, step.label)
            }
            if (!conditionMet(options.condition, previous)) {
                run.audit(index, step.label, 0, VictorTaskerStepAudit.Event.SKIPPED_CONDITION, describe(options.condition))
                run.trail += "${index + 1}. ${step.label}: skipped (${describe(options.condition)})"
                run.skipped++
                index++
                continue
            }
            val outcome = runStep(run, index, step, options, deadline)
            if (outcome.terminal != null) return run.end(outcome.terminal, index, step.label)
            previous = outcome.previous
            val route = if (outcome.previous.succeeded) options.onSuccess else options.onFailure
            when (route) {
                VictorTaskerRoute.Next -> index++
                VictorTaskerRoute.Stop -> {
                    return if (outcome.previous.succeeded) {
                        run.end(run.summary(ended = "ended after step ${index + 1}"), index, step.label)
                    } else {
                        run.end(AutomationRunResult(false, run.failureText(index, step.label, outcome.previous.text)), index, step.label)
                    }
                }
                // Forward-only by validation; the max() keeps the loop finite even if that were bypassed.
                is VictorTaskerRoute.GoTo -> index = maxOf(route.stepIndex, index + 1)
            }
        }
        return run.end(run.summary(ended = null), total - 1, byId.getValue(workflow.stepIds.last()).label)
    }

    private data class Previous(val succeeded: Boolean, val text: String)

    private class StepOutcome(val previous: Previous, val terminal: AutomationRunResult? = null)

    private fun runStep(run: Run, index: Int, step: AutomationKey, options: VictorTaskerStepOptions, deadline: Long): StepOutcome {
        val label = step.label
        val key = VictorTaskerRunLedger.key(run.runId, index)
        when (ledger.state(key)) {
            VictorTaskerStepState.SUCCEEDED -> {
                run.audit(index, label, 0, VictorTaskerStepAudit.Event.SKIPPED_ALREADY_DONE, "idempotency key $key")
                run.trail += "${index + 1}. $label: already done in this run, not repeated"
                run.succeeded++
                return StepOutcome(Previous(true, ""))
            }
            VictorTaskerStepState.STARTED, VictorTaskerStepState.TIMED_OUT, VictorTaskerStepState.CANCELLED -> {
                run.audit(index, label, 0, VictorTaskerStepAudit.Event.NOT_REPEATED, "may already have run")
                return StepOutcome(
                    Previous(false, ""),
                    AutomationRunResult(false, "Step ${index + 1} ($label) may already have run in this request; it was not repeated.", refused = true),
                )
            }
            VictorTaskerStepState.FAILED, null -> Unit
        }
        val retryable = step.action is AutomationAction.Shell
        val attempts = if (retryable) options.maxAttempts.coerceIn(1, VictorTaskerStepOptions.MAX_ATTEMPTS) else 1
        var last = AutomationRunResult(false, "Step never ran.")
        for (attempt in 1..attempts) {
            val remaining = deadline - clock()
            if (remaining <= 0) {
                run.audit(index, label, attempt, VictorTaskerStepAudit.Event.TIMED_OUT, "workflow time limit")
                return StepOutcome(Previous(false, ""), timedOut("The workflow time limit passed during step ${index + 1} ($label)."))
            }
            if (!ledger.record(key, VictorTaskerStepState.STARTED) ||
                !run.audit(index, label, attempt, VictorTaskerStepAudit.Event.STARTED, "")
            ) {
                return StepOutcome(
                    Previous(false, ""),
                    AutomationRunResult(false, "Step ${index + 1} ($label) was not run because its audit record could not be saved.", refused = true),
                )
            }
            val limit = minOf(options.timeoutSeconds * 1_000L, remaining)
            when (val result = timer.attempt(limit, run.isCancelled) { cancelled -> keyRunner.run(step, cancelled) }) {
                VictorTaskerAttempt.TimedOut -> {
                    ledger.record(key, VictorTaskerStepState.TIMED_OUT)
                    run.audit(index, label, attempt, VictorTaskerStepAudit.Event.TIMED_OUT, "step limit ${options.timeoutSeconds}s")
                    return StepOutcome(
                        Previous(false, ""),
                        timedOut("Step ${index + 1} ($label) passed its ${options.timeoutSeconds}s time limit. It was stopped and not retried."),
                    )
                }
                VictorTaskerAttempt.Cancelled -> {
                    ledger.record(key, VictorTaskerStepState.CANCELLED)
                    return StepOutcome(Previous(false, ""), cancelled("Cancelled during step ${index + 1} ($label)."))
                }
                is VictorTaskerAttempt.Finished -> {
                    last = result.result
                    if (last.succeeded) {
                        ledger.record(key, VictorTaskerStepState.SUCCEEDED)
                        run.audit(index, label, attempt, VictorTaskerStepAudit.Event.SUCCEEDED, "")
                        run.trail += "${index + 1}. $label: succeeded" + (if (attempt > 1) " on try $attempt" else "")
                        run.succeeded++
                        return StepOutcome(Previous(true, last.text))
                    }
                    ledger.record(key, VictorTaskerStepState.FAILED)
                    if (last.refused) {
                        run.audit(index, label, attempt, VictorTaskerStepAudit.Event.REFUSED, last.text.take(DETAIL_CHARS))
                        break
                    }
                    run.audit(index, label, attempt, VictorTaskerStepAudit.Event.FAILED, last.text.take(DETAIL_CHARS))
                    if (attempt < attempts) {
                        run.audit(index, label, attempt, VictorTaskerStepAudit.Event.RETRYING, "try ${attempt + 1} of $attempts")
                    }
                }
            }
        }
        run.trail += "${index + 1}. $label: " + (if (last.refused) "refused" else "failed")
        run.failed++
        return StepOutcome(Previous(false, last.text))
    }

    private inner class Run(val workflow: VictorTaskerWorkflow, val runId: String, val isCancelled: () -> Boolean) {
        val trail = mutableListOf<String>()
        var succeeded = 0
        var failed = 0
        var skipped = 0

        fun audit(index: Int, label: String, attempt: Int, event: VictorTaskerStepAudit.Event, detail: String): Boolean =
            auditSink.record(VictorTaskerStepAudit(clock(), runId, workflow.id, index + 1, label, attempt, event, detail))

        fun summary(ended: String?): AutomationRunResult {
            val head = if (failed == 0) "Completed" else "Finished with $failed failed step(s)"
            val parts = listOfNotNull("$succeeded succeeded", if (skipped > 0) "$skipped skipped" else null, ended)
            return AutomationRunResult(failed == 0, head + " (" + parts.joinToString(", ") + ").\n" + trail.joinToString("\n"))
        }

        fun failureText(index: Int, label: String, reason: String): String =
            "Step " + (index + 1) + "/" + workflow.stepIds.size + " (" + label + ") failed: " + reason +
                (if (trail.isEmpty()) "" else "\n" + trail.joinToString("\n"))

        fun end(result: AutomationRunResult, index: Int, label: String): AutomationRunResult {
            val event = when {
                result.cancelled -> VictorTaskerStepAudit.Event.CANCELLED
                else -> VictorTaskerStepAudit.Event.RUN_FINISHED
            }
            audit(index, label, 0, event, (if (result.succeeded) "succeeded" else "did not succeed") + "; run $runId")
            if (result.succeeded || trail.isEmpty() || result.text.contains(trail.last())) return result
            return result.copy(text = result.text + "\n" + trail.joinToString("\n"))
        }
    }

    private fun conditionMet(condition: VictorTaskerCondition, previous: Previous?): Boolean = when (condition) {
        VictorTaskerCondition.Always -> true
        VictorTaskerCondition.PreviousSucceeded -> previous?.succeeded == true
        VictorTaskerCondition.PreviousFailed -> previous?.succeeded == false
        is VictorTaskerCondition.PreviousOutputContains -> previous?.succeeded == true && previous.text.contains(condition.text)
    }

    private fun describe(condition: VictorTaskerCondition): String = when (condition) {
        VictorTaskerCondition.Always -> "always"
        VictorTaskerCondition.PreviousSucceeded -> "only if the previous step succeeded"
        VictorTaskerCondition.PreviousFailed -> "only if the previous step failed"
        is VictorTaskerCondition.PreviousOutputContains -> "only if the previous output contains \"${condition.text}\""
    }

    private fun cancelled(text: String) = AutomationRunResult(false, text, cancelled = true)

    private fun timedOut(text: String) = AutomationRunResult(false, text)

    private companion object {
        const val DETAIL_CHARS = 200
    }
}

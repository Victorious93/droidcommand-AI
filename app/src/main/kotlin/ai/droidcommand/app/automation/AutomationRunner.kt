package ai.droidcommand.app.automation

import ai.droidcommand.agent.MacroExecutor
import ai.droidcommand.agent.MacroOutcome
import ai.droidcommand.agent.ToolResult
import ai.droidcommand.agent.ToolRunner
import ai.droidcommand.agent.describe

/**
 * The outcome of one run of an automation key, ready to show. [text] is the output, or the reason it did not succeed.
 * [refused] marks a run that never executed because policy, the allowlist or the owner said no; it must not be retried.
 * [cancelled] marks a run stopped by cancellation or a time limit before the tool executed.
 */
data class AutomationRunResult(
    val succeeded: Boolean,
    val text: String,
    val refused: Boolean = false,
    val cancelled: Boolean = false,
)

/**
 * Runs one automation key as a one-step macro through [runner]. The app passes the gated SecureToolExecutor, so each run
 * waits for the owner's approval. A shell key whose executable is not allowed is refused here, before any dialog, so the
 * owner is never asked to approve a command that cannot run. A macro makes a single attempt, so an AI call is never
 * repeated.
 */
class AutomationRunner(
    private val runner: ToolRunner,
    private val allowedExecutables: () -> Set<String>,
) {
    /** Blocks until the approval dialog is answered and the run finishes: call it off the main thread. */
    fun run(key: AutomationKey, isCancelled: () -> Boolean = { false }): AutomationRunResult {
        val action = key.action
        if (action is AutomationAction.Shell && action.executable !in allowedExecutables()) {
            return AutomationRunResult(
                false,
                "'${action.executable}' is not in the allowed executables. Add it under Allowed executables first.",
                refused = true,
            )
        }
        return when (val outcome = MacroExecutor(runner).run(key.toMacro(), isCancelled = isCancelled)) {
            is MacroOutcome.Completed -> outcome.completedSteps.lastOrNull()?.result?.toRunResult()
                ?: AutomationRunResult(false, "This key has no steps.")
            is MacroOutcome.StoppedOnFailure -> AutomationRunResult(
                false,
                outcome.failure.reason,
                refused = isRefusal(outcome.failure.reason),
            )
            is MacroOutcome.Cancelled -> AutomationRunResult(false, "The run was cancelled.", cancelled = true)
        }
    }

    /** Reasons SecureToolExecutor gives when it refuses before the tool runs (denied approval, policy, mode, grant, audit). */
    private fun isRefusal(reason: String): Boolean = REFUSAL_PREFIXES.any { reason.startsWith(it) } || "is not available in" in reason

    private companion object {
        val REFUSAL_PREFIXES = listOf("User denied authorization", "Grant check failed", "Audit log is at capacity", "Tool '")
    }

    private fun ToolResult.toRunResult(): AutomationRunResult = when (this) {
        is ToolResult.Success -> AutomationRunResult(true, output.ifBlank { "(no output)" })
        is ToolResult.Partial -> AutomationRunResult(true, describe())
        is ToolResult.Unexpected -> AutomationRunResult(false, describe())
        is ToolResult.Failure -> AutomationRunResult(false, reason)
    }
}

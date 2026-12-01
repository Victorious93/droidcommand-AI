package ai.droidcommand.app.automation

import java.io.Serializable

/** When a step runs, judged against the most recent step that actually ran (skipped steps do not count). */
sealed class VictorTaskerCondition : Serializable {
    /** Runs regardless of what happened before. The default. */
    data object Always : VictorTaskerCondition()

    data object PreviousSucceeded : VictorTaskerCondition()

    data object PreviousFailed : VictorTaskerCondition()

    /** Runs only if the previous step succeeded and its output contains [text] (case-sensitive). */
    data class PreviousOutputContains(val text: String) : VictorTaskerCondition()
}

/** Where to go after a step. Jumps are forward-only, so a workflow can never loop. Step numbers are 0-based here. */
sealed class VictorTaskerRoute : Serializable {
    data object Next : VictorTaskerRoute()

    /** Stop the workflow here. After a success it ends as completed; after a failure it ends as failed. */
    data object Stop : VictorTaskerRoute()

    data class GoTo(val stepIndex: Int) : VictorTaskerRoute()
}

/**
 * Per-step control. Defaults reproduce VictorTasker v1 exactly: always run, one attempt, stop on failure.
 *
 * - [maxAttempts] is hard-capped at [MAX_ATTEMPTS]; each attempt goes back through the secure executor, so the owner
 *   approves every attempt. A denied approval, a timeout or a cancellation is never retried, and AI steps are never
 *   retried (each attempt would be a new paid request).
 * - [timeoutSeconds] bounds the step, including the time the approval dialog is open.
 */
data class VictorTaskerStepOptions(
    val condition: VictorTaskerCondition = VictorTaskerCondition.Always,
    val maxAttempts: Int = 1,
    val timeoutSeconds: Int = DEFAULT_STEP_TIMEOUT_SECONDS,
    val onSuccess: VictorTaskerRoute = VictorTaskerRoute.Next,
    val onFailure: VictorTaskerRoute = VictorTaskerRoute.Stop,
) : Serializable {
    val isDefault: Boolean get() = this == VictorTaskerStepOptions()

    companion object {
        const val MAX_ATTEMPTS = 3
        const val MIN_STEP_TIMEOUT_SECONDS = 5
        const val MAX_STEP_TIMEOUT_SECONDS = 900
        const val DEFAULT_STEP_TIMEOUT_SECONDS = 300
        const val MIN_TOTAL_TIMEOUT_SECONDS = 10
        const val MAX_TOTAL_TIMEOUT_SECONDS = 3_600
        const val DEFAULT_TOTAL_TIMEOUT_SECONDS = 1_800
        const val MAX_CONDITION_TEXT_CHARS = 200

        /** Null when [options] is acceptable for step [index] of [stepCount], otherwise the reason. */
        fun problem(options: VictorTaskerStepOptions, index: Int, stepCount: Int): String? {
            if (options.maxAttempts !in 1..MAX_ATTEMPTS) return "tries must be 1–$MAX_ATTEMPTS"
            if (options.timeoutSeconds !in MIN_STEP_TIMEOUT_SECONDS..MAX_STEP_TIMEOUT_SECONDS) {
                return "time limit must be $MIN_STEP_TIMEOUT_SECONDS–$MAX_STEP_TIMEOUT_SECONDS seconds"
            }
            val condition = options.condition
            if (condition is VictorTaskerCondition.PreviousOutputContains &&
                (condition.text.isEmpty() || condition.text.length > MAX_CONDITION_TEXT_CHARS || condition.text.any { it.isISOControl() })
            ) {
                return "the output text to look for must be 1–$MAX_CONDITION_TEXT_CHARS characters on one line"
            }
            if (index == 0 && condition != VictorTaskerCondition.Always) return "the first step has no previous step to check"
            for (route in listOf(options.onSuccess, options.onFailure)) {
                if (route is VictorTaskerRoute.GoTo && (route.stepIndex <= index || route.stepIndex >= stepCount)) {
                    return "can only jump forward to a later step"
                }
            }
            return null
        }
    }
}

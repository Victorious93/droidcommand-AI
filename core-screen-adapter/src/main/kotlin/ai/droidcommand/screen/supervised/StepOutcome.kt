package ai.droidcommand.screen.supervised

/**
 * What can honestly be said about a step after it ran (Pilot roadmap P0 item 2, first slice).
 *
 * The states are kept apart so that "the tap was sent" is never reported as "the result is right":
 * - [ATTEMPTED]: the action was handed to the executor; nothing is known about its effect.
 * - [EXECUTED]: the executor reported it ran; the effect was not checked.
 * - [VERIFIED]: a fresh reading of the screen matched the step's expected result.
 * - [UNVERIFIED]: the check could not be made (no access, unreadable or sensitive screen, nothing to check).
 * - [FAILED]: the executor reported a failure, or the fresh reading did not match.
 * - [CANCELLED]: the run was stopped before the action was dispatched.
 *
 * Pure and read-only. Missing proof stays [UNVERIFIED]; this never triggers a retry to obtain evidence.
 */
enum class StepOutcome {
    ATTEMPTED,
    EXECUTED,
    VERIFIED,
    UNVERIFIED,
    FAILED,
    CANCELLED,
    ;

    /** True only for [VERIFIED]. Every other state means the result is not confirmed. */
    val confirmed: Boolean get() = this == VERIFIED

    companion object {
        /** Outcome of a step whose action reported [executed], optionally followed by an expected-result [check]. */
        fun afterExecution(executed: Boolean, check: ExpectedResultCheck.Result?): StepOutcome = when {
            !executed -> FAILED
            check == null -> EXECUTED
            else -> when (check.outcome) {
                ExpectedResultCheck.Outcome.PASSED -> VERIFIED
                ExpectedResultCheck.Outcome.MISMATCH -> FAILED
                ExpectedResultCheck.Outcome.CANNOT_CHECK -> UNVERIFIED
            }
        }

        /** Outcome of a step that was stopped, or cancelled, before dispatch. */
        fun beforeDispatch(cancelled: Boolean): StepOutcome = if (cancelled) CANCELLED else ATTEMPTED
    }
}

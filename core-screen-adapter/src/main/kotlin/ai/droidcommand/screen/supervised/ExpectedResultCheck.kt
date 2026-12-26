package ai.droidcommand.screen.supervised

/**
 * Checks a step's optional [ExpectedResult] against the screen read **after**
 * that step ran. Read-only: never taps, never asks a model, never stores the
 * dump. Anything that cannot be checked fails closed. Reasons are fixed plain
 * sentences and never repeat screen text or the expected values, so a secret
 * on screen cannot leak into a result or a log.
 */
object ExpectedResultCheck {
    enum class Outcome { PASSED, MISMATCH, CANNOT_CHECK }

    data class Result(
        val outcome: Outcome,
        val reason: String,
    ) {
        val passed: Boolean get() = outcome == Outcome.PASSED

        /** Stable line for logs. Never includes screen text or expected values. */
        fun logLine(stepIndex: Int): String = "expected-result check: step " + stepIndex + " " + outcome.name.lowercase()
    }

    const val MISMATCH_REASON =
        "The screen after this step did not show the expected result. Replay stopped. Nothing else was tapped."
    const val SENSITIVE_REASON =
        "The screen after this step needs you, so the expected result was not confirmed. Replay stopped."
    const val INCOMPLETE_REASON =
        "The screen after this step could not be read fully, so the expected result was not checked. Replay stopped."
    const val NO_ACCESS_REASON =
        "Screen access was not available after this step, so the expected result was not checked. Replay stopped."
    const val EMPTY_REASON =
        "This step's expected result has nothing to check. Replay stopped."

    fun screenUnavailable(): Result = Result(Outcome.CANNOT_CHECK, NO_ACCESS_REASON)

    fun evaluate(expect: ExpectedResult, observation: ScreenObservation): Result {
        if (!expect.hasCheck() || expect.onMismatch != ExpectedResult.STOP) {
            return Result(Outcome.CANNOT_CHECK, EMPTY_REASON)
        }
        if (observation.truncated || (observation.elements.isEmpty() && observation.packageName.isBlank())) {
            return Result(Outcome.CANNOT_CHECK, INCOMPLETE_REASON)
        }
        if (HandBackDetector.inspect(observation) != null || SecretRedaction.mustOmitScreenshot(observation)) {
            return Result(Outcome.CANNOT_CHECK, SENSITIVE_REASON)
        }
        if (expect.packageName.isNotBlank() && !packageMatches(expect.packageName, observation)) {
            return Result(Outcome.MISMATCH, MISMATCH_REASON)
        }
        if (expect.hasElementCheck() && observation.elements.none { elementMatches(expect, it) }) {
            return Result(Outcome.MISMATCH, MISMATCH_REASON)
        }
        return Result(Outcome.PASSED, "")
    }

    private fun packageMatches(expected: String, observation: ScreenObservation): Boolean {
        if (observation.packageName.isNotBlank()) return observation.packageName == expected
        return observation.elements.any { it.packageName == expected }
    }

    private fun elementMatches(expect: ExpectedResult, element: LabeledElement): Boolean {
        if (element.password) return false
        if (expect.resourceId.isNotBlank() && element.resourceId != expect.resourceId) return false
        if (expect.text.isNotBlank() && element.text != expect.text) return false
        if (expect.contentDescription.isNotBlank() && element.contentDescription != expect.contentDescription) {
            return false
        }
        if (expect.label.isNotBlank() && element.displayLabel() != expect.label) return false
        if (expect.packageName.isNotBlank() && element.packageName.isNotBlank() &&
            element.packageName != expect.packageName
        ) {
            return false
        }
        return true
    }
}

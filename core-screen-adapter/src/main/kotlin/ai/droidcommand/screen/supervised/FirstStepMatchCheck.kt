package ai.droidcommand.screen.supervised

/**
 * Read-only look at whether the current screen matches a recording's first
 * step. Uses [ElementMatcher] the same way replay does. Never taps, never
 * asks a model, never starts replay, never stores the dump. The result is
 * advisory: [ReplayRun] still re-reads the screen and still needs an
 * Approve tap per step.
 *
 * The last result is cleared when this check leaves the foreground.
 */
class FirstStepMatchCheck(
    private val supervisedEnabled: () -> Boolean,
    private val recordAndReplayEnabled: () -> Boolean,
    private val accessAvailable: () -> Boolean,
    private val capture: () -> CaptureResult,
    private val log: (String) -> Unit = {},
) {
    var inForeground: Boolean = true
        private set
    var lastResult: FirstStepCheckResult? = null
        private set
    var captureCount: Int = 0
        private set
    val logLines: MutableList<String> = mutableListOf()

    fun enterForeground() {
        inForeground = true
    }

    fun leaveForeground() {
        inForeground = false
        lastResult = null
    }

    fun check(recording: PhoneRecording?): FirstStepCheckResult {
        val result = evaluate(recording)
        lastResult = if (inForeground) result else null
        remember(result)
        return result
    }

    private fun evaluate(recording: PhoneRecording?): FirstStepCheckResult {
        if (!inForeground) {
            return FirstStepCheckResult.cannotCheck(FirstStepCheckCode.NOT_FOREGROUND)
        }
        if (!supervisedEnabled() || !recordAndReplayEnabled()) {
            return FirstStepCheckResult.cannotCheck(FirstStepCheckCode.SWITCH_OFF)
        }
        if (recording == null || recording.steps.isEmpty()) {
            return FirstStepCheckResult.cannotCheck(FirstStepCheckCode.NO_RECORDING)
        }
        val first = recording.steps.first()
        if (first.kind != RecordedKind.TAP || first.target?.hasIdentity() != true) {
            return FirstStepCheckResult.cannotCheck(FirstStepCheckCode.NO_TARGET)
        }
        if (!accessAvailable()) {
            return FirstStepCheckResult.cannotCheck(FirstStepCheckCode.NO_ACCESS)
        }
        captureCount += 1
        return when (val captured = capture()) {
            is CaptureResult.Failed ->
                FirstStepCheckResult.cannotCheck(FirstStepCheckCode.CAPTURE_FAILED)
            is CaptureResult.Ok -> grade(first.target, captured.observation)
        }
    }

    private fun grade(target: RecordedTarget?, observation: ScreenObservation): FirstStepCheckResult {
        if (target == null || observation.truncated) {
            return FirstStepCheckResult.cannotCheck(FirstStepCheckCode.TRUNCATED)
        }
        if (HandBackDetector.inspect(observation) != null) {
            return FirstStepCheckResult.doesNotMatch(FirstStepCheckCode.SENSITIVE)
        }
        if (target.packageName.isNotBlank() &&
            observation.packageName.isNotBlank() &&
            observation.packageName != target.packageName
        ) {
            return FirstStepCheckResult.doesNotMatch(FirstStepCheckCode.CHANGED)
        }
        return when (ElementMatcher.match(target, observation)) {
            is ElementMatcher.Result.Hit -> FirstStepCheckResult.matches()
            is ElementMatcher.Result.Miss ->
                FirstStepCheckResult.doesNotMatch(FirstStepCheckCode.TARGET_MISSING)
            is ElementMatcher.Result.Ambiguous ->
                FirstStepCheckResult.doesNotMatch(FirstStepCheckCode.AMBIGUOUS)
        }
    }

    private fun remember(result: FirstStepCheckResult) {
        val line = result.logLine()
        logLines += line
        log(line)
    }
}

enum class FirstStepCheckState(val headline: String, val wire: String) {
    MATCHES("Matches", "matches"),
    DOES_NOT_MATCH("Doesn't match", "does-not-match"),
    CANNOT_CHECK("Can't check", "cannot-check"),
}

enum class FirstStepCheckCode(val reason: String) {
    MATCH(""),
    TARGET_MISSING("The first step's button or label is not on this screen."),
    AMBIGUOUS("More than one matching control is on this screen."),
    CHANGED("This looks like a different screen."),
    SENSITIVE("This screen needs you. Replay would stop."),
    NOT_FOREGROUND("This only works while you are looking at this screen."),
    SWITCH_OFF("Turn on Supervised phone control first."),
    NO_ACCESS("Screen access is off."),
    CAPTURE_FAILED("The screen could not be read."),
    TRUNCATED("The screen dump was incomplete."),
    NO_TARGET("The first step has no labelled target."),
    NO_RECORDING("Open a recording first."),
}

data class FirstStepCheckResult(
    val state: FirstStepCheckState,
    val code: FirstStepCheckCode,
) {
    val headline: String get() = state.headline
    val reason: String get() = code.reason

    fun message(): String = if (reason.isBlank()) headline else "$headline. $reason"

    /** Stable, redacted line for tests and any caller log. Never includes screen text. */
    fun logLine(): String = "first-step check: ${state.wire}/${code.name}"

    companion object {
        fun matches(): FirstStepCheckResult =
            FirstStepCheckResult(FirstStepCheckState.MATCHES, FirstStepCheckCode.MATCH)

        fun doesNotMatch(code: FirstStepCheckCode): FirstStepCheckResult =
            FirstStepCheckResult(FirstStepCheckState.DOES_NOT_MATCH, code)

        fun cannotCheck(code: FirstStepCheckCode): FirstStepCheckResult =
            FirstStepCheckResult(FirstStepCheckState.CANNOT_CHECK, code)
    }
}

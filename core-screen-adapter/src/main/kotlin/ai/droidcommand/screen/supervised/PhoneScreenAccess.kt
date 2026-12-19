package ai.droidcommand.screen.supervised

/**
 * How this phone is read and tapped. The Android layer uses Shizuku
 * (shell user) or a local ADB shell. Tests use a fake. This path is not
 * Chat UI actions and does not use that safety gate.
 */
interface PhoneScreenAccess {
    fun isAvailable(): Boolean
    fun unavailableMessage(): String
    fun capture(): CaptureResult
    fun capturePreview(): CaptureResult = capture()
    fun forStep(): PhoneScreenAccess? = this
    fun scrollAutomatically(action: PhoneAction.Scroll, screen: ScreenObservation, live: () -> Boolean): PerformResult =
        PerformResult.Failed("Automatic scrolling needs Accessibility.")
    fun performChecked(action: PhoneAction, screen: ScreenObservation): PerformResult = perform(action)
    fun perform(action: PhoneAction, timeoutMs: Long = SupervisedLimits.EXECUTE_TIMEOUT_MS): PerformResult
}

sealed class CaptureResult {
    data class Ok(val observation: ScreenObservation) : CaptureResult()
    data class Failed(val reason: String) : CaptureResult()
}

sealed class PerformResult {
    data class Ok(val detail: String, val afterPath: String? = null) : PerformResult()
    data class Failed(val reason: String) : PerformResult()
}

class UnavailablePhoneScreenAccess(
    private val message: String = SupervisedLimits.UNAVAILABLE_MESSAGE,
) : PhoneScreenAccess {
    override fun isAvailable(): Boolean = false
    override fun unavailableMessage(): String = message
    override fun capture(): CaptureResult = CaptureResult.Failed(message)
    override fun perform(action: PhoneAction, timeoutMs: Long): PerformResult = PerformResult.Failed(message)
}

package ai.droidcommand.screen.supervised

object SupervisedLimits {
    const val MAX_STEPS = 25
    const val STEP_TIMEOUT_MS = 45_000L
    const val EXECUTE_TIMEOUT_MS = 12_000L
    const val MAX_GOAL_CHARS = 500
    const val MAX_TYPE_CHARS = 200
    const val MAX_DUMP_CHARS = 64 * 1024
    const val UNAVAILABLE_MESSAGE =
        "Supervised phone control needs one way to read and tap this phone's screen. " +
            "Either turn on DroidCommand screen control in Android's Settings → Accessibility, " +
            "or start Shizuku (Advanced → Built-in Shizuku) and grant it. Then try again. " +
            "Nothing was tapped."
}

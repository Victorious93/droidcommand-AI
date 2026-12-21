package ai.droidcommand.llm

/**
 * What an on-device model is doing during one reply, for Chat's header (Victorious Framework, 2026-12-21; plan
 * `docs/RIVAL_FEATURE_PLAN.md` R1 step 1). Reported by the GGUF and LiteRT-LM providers; a cloud or PC model reports
 * nothing.
 */
sealed interface OnDeviceStage {
    /** The model file is being loaded into memory (only on a cold start). */
    data object Loading : OnDeviceStage

    /**
     * The model is reading the prompt (prefill). [secondsLeft] is an estimate from this model's own reading speed on
     * an earlier reply in this app session, or null when there is no earlier reply to measure from.
     */
    data class Reading(val secondsLeft: Int?) : OnDeviceStage

    /** The first piece of the reply has come out. */
    data object Writing : OnDeviceStage
}

/**
 * Remembers how fast one loaded model reads a prompt, to estimate [OnDeviceStage.Reading.secondsLeft]. Units are the
 * caller's own token estimate, so the estimate only has to be consistent, not exact. Kept in memory only; a new
 * provider (or app start) starts without a speed.
 */
class ReadingSpeed {
    @Volatile private var tokensPerMilli: Double? = null

    /** Seconds the reading of [estimatedTokens] should take, rounded up and at least 1, or null with no speed yet. */
    fun secondsLeft(estimatedTokens: Int): Int? {
        val rate = tokensPerMilli ?: return null
        if (estimatedTokens <= 0) return null
        val seconds = kotlin.math.ceil(estimatedTokens / rate / 1000.0)
        return seconds.coerceIn(1.0, MAX_SECONDS.toDouble()).toInt()
    }

    /** Records that [estimatedTokens] were read in [elapsedMillis]. Ignores nonsense values. */
    fun record(estimatedTokens: Int, elapsedMillis: Long) {
        if (estimatedTokens <= 0 || elapsedMillis <= 0) return
        tokensPerMilli = estimatedTokens.toDouble() / elapsedMillis
    }

    private companion object {
        const val MAX_SECONDS = 3_600
    }
}

package ai.droidcommand.llm.litert

/**
 * Which on-phone engine a selected model id should use. Pure, so "never silently switch" is JVM-tested.
 *
 * GGUF stays the default. A LiteRT-LM id is used only when the Faster engine toggle is on. Turning that
 * toggle off does not pick a GGUF model or a cloud provider on its own — the owner still chooses.
 */
sealed class OnDeviceEnginePick {
    data class Gguf(val modelId: String) : OnDeviceEnginePick()

    data class LiteRt(val modelId: String) : OnDeviceEnginePick()

    /** A LiteRT-LM model is selected but the toggle is off. Nothing is sent. */
    data class LiteRtOff(val message: String) : OnDeviceEnginePick()

    data class Missing(val message: String) : OnDeviceEnginePick()

    data object None : OnDeviceEnginePick()
}

object OnDeviceEngineSelection {
    const val GATE_OFF_MESSAGE =
        "Faster engine (LiteRT-LM) is off. Nothing was sent. Turn it on under Advanced → Built-in features, " +
            "or pick a GGUF model in Models."

    const val MISSING_MESSAGE =
        "The on-device model you selected is no longer on this device (its file was removed or cannot be read). " +
            "Nothing was sent. Pick a model in Models, or choose a cloud provider here."

    fun decide(
        selectedId: String?,
        ggufIds: Set<String>,
        liteRtIds: Set<String>,
        fasterEngineEnabled: Boolean,
    ): OnDeviceEnginePick {
        if (selectedId.isNullOrBlank()) return OnDeviceEnginePick.None
        if (selectedId in ggufIds) return OnDeviceEnginePick.Gguf(selectedId)
        if (selectedId in liteRtIds) {
            return if (fasterEngineEnabled) {
                OnDeviceEnginePick.LiteRt(selectedId)
            } else {
                OnDeviceEnginePick.LiteRtOff(GATE_OFF_MESSAGE)
            }
        }
        return OnDeviceEnginePick.Missing(MISSING_MESSAGE)
    }
}

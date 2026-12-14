package ai.droidcommand.llm.litert

/**
 * Owner-facing engine names shown in Chat. GGUF keeps the existing "On device · {model}" line so the
 * default engine looks the same as before. LiteRT-LM is named explicitly so a switch is never silent.
 */
object OnDeviceEngineLabel {
    const val GGUF = "GGUF"
    const val LITERT = "Faster engine (LiteRT-LM)"

    fun chatSubtitle(
        pick: OnDeviceEnginePick,
        ggufLabel: String?,
        liteRtLabel: String?,
        backend: LiteRtBackendKind?,
    ): String? = when (pick) {
        is OnDeviceEnginePick.Gguf -> "On device · ${ggufLabel ?: "model"}"
        is OnDeviceEnginePick.LiteRt ->
            "On device · $LITERT · ${(backend ?: LiteRtBackendKind.CPU).chatLabel} · ${liteRtLabel ?: "model"}"
        is OnDeviceEnginePick.LiteRtOff -> "On device · Faster engine off · ${liteRtLabel ?: "model"}"
        is OnDeviceEnginePick.Missing -> null
        OnDeviceEnginePick.None -> null
    }

    fun engineLine(pick: OnDeviceEnginePick, backend: LiteRtBackendKind?): String? = when (pick) {
        is OnDeviceEnginePick.Gguf -> "Engine: $GGUF"
        is OnDeviceEnginePick.LiteRt -> "Engine: $LITERT · ${(backend ?: LiteRtBackendKind.CPU).chatLabel}"
        is OnDeviceEnginePick.LiteRtOff -> GATE_OFF_LINE
        is OnDeviceEnginePick.Missing, OnDeviceEnginePick.None -> null
    }

    const val GATE_OFF_LINE = "Faster engine (LiteRT-LM) is off. This chat is not using that model."
}

package ai.droidcommand.llm.litert

/** Which on-phone engine a chat turn should use. GGUF is the default and stays that way until the owner picks otherwise. */
enum class OnDeviceEngineKind {
    GGUF,
    LITERT_LM,
}

/** Compute backends LiteRT-LM can be asked to use. The phone may not have GPU or NPU. */
enum class LiteRtBackendKind {
    CPU,
    GPU,
    NPU,
    ;

    val chatLabel: String
        get() = when (this) {
            CPU -> "CPU"
            GPU -> "GPU"
            NPU -> "NPU"
        }
}

/**
 * What this phone reports. [unknown] treats GPU and NPU as worth a try: the engine still falls back
 * to CPU (with a message) if loading them fails. Tests set the flags explicitly.
 */
data class LiteRtDeviceCapabilities(
    val gpuAvailable: Boolean = false,
    val npuAvailable: Boolean = false,
) {
    companion object {
        fun unknown(): LiteRtDeviceCapabilities = LiteRtDeviceCapabilities(gpuAvailable = true, npuAvailable = true)
    }
}

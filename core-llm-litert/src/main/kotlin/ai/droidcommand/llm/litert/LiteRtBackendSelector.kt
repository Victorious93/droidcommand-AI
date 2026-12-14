package ai.droidcommand.llm.litert

/** Result of picking a LiteRT-LM backend. [message] is a plain sentence when the request had to fall back to CPU. */
data class LiteRtBackendChoice(
    val backend: LiteRtBackendKind,
    val message: String? = null,
)

/**
 * Picks CPU, GPU or NPU. The owner's choice wins when the phone reports that backend; otherwise the turn
 * uses CPU and [LiteRtBackendChoice.message] says so. CPU is always the last resort — never a silent GPU/NPU run.
 */
object LiteRtBackendSelector {
    fun resolve(requested: LiteRtBackendKind, caps: LiteRtDeviceCapabilities): LiteRtBackendChoice {
        return when (requested) {
            LiteRtBackendKind.CPU -> LiteRtBackendChoice(LiteRtBackendKind.CPU)
            LiteRtBackendKind.GPU ->
                if (caps.gpuAvailable) {
                    LiteRtBackendChoice(LiteRtBackendKind.GPU)
                } else {
                    LiteRtBackendChoice(LiteRtBackendKind.CPU, cpuFallbackMessage(LiteRtBackendKind.GPU))
                }
            LiteRtBackendKind.NPU ->
                if (caps.npuAvailable) {
                    LiteRtBackendChoice(LiteRtBackendKind.NPU)
                } else {
                    LiteRtBackendChoice(LiteRtBackendKind.CPU, cpuFallbackMessage(LiteRtBackendKind.NPU))
                }
        }
    }

    fun cpuFallbackMessage(requested: LiteRtBackendKind): String = when (requested) {
        LiteRtBackendKind.CPU -> "This reply used CPU."
        LiteRtBackendKind.GPU -> "GPU is not available on this phone, so this reply used CPU."
        LiteRtBackendKind.NPU -> "NPU is not available on this phone, so this reply used CPU."
    }

    fun loadFailedFallbackMessage(requested: LiteRtBackendKind): String = when (requested) {
        LiteRtBackendKind.CPU -> "The faster engine could not start on CPU."
        LiteRtBackendKind.GPU -> "GPU could not start on this phone, so this reply used CPU."
        LiteRtBackendKind.NPU -> "NPU could not start on this phone, so this reply used CPU."
    }
}

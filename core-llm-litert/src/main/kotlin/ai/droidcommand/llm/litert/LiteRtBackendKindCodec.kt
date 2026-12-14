package ai.droidcommand.llm.litert

/** Wire name for the owner's backend pick. Unknown values become CPU, never GPU or NPU. */
object LiteRtBackendKindCodec {
    fun parse(raw: String?): LiteRtBackendKind = when (raw?.trim()?.uppercase()) {
        "GPU" -> LiteRtBackendKind.GPU
        "NPU" -> LiteRtBackendKind.NPU
        else -> LiteRtBackendKind.CPU
    }
}

package ai.droidcommand.app.ui.chat

import ai.droidcommand.llm.litert.OnDeviceEngineLabel
import ai.droidcommand.llm.litert.OnDeviceEngineSelection
import ai.droidcommand.llm.pchost.PcModelLocation
import ai.droidcommand.llm.routing.InferencePolicy

/** Owner-facing Chat header: GGUF stays "On device · {model}"; LiteRT-LM is named. */
object ChatEngineDisplay {
    fun subtitle(state: ChatUiState): String {
        if (state.inferencePolicy.routed) {
            val unconfirmed = state.inferencePolicy == InferencePolicy.CLOUD_FALLBACK && !state.cloudFallbackConfirmed
            return "Policy · " + (if (unconfirmed) InferencePolicy.PC_THEN_DEVICE.label else state.inferencePolicy.label)
        }
        state.activePcHost?.let { kind ->
            val saved = state.pcHosts[kind]
            val cloud = if (saved?.location == PcModelLocation.CLOUD_BACKED) " (cloud-backed)" else ""
            return "On your PC · ${kind.label} · ${saved?.model?.ifBlank { null } ?: "no model"}$cloud"
        }
        if (state.activeLocalModelId == null) return "${state.provider.label} · ${state.model}"
        val pick = OnDeviceEngineSelection.decide(
            state.activeLocalModelId,
            state.localModels.map { it.id }.toSet(),
            state.liteRtModels.map { it.id }.toSet(),
            state.fasterEngineEnabled,
        )
        return OnDeviceEngineLabel.chatSubtitle(
            pick,
            state.localModels.firstOrNull { it.id == state.activeLocalModelId }?.label,
            state.liteRtModels.firstOrNull { it.id == state.activeLocalModelId }?.label,
            state.liteRtBackend,
        ) ?: ("On device · " + (state.localModels.firstOrNull { it.id == state.activeLocalModelId }?.label ?: "model"))
    }

    fun engineLine(state: ChatUiState): String? {
        if (state.inferencePolicy.routed || state.activePcHost != null || state.activeLocalModelId == null) return null
        val pick = OnDeviceEngineSelection.decide(
            state.activeLocalModelId,
            state.localModels.map { it.id }.toSet(),
            state.liteRtModels.map { it.id }.toSet(),
            state.fasterEngineEnabled,
        )
        return OnDeviceEngineLabel.engineLine(pick, state.liteRtBackend)
    }
}

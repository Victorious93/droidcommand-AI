package ai.droidcommand.app.localmodels

import ai.droidcommand.llm.local.GgufMetadata
import ai.droidcommand.llm.local.ModelLoadAdmission
import ai.droidcommand.llm.local.ModelLoadDecision
import ai.droidcommand.victoriousos.AdmissionOutcome
import ai.droidcommand.victoriousos.GovernorGate
import ai.droidcommand.victoriousos.LoadSettings
import ai.droidcommand.victoriousos.ModelDescription
import ai.droidcommand.victoriousos.WorkloadPriority

/**
 * Adapts the ROM-side governor to DroidCommand's one-model-at-a-time GGUF backend.
 * It never unloads a separate process or calls privileged APIs directly.
 */
internal class VictoriousOsModelAdmission(
    private val gate: GovernorGate,
    private val ensureConnected: () -> Boolean = { true },
) : ModelLoadAdmission {
    override fun decide(
        modelId: String,
        sizeBytes: Long,
        quantization: String?,
        metadata: GgufMetadata?,
        requestedContextTokens: Int,
    ): ModelLoadDecision {
        if (!ensureConnected()) return ModelLoadDecision.Unavailable
        val model = ModelDescription(
            id = modelId,
            fileBytes = sizeBytes.takeIf { it > 0 },
            quantization = quantization,
            blockCount = metadata?.blockCount,
            embeddingLength = metadata?.embeddingLength,
            headCount = metadata?.headCount,
            headCountKv = metadata?.headCountKv,
            trainedContextLength = metadata?.contextLength,
        )
        return when (
            val answer = gate.requestLoad(
                model,
                LoadSettings(contextTokens = requestedContextTokens),
                WorkloadPriority.INTERACTIVE,
            )
        ) {
            is AdmissionOutcome.Admitted -> {
                if (answer.evict.isNotEmpty()) {
                    // The device may have models in another process. Never evict them
                    // on an AI admission suggestion without a confirmed owner action.
                    gate.onLoadFailed(modelId, "CANCELLED", "Required model eviction was not authorized")
                    ModelLoadDecision.Refused("Model load requires another resident model to be unloaded first")
                } else {
                    ModelLoadDecision.Accepted(answer.contextTokens)
                }
            }
            is AdmissionOutcome.Rejected -> ModelLoadDecision.Refused(answer.reason)
            is AdmissionOutcome.ServiceUnavailable -> ModelLoadDecision.Unavailable
        }
    }

    override fun onLoaded(modelId: String, residentBytes: Long, loadMs: Long) {
        // The native engine does not currently measure true peak RSS.
        // Send peak=0 (unknown), rather than mislabel weights as measured peak.
        gate.onLoaded(modelId, 0L, residentBytes, loadMs)
    }

    override fun onLoadFailed(modelId: String, outcome: String, detail: String) {
        gate.onLoadFailed(modelId, outcome, detail)
    }

    override fun onUnloaded(modelId: String) {
        gate.onUnloaded(modelId)
    }
}

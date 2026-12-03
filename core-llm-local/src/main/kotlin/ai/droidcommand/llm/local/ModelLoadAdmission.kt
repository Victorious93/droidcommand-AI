package ai.droidcommand.llm.local

/**
 * Device-neutral admission result before a native GGUF context is allocated.
 * Implementations must not allocate a model or evict another runtime on their own.
 */
sealed interface ModelLoadDecision {
    data class Accepted(val contextTokens: Int) : ModelLoadDecision

    data class Refused(val reason: String) : ModelLoadDecision

    data object Unavailable : ModelLoadDecision
}

/**
 * Optional advisor for an OS memory governor. Default null means the original stock-Android
 * RamFit path. The OS adapter maps its own permissioned decisions onto this contract.
 *
 * A policy demanding eviction of a model outside DroidCommand's process MUST return
 * [ModelLoadDecision.Refused] until the owning runtime explicitly confirms its unload.
 * The provider verifies GGUF integrity before calling [decide].
 */
interface ModelLoadAdmission {
    fun decide(
        modelId: String,
        sizeBytes: Long,
        quantization: String?,
        metadata: GgufMetadata?,
        requestedContextTokens: Int,
    ): ModelLoadDecision

    /** Best-effort accounting: these callbacks must not make an already-loaded model fail. */
    fun onLoaded(modelId: String, residentBytes: Long, loadMs: Long)

    /**
     * Same as [onLoaded] plus the process's measured peak resident memory in bytes during the load
     * ([peakBytes] is null when it could not be measured; never a guess). The default keeps
     * advisors written before this existed working unchanged.
     */
    fun onLoadedMeasured(modelId: String, residentBytes: Long, loadMs: Long, peakBytes: Long?) {
        onLoaded(modelId, residentBytes, loadMs)
    }

    fun onLoadFailed(modelId: String, outcome: String, detail: String)

    fun onUnloaded(modelId: String)
}

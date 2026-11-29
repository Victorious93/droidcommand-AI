package ai.droidcommand.victoriousos

/**
 * The subset of GGUF / ModelMetadata the governor needs. Built from DroidCommand-AI's
 * GgufMetadata + ModelMetadata + the on-disk file length — this adapter does not parse GGUF itself.
 */
data class ModelDescription(
    val id: String,
    val fileBytes: Long?,
    val parameterCount: Long? = null,
    val quantization: String? = null,
    val blockCount: Int? = null,
    val embeddingLength: Int? = null,
    val headCount: Int? = null,
    val headCountKv: Int? = null,
    val trainedContextLength: Int? = null,
    val vocabSize: Int? = null,
) {
    init {
        if (!id.matches(ID)) throw ContractException("bad model id")
        if (fileBytes == null && parameterCount == null) throw ContractException("need file size or parameter count")
    }

    fun toJson(): String = JsonLite.write(
        linkedMapOf<String, Any?>(
            "id" to id,
            "file_bytes" to fileBytes,
            "parameter_count" to parameterCount,
            "quantization" to quantization,
            "block_count" to blockCount,
            "embedding_length" to embeddingLength,
            "head_count" to headCount,
            "head_count_kv" to headCountKv,
            "context_length" to trainedContextLength,
            "vocab_size" to vocabSize,
        ).filterValues { it != null },
    )

    companion object {
        private val ID = Regex("^[A-Za-z0-9._:-]{1,96}$")
    }
}

data class LoadSettings(
    val contextTokens: Int,
    val batchTokens: Int = 512,
    val threads: Int = 4,
    val kvCacheType: String = "F16",
    val gpuLayers: Int = 0,
    val useMmap: Boolean = true,
) {
    fun toJson(): String = JsonLite.write(
        linkedMapOf(
            "context_tokens" to contextTokens,
            "batch_tokens" to batchTokens,
            "threads" to threads,
            "kv_cache_type" to kvCacheType,
            "gpu_layers" to gpuLayers,
            "use_mmap" to useMmap,
        ),
    )
}

enum class WorkloadPriority(val wire: String) {
    BACKGROUND("background"),
    FLEET_ASSIGNED("fleet_assigned"),
    INTERACTIVE("interactive"),
}

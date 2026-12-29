package ai.droidcommand.llm.local

/**
 * Pre-load RAM check for “Test this model on my phone.” An estimate, not a guarantee, and never a load.
 *
 * Compares estimated model weights plus context (KV cache) with the phone's current free RAM. Does not allocate,
 * unload, start a PC request, or fall back to the cloud.
 */
enum class MemoryPrecheckVerdict {
    /** Estimate is well under total and currently free RAM. Still an estimate. */
    FITS,

    /** It may load, but free RAM is tight or the estimate uses most of the device. */
    TIGHT,

    /** Estimate is larger than this phone can reasonably hold. Do not load. */
    TOO_LARGE,

    /** File size or phone RAM was missing, so no honest fit claim is possible. Do not load. */
    UNAVAILABLE,
}

/** Another on-phone GGUF that the pre-check may name as a smaller option. Naming it is not a switch. */
data class MemoryPrecheckCandidate(
    val id: String,
    val label: String,
    val fileBytes: Long?,
    val contextTokens: Int,
    val kvBytesPerToken: Long? = null,
)

data class MemoryPrecheckRequest(
    val modelId: String,
    val modelLabel: String,
    val fileBytes: Long?,
    val contextTokens: Int,
    val kvBytesPerToken: Long? = null,
    val totalRamBytes: Long?,
    val availableRamBytes: Long?,
    /** Other installed models, smallest first is not required — this object picks. */
    val smallerCandidates: List<MemoryPrecheckCandidate> = emptyList(),
    /**
     * A already-configured VictorLinux / PC-hosted endpoint label, or null when none is saved.
     * Passing a label does not connect, probe, or send.
     */
    val configuredPcHostLabel: String? = null,
    /** True only when this model already has a native context. The check never unloads it. */
    val alreadyLoaded: Boolean = false,
)

data class ContextPreview(val tokens: Int, val estimatedTotalBytes: Long)

data class MemoryPrecheckResult(
    val verdict: MemoryPrecheckVerdict,
    val modelId: String,
    val contextTokens: Int,
    val estimatedModelBytes: Long?,
    val estimatedContextBytes: Long?,
    val estimatedTotalBytes: Long?,
    val headroomBytes: Long?,
    val totalRamBytes: Long?,
    /** Always says this is an estimate, not a guarantee. */
    val summary: String,
    /** Plain-language next step when the model looks too large. Null otherwise. */
    val suggestion: String?,
    val suggestedModelId: String? = null,
    val suggestedModelLabel: String? = null,
    /**
     * Whether a *new* native allocation may be started by an explicit owner action.
     * False for TOO_LARGE and UNAVAILABLE. This object never starts that allocation itself.
     */
    val allowLoad: Boolean,
    /**
     * Whether the existing warm benchmark may run. True when the model is already loaded, or when a new load would
     * be allowed. False when the model is not loaded and the estimate is too large or missing.
     */
    val allowWarmBenchmark: Boolean,
    val claimsFits: Boolean,
    val startedLoad: Boolean = false,
    val startedPcRequest: Boolean = false,
    val startedCloudFallback: Boolean = false,
    val usesCacheFloor: Boolean = false,
    val contextPreview: ContextPreview? = null,
)

object LocalModelMemoryPrecheck {
    private const val ESTIMATE_NOT_GUARANTEE = "This is an estimate, not a guarantee."

    fun assess(request: MemoryPrecheckRequest): MemoryPrecheckResult {
        val file = request.fileBytes?.takeIf { it > 0L }
        val total = request.totalRamBytes?.takeIf { it > 0L }
        val available = request.availableRamBytes
        if (file == null || total == null) {
            return unavailable(request, file, total, available, missing = if (file == null) "the model file size" else "this phone's RAM")
        }
        val modelBytes = RamFit.estimateModelBytes(file)
        val contextBytes = RamFit.estimateContextBytes(request.contextTokens, request.kvBytesPerToken)
        val estimated = RamFit.addBytes(modelBytes, contextBytes)
        val headroom = available?.takeIf { it >= 0L }

        val ram = if (headroom != null) {
            RamFit.assess(file, request.contextTokens, total, headroom, request.kvBytesPerToken)
        } else {
            null
        }

        val verdict = when {
            estimated > RamFit.loadLimit(total) -> MemoryPrecheckVerdict.TOO_LARGE
            headroom == null -> MemoryPrecheckVerdict.UNAVAILABLE
            ram!!.verdict == RamFitVerdict.TOO_BIG -> MemoryPrecheckVerdict.TOO_LARGE
            ram.verdict == RamFitVerdict.TIGHT -> MemoryPrecheckVerdict.TIGHT
            else -> MemoryPrecheckVerdict.FITS
        }

        if (verdict == MemoryPrecheckVerdict.UNAVAILABLE) {
            return unavailable(request, file, total, available, missing = "how much RAM is free right now", modelBytes, contextBytes, estimated)
        }

        val allowLoad = verdict == MemoryPrecheckVerdict.FITS || verdict == MemoryPrecheckVerdict.TIGHT
        val suggestion = when {
            verdict == MemoryPrecheckVerdict.TOO_LARGE -> suggestion(request, total, headroom)
            !request.alreadyLoaded && headroom != null && estimated > headroom ->
                Suggestion(
                    "The estimate exceeds free RAM by about ${mb(estimated - headroom)} MB. " +
                        "Close unused apps and check again, or choose a smaller model.",
                )
            else -> Suggestion.none()
        }
        val floor = (request.kvBytesPerToken ?: 0L) < RamFit.KV_BYTES_PER_TOKEN
        val preview = if (!floor && !request.alreadyLoaded && headroom != null &&
            verdict != MemoryPrecheckVerdict.FITS
        ) {
            listOf(4096, 2048, 1024, 512).firstNotNullOfOrNull { tokens ->
                if (tokens >= request.contextTokens) return@firstNotNullOfOrNull null
                val fit = RamFit.assess(file, tokens, total, headroom, request.kvBytesPerToken)
                if (fit.verdict == RamFitVerdict.FITS) ContextPreview(tokens, fit.estimatedBytes) else null
            }
        } else {
            null
        }
        val summary = buildString {
            if (floor) append("Cache dimensions unavailable. Context memory is a lower bound. ")
            append(estimateBody(modelBytes, contextBytes, estimated, request.contextTokens, total, headroom))
            append(' ')
            append(
                when (verdict) {
                    MemoryPrecheckVerdict.FITS ->
                        if (floor) {
                            "Actual memory use may be higher. $ESTIMATE_NOT_GUARANTEE"
                        } else {
                            "Looks like this model can fit. $ESTIMATE_NOT_GUARANTEE"
                        }
                    MemoryPrecheckVerdict.TIGHT ->
                        "RAM looks tight, so the app may still be killed. $ESTIMATE_NOT_GUARANTEE"
                    MemoryPrecheckVerdict.TOO_LARGE ->
                        "This model looks too large for this phone. $ESTIMATE_NOT_GUARANTEE The model was not loaded."
                    MemoryPrecheckVerdict.UNAVAILABLE ->
                        "Could not estimate memory for this model. $ESTIMATE_NOT_GUARANTEE The model was not loaded."
                },
            )
        }
        return MemoryPrecheckResult(
            verdict = verdict,
            modelId = request.modelId,
            contextTokens = request.contextTokens,
            estimatedModelBytes = modelBytes,
            estimatedContextBytes = contextBytes,
            estimatedTotalBytes = estimated,
            headroomBytes = headroom,
            totalRamBytes = total,
            summary = summary,
            suggestion = suggestion.text,
            usesCacheFloor = floor,
            contextPreview = preview,
            suggestedModelId = suggestion.modelId,
            suggestedModelLabel = suggestion.modelLabel,
            allowLoad = allowLoad,
            allowWarmBenchmark = request.alreadyLoaded || allowLoad,
            claimsFits = verdict == MemoryPrecheckVerdict.FITS,
        )
    }

    private fun unavailable(
        request: MemoryPrecheckRequest,
        file: Long?,
        total: Long?,
        available: Long?,
        missing: String,
        modelBytes: Long? = file?.let(RamFit::estimateModelBytes),
        contextBytes: Long? = file?.let { RamFit.estimateContextBytes(request.contextTokens, request.kvBytesPerToken) },
        estimated: Long? = if (modelBytes != null && contextBytes != null) RamFit.addBytes(modelBytes, contextBytes) else null,
    ): MemoryPrecheckResult {
        val headroom = available?.takeIf { it >= 0L }
        val prefix = if (estimated != null && request.contextTokens > 0) {
            estimateBody(modelBytes!!, contextBytes!!, estimated, request.contextTokens, total, headroom) + " "
        } else {
            ""
        }
        return MemoryPrecheckResult(
            verdict = MemoryPrecheckVerdict.UNAVAILABLE,
            modelId = request.modelId,
            contextTokens = request.contextTokens,
            estimatedModelBytes = modelBytes,
            estimatedContextBytes = contextBytes,
            estimatedTotalBytes = estimated,
            headroomBytes = headroom,
            totalRamBytes = total,
            summary = prefix +
                "Could not estimate memory for this model ($missing was not available). " +
                "$ESTIMATE_NOT_GUARANTEE This is not a claim that the model fits. The model was not loaded.",
            suggestion = null,
            usesCacheFloor = contextBytes != null && (request.kvBytesPerToken ?: 0L) < RamFit.KV_BYTES_PER_TOKEN,
            allowLoad = false,
            allowWarmBenchmark = request.alreadyLoaded,
            claimsFits = false,
        )
    }

    private fun estimateBody(
        modelBytes: Long,
        contextBytes: Long,
        estimated: Long,
        contextTokens: Int,
        total: Long?,
        headroom: Long?,
    ): String {
        val phone = when {
            total != null && headroom != null ->
                "This phone has about ${mb(headroom)} MB free of ${mb(total)} MB right now."
            total != null ->
                "This phone reports about ${mb(total)} MB of RAM; free RAM was not available."
            else ->
                "This phone's RAM was not available."
        }
        return "About ${mb(modelBytes)} MB for the model and about ${mb(contextBytes)} MB for context " +
            "(${contextTokens.coerceAtLeast(0)} tokens), ${mb(estimated)} MB together. $phone"
    }

    private fun suggestion(
        request: MemoryPrecheckRequest,
        total: Long,
        headroom: Long?,
    ): Suggestion {
        val currentSize = request.fileBytes ?: Long.MAX_VALUE
        val pick = request.smallerCandidates
            .filter { it.id != request.modelId && (it.fileBytes ?: Long.MAX_VALUE) < currentSize }
            .mapNotNull { candidate ->
                val size = candidate.fileBytes?.takeIf { it > 0L } ?: return@mapNotNull null
                val fit = if (headroom != null) {
                    LocalModelMemoryPrecheck.assess(
                        MemoryPrecheckRequest(
                            modelId = candidate.id,
                            modelLabel = candidate.label,
                            fileBytes = size,
                            contextTokens = candidate.contextTokens,
                            kvBytesPerToken = candidate.kvBytesPerToken,
                            totalRamBytes = total,
                            availableRamBytes = headroom,
                        ),
                    )
                } else {
                    val estimated = RamFit.estimateBytes(size, candidate.contextTokens, candidate.kvBytesPerToken)
                    if (estimated > RamFit.loadLimit(total)) return@mapNotNull null
                    MemoryPrecheckResult(
                        verdict = MemoryPrecheckVerdict.FITS,
                        modelId = candidate.id,
                        contextTokens = candidate.contextTokens,
                        estimatedModelBytes = null,
                        estimatedContextBytes = null,
                        estimatedTotalBytes = estimated,
                        headroomBytes = null,
                        totalRamBytes = total,
                        summary = "",
                        suggestion = null,
                        allowLoad = true,
                        allowWarmBenchmark = true,
                        claimsFits = true,
                    )
                }
                if (fit.verdict == MemoryPrecheckVerdict.TOO_LARGE || fit.verdict == MemoryPrecheckVerdict.UNAVAILABLE) {
                    null
                } else {
                    Triple(candidate, size, fit.verdict)
                }
            }
            .sortedWith(
                compareBy<Triple<MemoryPrecheckCandidate, Long, MemoryPrecheckVerdict>>(
                    { if (it.third == MemoryPrecheckVerdict.FITS) 0 else 1 },
                    { it.second },
                ),
            )
            .firstOrNull()
            ?.first

        val smaller = pick?.let {
            "A smaller model on this phone: ${it.label}. " +
                "Select it yourself if you want to use it — this check does not switch models."
        }
        val pc = request.configuredPcHostLabel?.takeIf { it.isNotBlank() }?.let { label ->
            "Or use your configured $label from Settings → PC-hosted models. " +
                "This check does not start a PC request or send anything to the cloud."
        }
        val fallback = if (smaller == null && pc == null) {
            "Pick a smaller model, or set up a VictorLinux PC under Settings → PC-hosted models. " +
                "This check does not start a PC request, switch models, or use the cloud."
        } else {
            null
        }
        val text = listOfNotNull(smaller, pc, fallback).joinToString(" ")
        return Suggestion(text, pick?.id, pick?.label)
    }

    private fun mb(n: Long): Long = RamFit.roundedMb(n)

    private data class Suggestion(
        val text: String?,
        val modelId: String? = null,
        val modelLabel: String? = null,
    ) {
        companion object {
            fun none() = Suggestion(null)
        }
    }
}

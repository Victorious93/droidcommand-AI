package ai.droidcommand.llm.local

/** How an on-device GGUF is expected to sit in RAM, relative to what the device reports. */
enum class RamFitVerdict {
    /** Estimated working set is well under both total and currently available RAM. */
    FITS,

    /** It may load, but available RAM is tight or the estimate uses most of the device. */
    TIGHT,

    /** Estimated working set exceeds total RAM (or leaves too little for the OS). Do not load. */
    TOO_BIG,
}

data class RamFitAssessment(
    val estimatedBytes: Long,
    val verdict: RamFitVerdict,
    /** Safe to show: sizes in MB, never a path or token. */
    val reason: String,
)

/**
 * Rough RAM needed to *run* a GGUF, not just to store it.
 *
 * Weights ≈ the file (it is already quantized). On top of that: a runtime floor, a small fraction
 * of the file for scratch buffers, and a per-token KV-cache floor. Architecture is not parsed, so
 * the estimate errs high: a TOO_BIG verdict is safer than an uncatchable native OOM. Not a
 * substitute for llama.cpp's own allocator.
 */
object RamFit {
    internal const val RUNTIME_FLOOR_BYTES = 256L * 1024L * 1024L
    internal const val KV_BYTES_PER_TOKEN = 512L
    private const val MEGABYTE = 1024L * 1024L

    /** Weights plus a runtime/scratch floor. Does not include the KV cache. */
    fun estimateModelBytes(fileBytes: Long): Long {
        val file = fileBytes.coerceAtLeast(0L)
        val scratch = file / 20L // 5 %
        return addBytes(file, maxOf(RUNTIME_FLOOR_BYTES, scratch))
    }

    /** KV-cache guess for [contextTokens]. Uses [kvBytesPerToken] when the GGUF states it, else a low floor. */
    fun estimateContextBytes(contextTokens: Int, kvBytesPerToken: Long? = null): Long =
        multiplyBytes(contextTokens.coerceAtLeast(0).toLong(), maxOf(KV_BYTES_PER_TOKEN, kvBytesPerToken ?: 0L))

    // Inputs are nonnegative. Saturate impossible sizes so they cannot wrap into a fit.
    internal fun multiplyBytes(count: Long, bytes: Long): Long =
        if (count != 0L && bytes > Long.MAX_VALUE / count) Long.MAX_VALUE else count * bytes

    internal fun addBytes(left: Long, right: Long): Long =
        if (right > Long.MAX_VALUE - left) Long.MAX_VALUE else left + right

    internal fun loadLimit(total: Long): Long = total / 10 * 9 + total % 10 * 9 / 10

    internal fun roundedMb(bytes: Long): Long = if (bytes <= 0) 0L else (bytes - 1) / MEGABYTE + 1

    /**
     * Bytes the process is likely to need once the model is loaded at [contextTokens]. [kvBytesPerToken] is the
     * model's real cache cost when its GGUF states its shape ([GgufMetadata.kvBytesPerToken]); without it only the
     * [KV_BYTES_PER_TOKEN] floor is counted, which is far too low for a large window on a large model.
     */
    fun estimateBytes(fileBytes: Long, contextTokens: Int, kvBytesPerToken: Long? = null): Long =
        addBytes(estimateModelBytes(fileBytes), estimateContextBytes(contextTokens, kvBytesPerToken))

    fun assess(
        fileBytes: Long,
        contextTokens: Int,
        totalRamBytes: Long,
        availableRamBytes: Long,
        kvBytesPerToken: Long? = null,
    ): RamFitAssessment {
        val estimated = estimateBytes(fileBytes, contextTokens, kvBytesPerToken)
        val total = totalRamBytes.coerceAtLeast(0L)
        val available = availableRamBytes.coerceAtLeast(0L)
        val mb = { n: Long -> roundedMb(n) }
        val verdict = when {
            total <= 0L -> RamFitVerdict.TIGHT
            estimated > loadLimit(total) -> RamFitVerdict.TOO_BIG
            estimated > available -> RamFitVerdict.TIGHT
            estimated > total / 20 * 11 + total % 20 * 11 / 20 -> RamFitVerdict.TIGHT
            else -> RamFitVerdict.FITS
        }
        val reason = when (verdict) {
            RamFitVerdict.TOO_BIG -> {
                val limit = if (estimated > total) "more than this device's ${mb(total)} MB" else "above the 90% RAM safety limit"
                "This model needs about ${mb(estimated)} MB of RAM to run, $limit. Pick a smaller quantization."
            }
            RamFitVerdict.TIGHT ->
                "This model needs about ${mb(estimated)} MB of RAM (${mb(available)} MB free of ${mb(total)} MB). It may load, or the app may be killed."
            RamFitVerdict.FITS ->
                "About ${mb(estimated)} MB of RAM to run; ${mb(available)} MB free of ${mb(total)} MB."
        }
        return RamFitAssessment(estimated, verdict, reason)
    }

    fun label(verdict: RamFitVerdict): String = when (verdict) {
        RamFitVerdict.FITS -> "fits"
        RamFitVerdict.TIGHT -> "tight"
        RamFitVerdict.TOO_BIG -> "too big"
    }
}

/** Snapshot of device RAM. Android fills this from `ActivityManager.MemoryInfo`; tests inject numbers. */
fun interface DeviceMemory {
    fun snapshot(): MemorySnapshot
}

data class MemorySnapshot(val totalBytes: Long, val availableBytes: Long)

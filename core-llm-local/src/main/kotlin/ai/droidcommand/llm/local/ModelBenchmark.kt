package ai.droidcommand.llm.local

import ai.droidcommand.agent.Message
import ai.droidcommand.agent.Role

data class BenchmarkResult(val loadMillis: Long, val tokensGenerated: Int, val tokensPerSecond: Double)

/**
 * Measures load time and generation throughput through [InferenceBackend].
 * A "token" here is one streamed delta, which for llama.cpp is one token
 * but for other backends may not be. [nanoTime] is injectable so tests are
 * deterministic. This is the first real latency measurement in this
 * codebase; feed [BenchmarkResult.tokensPerSecond] to
 * `AiProviderInfo.measuredTokensPerSecond`.
 */
class ModelBenchmark(private val nanoTime: () -> Long = System::nanoTime) {
    fun run(backend: InferenceBackend, modelPath: String, contextTokens: Int, maxTokens: Int = 64): BenchmarkResult {
        val t0 = nanoTime()
        backend.load(modelPath, contextTokens)
        val t1 = nanoTime()
        var count = 0
        var t2 = t1
        try {
            backend.generate(
                GenerationRequest(null, listOf(Message(Role.USER, "Count from one to one hundred.")), maxTokens, 0.0),
            ) {
                count++
                true
            }
            // Stop the clock before unload(): releasing a native model can take real time and is not generation.
            t2 = nanoTime()
        } finally {
            backend.unload()
        }
        val genSeconds = (t2 - t1) / 1e9
        return BenchmarkResult((t1 - t0) / 1_000_000, count, if (genSeconds > 0) count / genSeconds else 0.0)
    }
}

/** Fixed, offline exercises. No chat history, tools or free-form prompts. */
enum class LabTask(val title: String, val prompt: String, internal val expected: String) {
    LAST_WORD("Last word", "Return only the last word of: amber blue green", "green"),
    QUANTITY("Quantity", "Send 3 boxes to Albany. Return only the number of boxes as a digit.", "3"),
}

/** Warm-run measurements. A backend callback is not necessarily one tokenizer token. */
data class WarmBenchmarkSample(
    val backend: BackendKind,
    val firstDeltaMillis: Double,
    val elapsedMillis: Double,
    val outputDeltas: Int,
    /** Highest observed resident memory for the app process, including the already-loaded model. */
    val observedPeakRssBytes: Long? = null,
    val generatedTokens: Int? = null,
    val exactMatch: Boolean? = null,
)

internal fun measureWarmBenchmark(
    backend: InferenceBackend,
    cancelled: () -> Boolean,
    memoryProbe: ProcessMemoryProbe? = null,
    task: LabTask? = null,
    nanoTime: () -> Long,
): WarmBenchmarkSample? {
    if (cancelled()) return null
    val memory = memoryProbe?.let(::BenchmarkRssSampler)
    memory?.capture()
    val start = nanoTime()
    var lastMemoryCheck = start
    var first: Long? = null
    var deltas = 0
    val maxTokens = 32
    val answer = task?.let { StringBuilder() }
    var truncated = false
    val generatedTokens = backend.generateWithTokenCount(
        GenerationRequest(null, listOf(Message(Role.USER, task?.prompt ?: "Count from one to one hundred.")), maxTokens, 0.0),
    ) { delta ->
        if (cancelled()) {
            false
        } else {
            if (delta.isNotEmpty()) {
                if (first == null) first = nanoTime()
                deltas++
                if (answer != null) {
                    if (delta.length > 128 - answer.length) truncated = true else answer.append(delta)
                }
            }
            if (memory != null) {
                val now = nanoTime()
                if (now - lastMemoryCheck >= 100_000_000L) {
                    memory.capture()
                    lastMemoryCheck = now
                }
            }
            true
        }
    }
    val stop = nanoTime()
    val firstDelta = first ?: return null
    if (cancelled() || firstDelta - start < 0 || stop - firstDelta < 0 || stop - start <= 0) return null
    memory?.capture()
    val peak = memory?.peakBytes
    return WarmBenchmarkSample(
        backend.kind,
        (firstDelta - start) / 1e6,
        (stop - start) / 1e6,
        deltas,
        peak,
        generatedTokens?.takeIf { it in 1..maxTokens },
        exactMatch = task?.let { !truncated && answer.toString().trim() == it.expected },
    )
}

private class BenchmarkRssSampler(private val probe: ProcessMemoryProbe) {
    var peakBytes: Long? = null
        private set

    fun capture() {
        val rss = runCatching { probe.read()?.rssBytes }.getOrNull()?.takeIf { it > 0L } ?: return
        peakBytes = maxOf(peakBytes ?: rss, rss)
    }
}

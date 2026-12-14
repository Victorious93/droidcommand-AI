package ai.droidcommand.llm.local

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WarmBenchmarkTest {
    private class Fake(private val deltas: List<String>) : InferenceBackend {
        override val kind = BackendKind.VULKAN
        override fun load(modelPath: String, contextTokens: Int) = error("must not load")
        override fun unload() = error("must not unload")
        override fun generate(request: GenerationRequest, onToken: (String) -> Boolean) {
            assertEquals(32, request.maxTokens)
            assertEquals(0.0, request.temperature)
            for (delta in deltas) if (!onToken(delta)) break
        }
    }

    @Test fun measuresOnlyNonemptyDeltasAndLabelsActualBackend() {
        val ticks = listOf(10L, 12L, 18L).iterator()
        val sample = measureWarmBenchmark(Fake(listOf("", "one", "two")), { false }) { ticks.next() * 1_000_000 }
        assertEquals(WarmBenchmarkSample(BackendKind.VULKAN, 2.0, 8.0, 2), sample)
    }

    @Test fun returnsNoResultForEmptyOrCancelledRuns() {
        assertNull(measureWarmBenchmark(Fake(listOf("")), { false }) { 1L })
        assertNull(measureWarmBenchmark(Fake(listOf("unreachable")), { true }) { error("cancel before clock") })
    }
}

package ai.droidcommand.llm.local

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WarmBenchmarkTest {
    private class Fake(private val deltas: List<String>, private val expectedPrompt: String? = null) : InferenceBackend {
        override val kind = BackendKind.VULKAN
        override fun load(modelPath: String, contextTokens: Int) = error("must not load")
        override fun unload() = error("must not unload")
        override fun generate(request: GenerationRequest, onToken: (String) -> Boolean) {
            if (expectedPrompt != null) assertEquals(expectedPrompt, request.messages.single().content)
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

    @Test fun reportsHighestSampledRssAndNeverReadsLifetimePeakAsRss() {
        val ticks = listOf(0L, 1L, 1L, 50L, 105L, 125L).iterator()
        val readings = listOf(100L, 500L, 200L).iterator()
        val probe = object : ProcessMemoryProbe {
            override fun read() = ProcessMemorySample(Long.MAX_VALUE, readings.next())
            override fun resetPeak() = error("benchmark must not reset process-wide counters")
        }
        val sample = measureWarmBenchmark(Fake(listOf("one", "two", "three")), { false }, probe) {
            ticks.next() * 1_000_000
        }
        assertEquals(WarmBenchmarkSample(BackendKind.VULKAN, 1.0, 125.0, 3, 500L), sample)
        assertEquals(false, readings.hasNext())
    }

    @Test fun leavesRssUnknownWhenReadingsFailButKeepsTiming() {
        val ticks = listOf(0L, 1L, 1L, 2L).iterator()
        var count = 0
        val probe = object : ProcessMemoryProbe {
            override fun read(): ProcessMemorySample? {
                if (count++ == 0) throw java.io.IOException("unavailable")
                return ProcessMemorySample(900L, null)
            }
        }
        val sample = measureWarmBenchmark(Fake(listOf("one")), { false }, probe) {
            ticks.next() * 1_000_000
        }
        assertEquals(WarmBenchmarkSample(BackendKind.VULKAN, 1.0, 2.0, 1), sample)
    }

    @Test fun usesOnlyExactBackendTokenCountIndependentlyOfTextFragments() {
        for ((count, expected) in listOf(3 to 3, 33 to null)) {
            val fake = Fake(listOf("one fragment"))
            val counted = object : InferenceBackend by fake {
                override fun generateWithTokenCount(request: GenerationRequest, onToken: (String) -> Boolean): Int {
                    fake.generate(request, onToken)
                    return count
                }
            }
            val ticks = listOf(0L, 1L, 2L).iterator()
            val sample = measureWarmBenchmark(counted, { false }) { ticks.next() * 1_000_000 }
            assertEquals(WarmBenchmarkSample(BackendKind.VULKAN, 1.0, 2.0, 1, generatedTokens = expected), sample)
        }
    }

    @Test fun discardsPartialCountWhenCancelledDuringGeneration() {
        val fake = Fake(listOf("first text"))
        var cancelled = false
        val counted = object : InferenceBackend by fake {
            override fun generateWithTokenCount(request: GenerationRequest, onToken: (String) -> Boolean): Int {
                fake.generate(request, onToken)
                cancelled = true
                return 3
            }
        }
        val ticks = listOf(0L, 1L, 2L).iterator()
        assertNull(measureWarmBenchmark(counted, { cancelled }) { ticks.next() * 1_000_000 })
    }

    @Test fun returnsNoResultForEmptyOrCancelledRuns() {
        assertNull(measureWarmBenchmark(Fake(listOf("")), { false }) { 1L })
        assertNull(measureWarmBenchmark(Fake(listOf("unreachable")), { true }) { error("cancel before clock") })
    }

    @Test fun routesOnlyTheChosenExercise() {
        val ticks = listOf(0L, 1L, 2L).iterator()
        val backend = Fake(listOf("3"), LabTask.QUANTITY.prompt)
        val sample = measureWarmBenchmark(backend, { false }, task = LabTask.QUANTITY) { ticks.next() }
        assertEquals(true, sample?.exactMatch)
    }

    @Test fun scoresBoundedAnswersWithoutKeepingGeneratedText() {
        fun trial(vararg pieces: String): Boolean? {
            val ticks = listOf(0L, 1L, 2L).iterator()
            return measureWarmBenchmark(Fake(pieces.toList()), { false }, task = LabTask.LAST_WORD) {
                ticks.next()
            }?.exactMatch
        }
        assertEquals(true, trial(" gr", "een\n"))
        assertEquals(false, trial("green", " extra"))
        assertEquals(false, trial("green", " ".repeat(129)))
        assertNull(trial(""))
    }
}

package ai.droidcommand.llm.local

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LocalBenchmarkGateTest {
    private val mb = 1024L * 1024L
    private val sample = WarmBenchmarkSample(
        backend = BackendKind.CPU,
        firstDeltaMillis = 25.0,
        elapsedMillis = 1_000.0,
        outputDeltas = 16,
        observedPeakRssBytes = 400L * mb,
        generatedTokens = 16,
    )

    private fun request(
        fileMb: Long? = 100,
        totalGb: Long? = 8,
        freeGb: Long? = 5,
        alreadyLoaded: Boolean = false,
        smaller: List<MemoryPrecheckCandidate> = emptyList(),
        pcHost: String? = "VictorLinux PC (Ollama · qwen2.5:14b)",
    ) = MemoryPrecheckRequest(
        modelId = "qwen",
        modelLabel = "Qwen 0.5B",
        fileBytes = fileMb?.let { it * mb },
        contextTokens = 2048,
        totalRamBytes = totalGb?.let { it * 1024 * mb },
        availableRamBytes = freeGb?.let { it * 1024 * mb },
        smallerCandidates = smaller,
        configuredPcHostLabel = pcHost,
        alreadyLoaded = alreadyLoaded,
    )

    @Test
    fun `a fitting model reports measured backend speed and peak separately from the estimate`() {
        var measured = 0
        val report = LocalBenchmarkGate.run(request(alreadyLoaded = true), requestedBackend = BackendKind.CPU) {
            measured++
            sample
        }
        assertEquals(1, measured)
        assertTrue(report.measureInvoked)
        assertEquals(MemoryPrecheckVerdict.FITS, report.precheck.verdict)
        assertTrue(report.precheck.claimsFits)
        assertEquals(sample, report.sample)
        assertEquals(BackendKind.CPU, report.actualBackend)
        assertNull(report.fallbackFrom)
        assertFalse(report.unsupportedBackend)
        assertFalse(report.startedLoad)
        assertFalse(report.startedPcRequest)
        assertFalse(report.startedCloudFallback)
        assertNotNull(report.precheck.estimatedTotalBytes)
        assertNotNull(report.sample!!.observedPeakRssBytes)
        assertTrue(report.sample!!.observedPeakRssBytes != report.precheck.estimatedTotalBytes)
        assertEquals(25.0, report.sample!!.firstDeltaMillis)
        assertEquals(16.0, report.sample!!.generatedTokens!! * 1_000.0 / report.sample!!.elapsedMillis)
    }

    @Test
    fun `an obviously too-large model never invokes measure or reroutes`() {
        var measured = 0
        val report = LocalBenchmarkGate.run(
            request(
                fileMb = 6L * 1024,
                totalGb = 2,
                freeGb = 1,
                smaller = listOf(MemoryPrecheckCandidate("smol", "SmolLM2 360M", 140L * mb, 2048)),
            ),
        ) {
            measured++
            error("must not measure")
        }
        assertEquals(0, measured)
        assertFalse(report.measureInvoked)
        assertEquals(MemoryPrecheckVerdict.TOO_LARGE, report.precheck.verdict)
        assertFalse(report.claimsFits)
        assertNull(report.sample)
        assertNull(report.actualBackend)
        assertFalse(report.startedLoad)
        assertFalse(report.startedPcRequest)
        assertFalse(report.startedCloudFallback)
        assertEquals("smol", report.precheck.suggestedModelId)
        assertNotNull(report.notice)
        assertTrue(report.notice!!.contains("did not load"))
        assertTrue(report.notice!!.contains("PC request"))
        assertTrue(report.notice!!.contains("cloud"))
        assertTrue(report.notice!!.contains("SmolLM2 360M"))
    }

    @Test
    fun `an unavailable estimate never invokes measure or claims a fit`() {
        var measured = 0
        val report = LocalBenchmarkGate.run(request(fileMb = null)) {
            measured++
            sample
        }
        assertEquals(0, measured)
        assertFalse(report.measureInvoked)
        assertEquals(MemoryPrecheckVerdict.UNAVAILABLE, report.precheck.verdict)
        assertFalse(report.claimsFits)
        assertNull(report.sample)
        assertFalse(report.startedLoad)
        assertTrue(report.notice!!.contains("was not available"))
        assertTrue(report.notice!!.contains("PC request"))
    }

    @Test
    fun `a too-large model that is already loaded is measured without unloading or loading again`() {
        var measured = 0
        val report = LocalBenchmarkGate.run(
            request(fileMb = 6L * 1024, totalGb = 2, freeGb = 1, alreadyLoaded = true),
        ) {
            measured++
            sample
        }
        assertEquals(1, measured)
        assertEquals(sample, report.sample)
        assertFalse(report.startedLoad)
        assertEquals(MemoryPrecheckVerdict.TOO_LARGE, report.precheck.verdict)
        assertFalse(report.precheck.claimsFits)
    }

    @Test
    fun `an unsupported requested backend is labelled as a fallback of the engine that actually ran`() {
        val vulkanSample = sample.copy(backend = BackendKind.CPU)
        val report = LocalBenchmarkGate.run(request(alreadyLoaded = true), requestedBackend = BackendKind.VULKAN) {
            vulkanSample
        }
        assertEquals(BackendKind.CPU, report.actualBackend)
        assertEquals(BackendKind.VULKAN, report.fallbackFrom)
        assertTrue(report.unsupportedBackend)
        assertEquals(vulkanSample, report.sample)
        assertNotNull(report.notice)
        assertTrue(report.notice!!.contains("CPU"))
        assertTrue(report.notice!!.contains("Vulkan"))
        assertTrue(report.notice!!.contains("fallback"))
        assertFalse(report.startedLoad)
    }

    @Test
    fun `an unsupported backend exception is labelled honestly and does not load or reroute`() {
        val report = LocalBenchmarkGate.run(request(alreadyLoaded = true), requestedBackend = BackendKind.OPENCL) {
            throw InferenceException("OpenCL is unsupported on this device")
        }
        assertNull(report.sample)
        assertTrue(report.unsupportedBackend)
        assertEquals(BackendKind.OPENCL, report.fallbackFrom)
        assertTrue(report.notice!!.contains("does not support"))
        assertTrue(report.notice!!.contains("did not load"))
        assertFalse(report.startedLoad)
        assertFalse(report.startedPcRequest)
        assertFalse(report.startedCloudFallback)
    }

    @Test
    fun `a null sample on an unloaded fitting model keeps the existing chat-first notice`() {
        val report = LocalBenchmarkGate.run(request(alreadyLoaded = false)) { null }
        assertTrue(report.measureInvoked)
        assertNull(report.sample)
        assertTrue(report.notice!!.contains("Get a reply from this model in on-device Chat"))
        assertTrue(report.notice!!.contains("was not changed"))
        assertFalse(report.startedLoad)
    }
}

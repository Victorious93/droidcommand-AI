package ai.droidcommand.llm.local

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LocalModelMemoryPrecheckTest {
    private val mb = 1024L * 1024L

    private fun request(
        fileMb: Long? = 100,
        contextTokens: Int = 2048,
        totalGb: Long? = 8,
        freeGb: Long? = 5,
        alreadyLoaded: Boolean = false,
        smaller: List<MemoryPrecheckCandidate> = emptyList(),
        pcHost: String? = null,
        label: String = "Qwen 0.5B",
        id: String = "qwen",
    ) = MemoryPrecheckRequest(
        modelId = id,
        modelLabel = label,
        fileBytes = fileMb?.let { it * mb },
        contextTokens = contextTokens,
        totalRamBytes = totalGb?.let { it * 1024 * mb },
        availableRamBytes = freeGb?.let { it * 1024 * mb },
        smallerCandidates = smaller,
        configuredPcHostLabel = pcHost,
        alreadyLoaded = alreadyLoaded,
    )

    @Test
    fun `a small model on a roomy phone is an estimate that can fit`() {
        val r = LocalModelMemoryPrecheck.assess(request())
        assertEquals(MemoryPrecheckVerdict.FITS, r.verdict)
        assertTrue(r.claimsFits)
        assertTrue(r.allowLoad)
        assertTrue(r.allowWarmBenchmark)
        assertFalse(r.startedLoad)
        assertFalse(r.startedPcRequest)
        assertFalse(r.startedCloudFallback)
        assertNotNull(r.estimatedModelBytes)
        assertNotNull(r.estimatedContextBytes)
        assertEquals(r.estimatedModelBytes!! + r.estimatedContextBytes!!, r.estimatedTotalBytes)
        assertEquals(5L * 1024 * mb, r.headroomBytes)
        assertTrue(r.summary.contains("estimate, not a guarantee", ignoreCase = true))
        assertTrue(r.summary.contains("MB"))
        assertTrue(r.summary.contains("2048"))
        assertTrue(r.summary.contains("free"))
        assertNull(r.suggestion)
    }

    @Test
    fun `an obviously too-large model is refused without loading or rerouting`() {
        val smaller = MemoryPrecheckCandidate("smol", "SmolLM2 360M", 140L * mb, 2048)
        val r = LocalModelMemoryPrecheck.assess(
            request(
                fileMb = 6L * 1024,
                totalGb = 2,
                freeGb = 1,
                smaller = listOf(smaller),
                pcHost = "VictorLinux PC (Ollama · qwen2.5:14b)",
            ),
        )
        assertEquals(MemoryPrecheckVerdict.TOO_LARGE, r.verdict)
        assertFalse(r.claimsFits)
        assertFalse(r.allowLoad)
        assertFalse(r.allowWarmBenchmark)
        assertFalse(r.startedLoad)
        assertFalse(r.startedPcRequest)
        assertFalse(r.startedCloudFallback)
        assertTrue(r.summary.contains("too large", ignoreCase = true))
        assertTrue(r.summary.contains("estimate, not a guarantee", ignoreCase = true))
        assertTrue(r.summary.contains("was not loaded"))
        val suggestion = r.suggestion
        assertNotNull(suggestion)
        assertEquals("smol", r.suggestedModelId)
        assertEquals("SmolLM2 360M", r.suggestedModelLabel)
        assertTrue(suggestion.contains("SmolLM2 360M"))
        assertTrue(suggestion.contains("does not switch models"))
        assertTrue(suggestion.contains("VictorLinux PC (Ollama · qwen2.5:14b)"))
        assertTrue(suggestion.contains("does not start a PC request"))
        assertTrue(suggestion.contains("cloud"))
    }

    @Test
    fun `a too-large model with no smaller option and no PC still does not load or reroute`() {
        val r = LocalModelMemoryPrecheck.assess(request(fileMb = 6L * 1024, totalGb = 2, freeGb = 1))
        assertEquals(MemoryPrecheckVerdict.TOO_LARGE, r.verdict)
        assertFalse(r.allowLoad)
        assertFalse(r.startedLoad)
        assertFalse(r.startedPcRequest)
        assertFalse(r.startedCloudFallback)
        assertNotNull(r.suggestion)
        assertTrue(r.suggestion!!.contains("smaller model"))
        assertTrue(r.suggestion!!.contains("VictorLinux PC"))
        assertTrue(r.suggestion!!.contains("does not start a PC request"))
        assertNull(r.suggestedModelId)
    }

    @Test
    fun `a too-large model that is already loaded is not unloaded and may be measured`() {
        val r = LocalModelMemoryPrecheck.assess(request(fileMb = 6L * 1024, totalGb = 2, freeGb = 1, alreadyLoaded = true))
        assertEquals(MemoryPrecheckVerdict.TOO_LARGE, r.verdict)
        assertFalse(r.allowLoad)
        assertTrue(r.allowWarmBenchmark)
        assertFalse(r.startedLoad)
        assertFalse(r.claimsFits)
    }

    @Test
    fun `a missing file size is unavailable and never claims a fit`() {
        val r = LocalModelMemoryPrecheck.assess(request(fileMb = null))
        assertEquals(MemoryPrecheckVerdict.UNAVAILABLE, r.verdict)
        assertFalse(r.claimsFits)
        assertFalse(r.allowLoad)
        assertFalse(r.allowWarmBenchmark)
        assertFalse(r.startedLoad)
        assertTrue(r.summary.contains("Could not estimate"))
        assertTrue(r.summary.contains("not a claim that the model fits"))
        assertTrue(r.summary.contains("was not loaded"))
        assertNull(r.suggestion)
    }

    @Test
    fun `missing total RAM is unavailable and never claims a fit`() {
        val r = LocalModelMemoryPrecheck.assess(request(totalGb = null, freeGb = 5))
        assertEquals(MemoryPrecheckVerdict.UNAVAILABLE, r.verdict)
        assertFalse(r.claimsFits)
        assertFalse(r.allowLoad)
        assertFalse(r.startedLoad)
        assertTrue(r.summary.contains("this phone's RAM"))
    }

    @Test
    fun `missing free RAM is unavailable unless the model is already obviously too large`() {
        val missingHeadroom = LocalModelMemoryPrecheck.assess(request(freeGb = null))
        assertEquals(MemoryPrecheckVerdict.UNAVAILABLE, missingHeadroom.verdict)
        assertFalse(missingHeadroom.claimsFits)
        assertFalse(missingHeadroom.allowLoad)
        assertTrue(missingHeadroom.summary.contains("how much RAM is free"))

        val tooBigAnyway = LocalModelMemoryPrecheck.assess(request(fileMb = 6L * 1024, totalGb = 2, freeGb = null))
        assertEquals(MemoryPrecheckVerdict.TOO_LARGE, tooBigAnyway.verdict)
        assertFalse(tooBigAnyway.claimsFits)
        assertFalse(tooBigAnyway.allowLoad)
    }

    @Test
    fun `an already loaded model with an unavailable estimate may still be measured`() {
        val r = LocalModelMemoryPrecheck.assess(request(fileMb = null, alreadyLoaded = true))
        assertEquals(MemoryPrecheckVerdict.UNAVAILABLE, r.verdict)
        assertFalse(r.claimsFits)
        assertFalse(r.allowLoad)
        assertTrue(r.allowWarmBenchmark)
        assertFalse(r.startedLoad)
    }

    @Test
    fun `a larger candidate is never suggested as the smaller option`() {
        val larger = MemoryPrecheckCandidate("huge", "Huge 70B", 40L * 1024 * mb, 4096)
        val r = LocalModelMemoryPrecheck.assess(
            request(fileMb = 6L * 1024, totalGb = 2, freeGb = 1, smaller = listOf(larger)),
        )
        assertEquals(MemoryPrecheckVerdict.TOO_LARGE, r.verdict)
        assertNull(r.suggestedModelId)
        assertTrue(r.suggestion!!.contains("Pick a smaller model"))
    }

    @Test
    fun `tight RAM does not claim a fit but still allows an explicit load`() {
        val r = LocalModelMemoryPrecheck.assess(request(fileMb = 1_000, totalGb = 4, freeGb = 0))
        assertEquals(MemoryPrecheckVerdict.TIGHT, r.verdict)
        assertFalse(r.claimsFits)
        assertTrue(r.allowLoad)
        assertTrue(r.summary.contains("tight", ignoreCase = true))
        assertTrue(r.summary.contains("estimate, not a guarantee", ignoreCase = true))
    }

    @Test
    fun `a cold model shows the RAM deficit without changing the warm path`() {
        val cold = request(fileMb = 100, contextTokens = 2048, freeGb = 0)
        val result = LocalModelMemoryPrecheck.assess(cold)
        assertTrue(result.suggestion.orEmpty().contains("357 MB"))
        assertTrue(result.allowLoad)
        assertNull(LocalModelMemoryPrecheck.assess(cold.copy(alreadyLoaded = true)).suggestion)
    }

    @Test
    fun `impossible sizes never wrap into a loadable model`() {
        val inputs = listOf(
            request().copy(fileBytes = Long.MAX_VALUE),
            request().copy(kvBytesPerToken = Long.MAX_VALUE),
            request(contextTokens = 1).copy(kvBytesPerToken = Long.MAX_VALUE - mb),
        )
        for (input in inputs) {
            val result = LocalModelMemoryPrecheck.assess(input)
            assertEquals(Long.MAX_VALUE, result.estimatedTotalBytes)
            assertEquals(MemoryPrecheckVerdict.TOO_LARGE, result.verdict)
            assertFalse(result.allowLoad)
            assertFalse(result.allowWarmBenchmark)
            assertFalse(result.summary.contains("-"))
            val fit = RamFit.assess(input.fileBytes!!, input.contextTokens, input.totalRamBytes!!, input.availableRamBytes!!, input.kvBytesPerToken)
            assertEquals(RamFitVerdict.TOO_BIG, fit.verdict)
        }
    }

    @Test
    fun `missing cache data labels the floor without changing load policy`() {
        val result = LocalModelMemoryPrecheck.assess(request())
        assertTrue(result.usesCacheFloor)
        assertTrue(result.summary.contains("lower bound"))
        assertNull(result.contextPreview)
        assertTrue(result.allowLoad)
        assertTrue(LocalModelMemoryPrecheck.assess(request(freeGb = null)).usesCacheFloor)
    }

    @Test
    fun `preview picks largest comfortable smaller context without changing the current gate`() {
        val input = request(fileMb = 256, contextTokens = 4096, totalGb = 4, freeGb = 2)
            .copy(kvBytesPerToken = mb)
        val result = LocalModelMemoryPrecheck.assess(input)
        assertEquals(MemoryPrecheckVerdict.TOO_LARGE, result.verdict)
        assertEquals(ContextPreview(1024, 1536 * mb), result.contextPreview)
        assertFalse(result.allowLoad)
        assertEquals(4096, result.contextTokens)
        assertNull(LocalModelMemoryPrecheck.assess(input.copy(alreadyLoaded = true)).contextPreview)
        assertNull(LocalModelMemoryPrecheck.assess(input.copy(availableRamBytes = 0)).contextPreview)
        assertNull(LocalModelMemoryPrecheck.assess(input.copy(kvBytesPerToken = Long.MAX_VALUE)).contextPreview)
        assertNull(LocalModelMemoryPrecheck.assess(input.copy(contextTokens = 1024)).contextPreview)
    }
}

package ai.droidcommand.app.ui.models

import ai.droidcommand.llm.local.BackendKind
import ai.droidcommand.llm.local.MemoryPrecheckResult
import ai.droidcommand.llm.local.MemoryPrecheckVerdict
import ai.droidcommand.llm.local.RamFitVerdict
import ai.droidcommand.llm.local.SavedSpeedTest
import ai.droidcommand.llm.local.WarmBenchmarkSample
import ai.droidcommand.llm.local.WillItRunVerdict
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ModelsPresentationTest {
    private data class Row(val name: String, val verdict: WillItRunVerdict, val size: Long)

    private fun order(vararg rows: Row) =
        ModelsPresentation.orderedByFit(rows.toList(), { it.verdict }, { it.size }).map { it.name }

    @Test
    fun `sizes read in MB below one GiB and GB above`() {
        assertEquals("0 MB", ModelsPresentation.sizeLabel(0))
        assertEquals("468 MB", ModelsPresentation.sizeLabel(468L * 1024 * 1024))
        assertEquals("1023 MB", ModelsPresentation.sizeLabel(1023L * 1024 * 1024))
        assertEquals("1.0 GB", ModelsPresentation.sizeLabel(1024L * 1024 * 1024))
        assertEquals("2.5 GB", ModelsPresentation.sizeLabel((2.5 * 1024 * 1024 * 1024).toLong()))
    }

    @Test
    fun `a negative size is shown as zero rather than a negative number`() {
        assertEquals("0 MB", ModelsPresentation.sizeLabel(-5))
    }

    @Test
    fun `counts are short and never round up into four digits`() {
        assertEquals("0", ModelsPresentation.countLabel(0))
        assertEquals("950", ModelsPresentation.countLabel(950))
        assertEquals("1K", ModelsPresentation.countLabel(1_000))
        assertEquals("1.2K", ModelsPresentation.countLabel(1_234))
        assertEquals("12K", ModelsPresentation.countLabel(12_345))
        assertEquals("999K", ModelsPresentation.countLabel(999_499))
        assertEquals("1M", ModelsPresentation.countLabel(999_500))
        assertEquals("3.4M", ModelsPresentation.countLabel(3_400_000))
        assertEquals("2.1B", ModelsPresentation.countLabel(2_100_000_000))
    }

    @Test
    fun `models that fit come first, then tight, then too big, smallest first in each group`() {
        val result = order(
            Row("huge", WillItRunVerdict.TOO_BIG, 9_000),
            Row("tight-small", WillItRunVerdict.TIGHT, 1_000),
            Row("fits-big", WillItRunVerdict.GOOD, 800),
            Row("fits-small", WillItRunVerdict.GOOD, 300),
            Row("tight-big", WillItRunVerdict.TIGHT, 2_000),
        )
        assertEquals(listOf("fits-small", "fits-big", "tight-small", "tight-big", "huge"), result)
    }

    @Test
    fun `ordering keeps equal rows in their original order`() {
        val result = order(
            Row("a", WillItRunVerdict.GOOD, 100),
            Row("b", WillItRunVerdict.GOOD, 100),
            Row("c", WillItRunVerdict.GOOD, 100),
        )
        assertEquals(listOf("a", "b", "c"), result)
    }

    @Test
    fun `every fit verdict has distinct words and a tone that is not the same as another verdict`() {
        val verdicts = WillItRunVerdict.entries
        assertEquals(verdicts.size, verdicts.map { ModelsPresentation.fitText(it) }.toSet().size)
        assertEquals(verdicts.size, verdicts.map { ModelsPresentation.fitTone(it) }.toSet().size)
        assertEquals("Good", ModelsPresentation.fitText(WillItRunVerdict.GOOD))
        assertEquals("Tight", ModelsPresentation.fitText(WillItRunVerdict.TIGHT))
        assertEquals("Too big", ModelsPresentation.fitText(WillItRunVerdict.TOO_BIG))
        assertEquals("Too big", ModelsPresentation.ramFitText(RamFitVerdict.TOO_BIG))
    }

    @Test
    fun `download button names the size when known`() {
        assertEquals("Download", ModelsPresentation.downloadButtonLabel(null))
        assertEquals("Download", ModelsPresentation.downloadButtonLabel(0))
        assertEquals("Download 468 MB", ModelsPresentation.downloadButtonLabel(468L * 1024 * 1024))
    }

    @Test
    fun `saved speed tests stay local and name tokens per second`() {
        val sample = SavedSpeedTest(
            modelId = "m1",
            tokensPerSecond = 12.5,
            backend = "CPU",
            savedAtMs = 1,
            loadMillis = 800,
            firstTextMillis = 25.0,
        )
        val lines = ModelsPresentation.savedSpeedTestLines(sample)
        assertTrue(lines.first().contains("Saved on this phone"))
        assertTrue(lines.first().contains("12.5 tokens/s"))
        assertTrue(lines.any { it.contains("Load: 800 ms") })
        assertTrue(ModelsPresentation.savedSpeedTestLines(null).isEmpty())
    }

    @Test
    fun `suggested searches never include a family the free-license search would refuse`() {
        val lowered = ModelsPresentation.SEARCH_SUGGESTIONS.map { it.lowercase() }
        assertFalse(lowered.any { it == "llama" || it == "gemma" })
    }

    @Test
    fun `a repo id splits into owner and name`() {
        assertEquals("Qwen" to "Qwen2.5-0.5B-Instruct-GGUF", ModelsPresentation.splitRepoId("Qwen/Qwen2.5-0.5B-Instruct-GGUF"))
    }

    @Test
    fun `an id without an owner, or with an empty half, is kept whole`() {
        assertEquals(null to "justaname", ModelsPresentation.splitRepoId("justaname"))
        assertEquals(null to "/name", ModelsPresentation.splitRepoId("/name"))
        assertEquals(null to "owner/", ModelsPresentation.splitRepoId("owner/"))
    }

    @Test
    fun `only the Q4_K_M quant is tagged as a common pick`() {
        assertTrue(ModelsPresentation.isCommonPick("Q4_K_M"))
        assertTrue(ModelsPresentation.isCommonPick("q4_k_m"))
        assertFalse(ModelsPresentation.isCommonPick("Q8_0"))
        assertFalse(ModelsPresentation.isCommonPick(null))
    }

    @Test
    fun `a blank query is not searchable and a real one is trimmed`() {
        assertNull(ModelsPresentation.searchable(""))
        assertNull(ModelsPresentation.searchable("   "))
        assertEquals("qwen 0.5b", ModelsPresentation.searchable("  qwen 0.5b "))
    }

    @Test
    fun `warm benchmark names the measured backend and does not call stream fragments tokens`() {
        val sample = WarmBenchmarkSample(BackendKind.VULKAN, 25.25, 1_250.0, 20, 5_767_168L)
        assertEquals(
            listOf(
                "Measured — not the estimate above",
                "Engine that ran: Vulkan",
                "Time to first token: 25.3 ms (measured)",
                "Generation speed: 16.0 text fragments/s (measured)",
                "Peak app memory: 5.5 MiB (measured; includes the loaded model and other app work; not GPU memory)",
            ),
            ModelsPresentation.warmBenchmarkLines("model", "model", sample),
        )
    }

    @Test
    fun `warm benchmark displays true token throughput without relabeling first text`() {
        val sample = WarmBenchmarkSample(BackendKind.CPU, 10.0, 500.0, 2, generatedTokens = 3)
        val lines = ModelsPresentation.warmBenchmarkLines("model", "model", sample)
        assertEquals("Time to first token: 10.0 ms (measured)", lines[2])
        assertEquals("Generation speed: 6.0 tokens/s including prompt processing (measured)", lines[3])
    }

    @Test
    fun `warm benchmark results do not carry over to another model`() {
        val sample = WarmBenchmarkSample(BackendKind.CPU, 5.0, 100.0, 8)
        assertEquals(
            "Peak app memory: not measured",
            ModelsPresentation.warmBenchmarkLines("model", "model", sample).last(),
        )
        assertTrue(ModelsPresentation.warmBenchmarkLines("other", "model", sample).isEmpty())
        assertTrue(ModelsPresentation.warmBenchmarkLines(null, "model", sample).isEmpty())
        assertTrue(ModelsPresentation.warmBenchmarkLines("model", "model", null).isEmpty())
    }

    @Test
    fun `measured readout names a fallback engine honestly`() {
        val sample = WarmBenchmarkSample(BackendKind.CPU, 12.0, 200.0, 4)
        val lines = ModelsPresentation.warmBenchmarkLines("model", "model", sample, fallbackFrom = BackendKind.VULKAN)
        assertEquals(
            "Engine that ran: CPU. Vulkan was requested, but this phone does not support it.",
            lines[1],
        )
        assertTrue(lines.first().contains("not the estimate"))
    }

    @Test
    fun `pre-check lines keep the estimate distinct from a measured run and never claim a missing fit`() {
        val mb = 1024L * 1024L
        val fit = MemoryPrecheckResult(
            verdict = MemoryPrecheckVerdict.FITS,
            modelId = "qwen",
            contextTokens = 2048,
            estimatedModelBytes = 400L * mb,
            estimatedContextBytes = 2L * mb,
            estimatedTotalBytes = 402L * mb,
            headroomBytes = 5L * 1024 * mb,
            totalRamBytes = 8L * 1024 * mb,
            summary = "unused",
            suggestion = null,
            allowLoad = true,
            allowWarmBenchmark = true,
            claimsFits = true,
        )
        val uncertain = ModelsPresentation.memoryPrecheckLines(fit.copy(usesCacheFloor = true))
        assertTrue(uncertain.any { it.contains("lower bound") })
        assertFalse(uncertain.any { it.contains("can fit") })
        val preview = ModelsPresentation.memoryPrecheckLines(
            fit.copy(verdict = MemoryPrecheckVerdict.TIGHT, contextPreview = ai.droidcommand.llm.local.ContextPreview(1024, 123456789L)),
        )
        assertTrue(preview.any { it.contains("1024 tokens") && it.contains("unchanged") })
        val fitLines = ModelsPresentation.memoryPrecheckLines(fit)
        assertEquals("Estimate before load — not a guarantee", fitLines.first())
        assertTrue(fitLines.any { it.startsWith("Model: about") })
        assertTrue(fitLines.any { it.contains("2048 tokens") })
        assertTrue(fitLines.any { it.contains("free") })
        assertTrue(fitLines.last().contains("estimate, not a guarantee"))
        assertFalse(fitLines.any { it.contains("Measured") })

        val tooBig = fit.copy(
            verdict = MemoryPrecheckVerdict.TOO_LARGE,
            claimsFits = false,
            allowLoad = false,
            suggestion = "Pick a smaller model, or set up a VictorLinux PC under Settings → PC-hosted models.",
        )
        val tooBigLines = ModelsPresentation.memoryPrecheckLines(tooBig)
        assertTrue(tooBigLines.any { it.contains("too large") })
        assertTrue(tooBigLines.any { it.contains("was not loaded") })
        assertTrue(tooBigLines.any { it.contains("VictorLinux PC") })
        assertFalse(tooBigLines.any { it.contains("Looks like this model can fit") })

        val missing = fit.copy(
            verdict = MemoryPrecheckVerdict.UNAVAILABLE,
            claimsFits = false,
            allowLoad = false,
            estimatedModelBytes = null,
            estimatedContextBytes = null,
            estimatedTotalBytes = null,
            headroomBytes = null,
            totalRamBytes = null,
        )
        val missingLines = ModelsPresentation.memoryPrecheckLines(missing)
        assertTrue(missingLines.any { it.contains("Could not estimate") })
        assertTrue(missingLines.any { it.contains("not a claim that the model fits") })
        assertFalse(missingLines.any { it.contains("Looks like this model can fit") })
        assertTrue(ModelsPresentation.memoryPrecheckLines(null).isEmpty())
    }
}

package ai.droidcommand.llm.local

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProcessMemoryProbeTest {
    private val status = """
        Name:	app
        VmPeak:	 9000000 kB
        VmHWM:	  123456 kB
        VmRSS:	   65432 kB
        Threads:	12
    """.trimIndent()

    @Test
    fun `parses VmHWM and VmRSS from status text into bytes`() {
        val s = ProcStatusParser.parse(status)!!
        assertEquals(123456L * 1024, s.hwmBytes)
        assertEquals(65432L * 1024, s.rssBytes)
    }

    @Test
    fun `a single missing field is null and no fields is null sample`() {
        val s = ProcStatusParser.parse("VmRSS:\t10 kB\n")!!
        assertNull(s.hwmBytes)
        assertEquals(10L * 1024, s.rssBytes)
        assertNull(ProcStatusParser.parse("Name:\tx\n"))
        assertNull(ProcStatusParser.parse(""))
    }

    @Test
    fun `garbage values are unknown not guessed`() {
        assertNull(ProcStatusParser.parse("VmHWM:\tabc kB\n"))
        assertNull(ProcStatusParser.parse("VmHWM:\t-5 kB\n"))
        assertNull(ProcStatusParser.parse("VmHWM:\t10 MB\n"))
        assertNull(ProcStatusParser.parse("VmHWM:\t${Long.MAX_VALUE} kB\n"))
    }

    @Test
    fun `peak is the after mark when reset worked`() {
        val before = ProcessMemorySample(5_000L, 4_000L)
        val after = ProcessMemorySample(3_000L, 2_900L)
        assertEquals(3_000L, LoadPeak.peakBytes(before, after, resetWorked = true))
        assertEquals(3_000L, LoadPeak.peakBytes(null, after, resetWorked = true))
    }

    @Test
    fun `without reset the peak counts only when the load raised the mark`() {
        assertEquals(9_000L, LoadPeak.peakBytes(ProcessMemorySample(5_000L, 1L), ProcessMemorySample(9_000L, 8_000L), false))
        assertNull(LoadPeak.peakBytes(ProcessMemorySample(9_000L, 1L), ProcessMemorySample(9_000L, 8_000L), false))
        assertNull(LoadPeak.peakBytes(null, ProcessMemorySample(9_000L, 8_000L), false))
    }

    @Test
    fun `unreadable after reading or zero mark is unknown`() {
        assertNull(LoadPeak.peakBytes(ProcessMemorySample(1L, 1L), null, true))
        assertNull(LoadPeak.peakBytes(ProcessMemorySample(1L, 1L), ProcessMemorySample(null, 5L), true))
        assertNull(LoadPeak.peakBytes(ProcessMemorySample(1L, 1L), ProcessMemorySample(0L, 5L), true))
    }

    @Test
    fun `file probe reads a status file and returns null when it is missing`() {
        val dir = Files.createTempDirectory("procstat").toFile()
        val f = File(dir, "status").apply { writeText(status) }
        val probe = ProcStatusMemoryProbe(f, File(dir, "no/such/clear_refs"))
        assertEquals(123456L * 1024, probe.read()?.hwmBytes)
        assertEquals(false, probe.resetPeak())
        assertNull(ProcStatusMemoryProbe(File(dir, "missing"), File(dir, "x")).read())
    }

    @Test
    fun `file probe reset writes 5 when allowed`() {
        val dir = Files.createTempDirectory("procstat").toFile()
        val clear = File(dir, "clear_refs").apply { writeText("") }
        assertTrue(ProcStatusMemoryProbe(File(dir, "status"), clear).resetPeak())
        assertEquals("5", clear.readText())
    }

    @Test
    fun `session combines reset before and after readings`() {
        class P(val resets: Boolean) : ProcessMemoryProbe {
            val reads = ArrayDeque(listOf(ProcessMemorySample(100L, 1L), ProcessMemorySample(700L, 1L)))
            override fun read() = reads.removeFirstOrNull()
            override fun resetPeak() = resets
        }
        assertEquals(700L, LoadPeakSession(P(false)).finish())
        assertEquals(700L, LoadPeakSession(P(true)).finish())
    }

    @Test
    fun `session survives a probe that throws`() {
        val p = object : ProcessMemoryProbe {
            override fun read(): ProcessMemorySample? = error("boom")
            override fun resetPeak(): Boolean = error("boom")
        }
        assertNull(LoadPeakSession(p).finish())
    }
}

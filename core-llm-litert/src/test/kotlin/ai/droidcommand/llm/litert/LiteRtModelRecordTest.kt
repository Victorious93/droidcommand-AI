package ai.droidcommand.llm.litert

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LiteRtModelRecordTest {
    private val sha = "ab".repeat(32)

    private fun record() = LiteRtModelRecord(
        id = "litert-0123456789abcdef",
        displayName = "Gemma",
        fileName = "gemma.litertlm",
        sha256 = sha,
        sizeBytes = 12L,
        importedAtMillis = 1L,
        path = "/tmp/gemma.litertlm",
    )

    @Test
    fun `codec round-trips a record including a path with spaces`() {
        val original = record().copy(path = "/tmp/my models/gemma.litertlm", displayName = "Gemma 3")
        val line = LiteRtModelCodec.encode(original)
        assertEquals(original, LiteRtModelCodec.decode(line))
    }

    @Test
    fun `a truncated or empty line is not a record`() {
        assertNull(LiteRtModelCodec.decode(""))
        assertNull(LiteRtModelCodec.decode("only-one-field"))
        assertNull(LiteRtModelCodec.decode(LiteRtModelCodec.encode(record()).dropLast(8)))
    }
}

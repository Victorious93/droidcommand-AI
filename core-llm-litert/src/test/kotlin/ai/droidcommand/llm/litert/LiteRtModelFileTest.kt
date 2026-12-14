package ai.droidcommand.llm.litert

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class LiteRtModelFileTest {
    @Test
    fun `an empty file is refused`() {
        val rejected = assertIs<LiteRtFileCheck.Rejected>(LiteRtModelFile.check("a.litertlm", ByteArray(0), 0))
        assertEquals(LiteRtModelFile.EMPTY, rejected.reason)
    }

    @Test
    fun `a GGUF magic is refused so it cannot be fed to the faster engine`() {
        val rejected = assertIs<LiteRtFileCheck.Rejected>(
            LiteRtModelFile.check("model.litertlm", "GGUF".toByteArray(), 128),
        )
        assertEquals(LiteRtModelFile.IS_GGUF, rejected.reason)
    }

    @Test
    fun `a name that is not litertlm is refused`() {
        val rejected = assertIs<LiteRtFileCheck.Rejected>(
            LiteRtModelFile.check("notes.txt", byteArrayOf(1, 2, 3, 4), 4),
        )
        assertEquals(LiteRtModelFile.NOT_LITERTLM, rejected.reason)
    }

    @Test
    fun `a named litertlm file that is not GGUF is accepted as a sanity check`() {
        assertEquals(LiteRtFileCheck.Ok, LiteRtModelFile.check("gemma.litertlm", byteArrayOf(0, 1, 2, 3, 4), 64))
    }

    @Test
    fun `a missing file is refused`() {
        val dir = Files.createTempDirectory("litert-file").toFile()
        val rejected = assertIs<LiteRtFileCheck.Rejected>(LiteRtModelFile.checkFile(File(dir, "gone.litertlm")))
        assertEquals("The file is no longer there.", rejected.reason)
    }
}

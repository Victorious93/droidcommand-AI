package ai.droidcommand.llm.litert

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiteRtFileNameTest {
    @Test
    fun `a plain file name ending in litertlm is accepted`() {
        assertTrue(LiteRtFileName.looksLikeLitertlm("gemma.litertlm"))
        assertTrue(LiteRtFileName.looksLikeLitertlm("GEMMA.LITERTLM"))
        assertEquals("gemma.litertlm", LiteRtFileName.resolve("gemma.litertlm"))
    }

    @Test
    fun `a GGUF name is not a LiteRT file`() {
        assertFalse(LiteRtFileName.looksLikeLitertlm("model.gguf"))
        assertNull(LiteRtFileName.resolve("model.gguf"))
    }

    @Test
    fun `a content URI path is accepted when the last segment ends in litertlm`() {
        assertTrue(LiteRtFileName.looksLikeLitertlm("content://com.android.providers.downloads.documents/document/raw%3A%2Fstorage%2Femulated%2F0%2FDownload%2Fgemma.litertlm"))
        assertEquals(
            "gemma.litertlm",
            LiteRtFileName.resolve("content://media/external/file/12", "/storage/emulated/0/Download/gemma.litertlm"),
        )
    }

    @Test
    fun `display labels drop the extension and stay short`() {
        assertEquals("gemma-3-1b", LiteRtFileName.displayLabel("gemma-3-1b.litertlm"))
        assertEquals("Faster-engine model", LiteRtFileName.displayLabel(".litertlm"))
    }
}

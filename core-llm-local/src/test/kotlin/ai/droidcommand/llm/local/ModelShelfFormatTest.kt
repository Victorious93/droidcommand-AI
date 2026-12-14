package ai.droidcommand.llm.local

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ModelShelfFormatTest {
    @Test
    fun `gguf is listed today and litertlm is reserved for a later listing hook`() {
        assertEquals(ModelShelfFormat.GGUF, ModelShelfFormat.fromFileName("qwen.Q4_K_M.gguf"))
        assertEquals(ModelShelfFormat.LITERTLM, ModelShelfFormat.fromFileName("model.litertlm"))
        assertNull(ModelShelfFormat.fromFileName("notes.md"))
    }
}

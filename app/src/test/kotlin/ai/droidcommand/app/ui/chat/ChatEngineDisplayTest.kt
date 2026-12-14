package ai.droidcommand.app.ui.chat

import ai.droidcommand.app.localmodels.ImportedModel
import ai.droidcommand.llm.litert.LiteRtBackendKind
import ai.droidcommand.llm.local.ModelMetadata
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ChatEngineDisplayTest {
    private val gguf = ImportedModel(
        metadata = ModelMetadata(
            id = "user-aaaa",
            displayName = "TinyLlama",
            fileName = "tiny.gguf",
            sha256 = "ab".repeat(32),
            contextTokens = 2048,
            sizeBytes = 8L,
        ),
        importedAtMillis = 1L,
    )
    private val liteRt = LiteRtListedModel(id = "litert-0123456789abcdef", label = "Gemma")

    @Test
    fun `GGUF keeps the existing On device subtitle and names the GGUF engine`() {
        val state = ChatUiState(
            localModels = listOf(gguf),
            activeLocalModelId = gguf.id,
            fasterEngineEnabled = false,
        )
        assertEquals("On device · TinyLlama", ChatEngineDisplay.subtitle(state))
        assertEquals("Engine: GGUF", ChatEngineDisplay.engineLine(state))
    }

    @Test
    fun `LiteRT names the faster engine and backend so Chat never looks like GGUF`() {
        val state = ChatUiState(
            liteRtModels = listOf(liteRt),
            activeLocalModelId = liteRt.id,
            fasterEngineEnabled = true,
            liteRtBackend = LiteRtBackendKind.GPU,
        )
        assertEquals("On device · Faster engine (LiteRT-LM) · GPU · Gemma", ChatEngineDisplay.subtitle(state))
        assertEquals("Engine: Faster engine (LiteRT-LM) · GPU", ChatEngineDisplay.engineLine(state))
    }

    @Test
    fun `LiteRT with the switch off still names that engine`() {
        val state = ChatUiState(
            liteRtModels = listOf(liteRt),
            activeLocalModelId = liteRt.id,
            fasterEngineEnabled = false,
            liteRtBackend = LiteRtBackendKind.CPU,
        )
        assertEquals("On device · Faster engine off · Gemma", ChatEngineDisplay.subtitle(state))
        assertEquals(
            "Faster engine (LiteRT-LM) is off. This chat is not using that model.",
            ChatEngineDisplay.engineLine(state),
        )
    }

    @Test
    fun `cloud chat has no on-device engine line`() {
        val state = ChatUiState(activeLocalModelId = null)
        assertNull(ChatEngineDisplay.engineLine(state))
        assertEquals("${state.provider.label} · ${state.model}", ChatEngineDisplay.subtitle(state))
    }
}

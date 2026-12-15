package ai.droidcommand.llm.litert

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OnDeviceEngineLabelTest {
    @Test
    fun `GGUF keeps the existing On device line so the default engine looks unchanged`() {
        val pick = OnDeviceEnginePick.Gguf("user-aaaa")
        assertEquals("On device · TinyLlama", OnDeviceEngineLabel.chatSubtitle(pick, "TinyLlama", null, LiteRtBackendKind.GPU))
        assertEquals("Engine: GGUF", OnDeviceEngineLabel.engineLine(pick, LiteRtBackendKind.GPU))
    }

    @Test
    fun `LiteRT names the faster engine and the backend so a switch is never silent`() {
        val pick = OnDeviceEnginePick.LiteRt("litert-0123456789abcdef")
        assertEquals(
            "On device · Faster engine (LiteRT-LM) · GPU · Gemma",
            OnDeviceEngineLabel.chatSubtitle(pick, "TinyLlama", "Gemma", LiteRtBackendKind.GPU),
        )
        assertEquals("Engine: Faster engine (LiteRT-LM) · GPU", OnDeviceEngineLabel.engineLine(pick, LiteRtBackendKind.GPU))
    }

    @Test
    fun `LiteRT off still names that engine so Chat does not look like GGUF`() {
        val pick = OnDeviceEnginePick.LiteRtOff(OnDeviceEngineSelection.GATE_OFF_MESSAGE)
        assertEquals(
            "On device · Faster engine off · Gemma",
            OnDeviceEngineLabel.chatSubtitle(pick, null, "Gemma", LiteRtBackendKind.CPU),
        )
        assertEquals(OnDeviceEngineLabel.GATE_OFF_LINE, OnDeviceEngineLabel.engineLine(pick, LiteRtBackendKind.CPU))
    }

    @Test
    fun `missing or none has no on-device subtitle`() {
        assertNull(OnDeviceEngineLabel.chatSubtitle(OnDeviceEnginePick.None, null, null, null))
        assertNull(OnDeviceEngineLabel.engineLine(OnDeviceEnginePick.Missing("gone"), null))
    }
}

package ai.droidcommand.llm.litert

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class OnDeviceEngineSelectionTest {
    private val gguf = setOf("user-aaaa")
    private val litert = setOf("litert-0123456789abcdef")

    @Test
    fun `GGUF stays the default engine when that model is selected`() {
        val pick = OnDeviceEngineSelection.decide("user-aaaa", gguf, litert, fasterEngineEnabled = false)
        assertEquals(OnDeviceEnginePick.Gguf("user-aaaa"), pick)
        val stillGguf = OnDeviceEngineSelection.decide("user-aaaa", gguf, litert, fasterEngineEnabled = true)
        assertEquals(OnDeviceEnginePick.Gguf("user-aaaa"), stillGguf)
    }

    @Test
    fun `a LiteRT model is used only when the faster-engine switch is on`() {
        val on = OnDeviceEngineSelection.decide("litert-0123456789abcdef", gguf, litert, fasterEngineEnabled = true)
        assertEquals(OnDeviceEnginePick.LiteRt("litert-0123456789abcdef"), on)
    }

    @Test
    fun `turning the switch off does not pick a GGUF model or a cloud provider`() {
        val off = OnDeviceEngineSelection.decide("litert-0123456789abcdef", gguf, litert, fasterEngineEnabled = false)
        val refused = assertIs<OnDeviceEnginePick.LiteRtOff>(off)
        assertEquals(OnDeviceEngineSelection.GATE_OFF_MESSAGE, refused.message)
    }

    @Test
    fun `nothing selected is none, so the caller may use the cloud provider the owner already picked`() {
        assertEquals(OnDeviceEnginePick.None, OnDeviceEngineSelection.decide(null, gguf, litert, true))
        assertEquals(OnDeviceEnginePick.None, OnDeviceEngineSelection.decide("", gguf, litert, true))
    }

    @Test
    fun `a selected id that is gone is missing, not a silent switch to GGUF`() {
        val missing = assertIs<OnDeviceEnginePick.Missing>(
            OnDeviceEngineSelection.decide("litert-dead", gguf, litert, fasterEngineEnabled = true),
        )
        assertEquals(OnDeviceEngineSelection.MISSING_MESSAGE, missing.message)
    }
}

package ai.droidcommand.llm.litert

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LiteRtBackendSelectorTest {
    @Test
    fun `CPU is always used when asked for, with no fallback message`() {
        val choice = LiteRtBackendSelector.resolve(LiteRtBackendKind.CPU, LiteRtDeviceCapabilities(gpuAvailable = true, npuAvailable = true))
        assertEquals(LiteRtBackendKind.CPU, choice.backend)
        assertNull(choice.message)
    }

    @Test
    fun `GPU is used when the phone reports it`() {
        val choice = LiteRtBackendSelector.resolve(LiteRtBackendKind.GPU, LiteRtDeviceCapabilities(gpuAvailable = true))
        assertEquals(LiteRtBackendKind.GPU, choice.backend)
        assertNull(choice.message)
    }

    @Test
    fun `GPU falls back to CPU with a plain message when the phone has none`() {
        val choice = LiteRtBackendSelector.resolve(LiteRtBackendKind.GPU, LiteRtDeviceCapabilities())
        assertEquals(LiteRtBackendKind.CPU, choice.backend)
        assertEquals("GPU is not available on this phone, so this reply used CPU.", choice.message)
    }

    @Test
    fun `NPU falls back to CPU with a plain message when the phone has none`() {
        val choice = LiteRtBackendSelector.resolve(LiteRtBackendKind.NPU, LiteRtDeviceCapabilities(gpuAvailable = true, npuAvailable = false))
        assertEquals(LiteRtBackendKind.CPU, choice.backend)
        assertEquals("NPU is not available on this phone, so this reply used CPU.", choice.message)
    }

    @Test
    fun `unknown capabilities still try GPU and NPU so a later load failure can fall back`() {
        val caps = LiteRtDeviceCapabilities.unknown()
        assertEquals(LiteRtBackendKind.GPU, LiteRtBackendSelector.resolve(LiteRtBackendKind.GPU, caps).backend)
        assertEquals(LiteRtBackendKind.NPU, LiteRtBackendSelector.resolve(LiteRtBackendKind.NPU, caps).backend)
        assertEquals(
            "GPU could not start on this phone, so this reply used CPU.",
            LiteRtBackendSelector.loadFailedFallbackMessage(LiteRtBackendKind.GPU),
        )
    }
}

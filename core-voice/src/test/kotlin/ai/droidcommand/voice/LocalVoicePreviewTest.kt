package ai.droidcommand.voice

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class LocalVoicePreviewTest {
    @Test
    fun `a local preview has bounded mono PCM and cannot be mutated through a byte copy`() {
        val synth = engine { emit ->
            assertTrue(emit(floatArrayOf(-1f, 0f)))
            assertTrue(emit(floatArrayOf(1f)))
        }
        val result = LocalVoicePreviewBuilder(synth).build("Review me", maxBytes = 50)
        val preview = assertIs<LocalVoicePreviewResult.Ready>(result).preview
        assertEquals("audio/wav", preview.mimeType)
        assertEquals(50, preview.sizeBytes)
        val bytes = preview.copyWavBytes()
        assertEquals("RIFF", bytes.decodeToString(0, 4))
        assertEquals("WAVEfmt ", bytes.decodeToString(8, 16))
        assertEquals("data", bytes.decodeToString(36, 40))
        val wav = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(42, wav.getInt(4))
        assertEquals(16_000, wav.getInt(24))
        assertEquals(6, wav.getInt(40))
        assertEquals(Short.MIN_VALUE, wav.getShort(44))
        assertEquals(0.toShort(), wav.getShort(46))
        assertEquals(Short.MAX_VALUE, wav.getShort(48))
        bytes.fill(0)
        assertEquals("RIFF", preview.copyWavBytes().decodeToString(0, 4))
    }

    @Test
    fun `oversize records no partial preview even when engine ignores refusal`() {
        val builderSynth = engine { emit ->
            assertTrue(emit(floatArrayOf(0f)))
            assertFalse(emit(floatArrayOf(0f, 1f)))
            assertFalse(emit(floatArrayOf(0f)))
        }
        val builder = LocalVoicePreviewBuilder(builderSynth)
        assertEquals(LocalVoicePreviewResult.Rejected.TOO_LARGE, builder.build("Review me", maxBytes = 48))
    }

    @Test
    fun `hard limit applies even if caller requests a higher cap`() {
        val builderSynth = engine { emit ->
            assertFalse(emit(FloatArray(65_515)))
        }
        val builder = LocalVoicePreviewBuilder(builderSynth)
        assertEquals(LocalVoicePreviewResult.Rejected.TOO_LARGE, builder.build("Review me", maxBytes = Int.MAX_VALUE))
    }

    @Test
    fun `cancellation and thrown synthesis discard partial data`() {
        var cancelled = false
        val interruptedSynth = engine { emit ->
            assertTrue(emit(floatArrayOf(0f)))
            cancelled = true
            assertFalse(emit(floatArrayOf(0f)))
        }
        val interrupted = LocalVoicePreviewBuilder(interruptedSynth)
        assertEquals(LocalVoicePreviewResult.Rejected.CANCELLED, interrupted.build("Review me") { cancelled })

        val lateSynth = engine { emit ->
            cancelled = false
            assertTrue(emit(floatArrayOf(0f)))
            cancelled = true
        }
        val late = LocalVoicePreviewBuilder(lateSynth)
        cancelled = false
        assertEquals(LocalVoicePreviewResult.Rejected.CANCELLED, late.build("Review me") { cancelled })

        val failedSynth = engine { emit ->
            assertTrue(emit(floatArrayOf(0f)))
            error("Engine failure after output")
        }
        val failed = LocalVoicePreviewBuilder(failedSynth)
        assertEquals(LocalVoicePreviewResult.Rejected.SYNTHESIS_FAILED, failed.build("Review me"))
    }

    @Test
    fun `invalid or unavailable input is rejected with no fallback`() {
        val unavailable = LocalVoicePreviewBuilder(engine(available = false) { error("Must not run") })
        assertEquals(LocalVoicePreviewResult.Rejected.INVALID_TEXT, unavailable.build("  "))
        assertEquals(LocalVoicePreviewResult.Rejected.INVALID_TEXT, unavailable.build("a".repeat(2_001)))
        assertEquals(LocalVoicePreviewResult.Rejected.UNAVAILABLE, unavailable.build("Review me"))
        val unsupportedRate = LocalVoicePreviewBuilder(engine(sampleRate = 100) { error("Must not run") })
        assertEquals(LocalVoicePreviewResult.Rejected.INVALID_AUDIO, unsupportedRate.build("Review me"))

        val badPcm = LocalVoicePreviewBuilder(engine { emit -> assertFalse(emit(floatArrayOf(Float.NaN))) })
        assertEquals(LocalVoicePreviewResult.Rejected.INVALID_AUDIO, badPcm.build("Review me"))
        val empty = LocalVoicePreviewBuilder(engine {})
        assertEquals(LocalVoicePreviewResult.Rejected.INVALID_AUDIO, empty.build("Review me"))
    }

    private fun engine(
        available: Boolean = true,
        sampleRate: Int = 16_000,
        generate: ((FloatArray) -> Boolean) -> Unit,
    ): NeuralSynthesizer = object : NeuralSynthesizer {
        override val available = available
        override val sampleRate = sampleRate

        override fun synthesize(text: String, onChunk: (FloatArray) -> Boolean) = generate(onChunk)
    }
}

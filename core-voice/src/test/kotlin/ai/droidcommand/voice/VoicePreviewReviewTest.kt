package ai.droidcommand.voice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VoicePreviewReviewTest {
    private val binding = VoicePreviewBinding("d1", "Hello there", "conv-1", "owner", "+15550001111")

    private fun preview(samples: Int = 800): LocalVoicePreview {
        val synth = object : NeuralSynthesizer {
            override val available = true
            override val sampleRate = 16_000
            override fun synthesize(text: String, onChunk: (FloatArray) -> Boolean) {
                onChunk(FloatArray(samples) { 0.1f })
            }
        }
        return assertIs<LocalVoicePreviewResult.Ready>(LocalVoicePreviewBuilder(synth).build("Hello there")).preview
    }

    private fun ready(): VoicePreviewReview {
        val r = VoicePreviewReview(binding)
        r.recordGeneration(LocalVoicePreviewResult.Ready(preview()))
        return r
    }

    @Test
    fun `preview becomes ready and starts with no decision`() {
        val s = ready().state
        assertEquals(VoicePreviewPhase.READY, s.phase)
        assertEquals(VoicePreviewDecision.NONE, s.decision)
        assertEquals(1, s.generations)
    }

    @Test
    fun `approve records a local decision and says nothing was sent`() {
        val r = ready()
        val s = r.approve()
        assertEquals(VoicePreviewDecision.APPROVED, s.decision)
        assertTrue(s.message!!.contains("Nothing was sent"))
        assertTrue(r.isApprovedFor(binding))
    }

    @Test
    fun `approve is refused without a preview`() {
        val s = VoicePreviewReview(binding).approve()
        assertEquals(VoicePreviewDecision.NONE, s.decision)
    }

    @Test
    fun `decline marks declined and blocks approve until regenerated`() {
        val r = ready()
        assertEquals(VoicePreviewDecision.DECLINED, r.decline().decision)
        assertEquals(VoicePreviewDecision.DECLINED, r.approve().decision)
        assertFalse(r.isApprovedFor(binding))
    }

    @Test
    fun `regenerate clears an earlier approval`() {
        val r = ready()
        r.approve()
        r.beginGeneration()
        assertEquals(VoicePreviewDecision.NONE, r.state.decision)
        val s = r.recordGeneration(LocalVoicePreviewResult.Ready(preview(400)))
        assertEquals(VoicePreviewDecision.NONE, s.decision)
        assertEquals(2, s.generations)
        assertEquals(VoicePreviewPhase.READY, s.phase)
    }

    @Test
    fun `failed generation leaves no preview and no decision`() {
        val r = ready()
        r.approve()
        val s = r.recordGeneration(LocalVoicePreviewResult.Rejected.TOO_LARGE)
        assertEquals(VoicePreviewPhase.FAILED, s.phase)
        assertNull(s.preview)
        assertEquals(VoicePreviewDecision.NONE, s.decision)
        assertTrue(s.message!!.contains("128 KiB"))
        assertEquals(VoicePreviewDecision.NONE, r.approve().decision)
    }

    @Test
    fun `changed transcript conversation actor or recipient invalidates approval`() {
        val changes = listOf(
            binding.copy(transcript = "Hello there!"),
            binding.copy(conversation = "conv-2"),
            binding.copy(actor = "someone"),
            binding.copy(recipient = "+15550002222"),
            binding.copy(recipient = null),
        )
        for (changed in changes) {
            val r = ready()
            r.approve()
            val s = r.invalidateIfChanged(changed)
            assertEquals(VoicePreviewDecision.NONE, s.decision)
            assertNull(s.preview)
            assertEquals(VoicePreviewPhase.EMPTY, s.phase)
            assertFalse(r.isApprovedFor(binding))
        }
    }

    @Test
    fun `unchanged binding keeps approval`() {
        val r = ready()
        r.approve()
        r.invalidateIfChanged(binding.copy())
        assertTrue(r.isApprovedFor(binding))
    }

    @Test
    fun `wav header gives duration`() {
        val info = WavHeader.parse(preview(16_000).copyWavBytes())!!
        assertEquals(16_000, info.sampleRate)
        assertEquals(32_000, info.pcmBytes)
        assertEquals(1000L, info.durationMs)
    }

    @Test
    fun `bad wav is rejected`() {
        assertNull(WavHeader.parse(ByteArray(10)))
        assertNull(WavHeader.parse(ByteArray(60)))
    }

    @Test
    fun `fingerprint is stable and 12 hex chars`() {
        val p = preview()
        val f = VoicePreviewReview.audioFingerprint(p)
        assertEquals(12, f.length)
        assertEquals(f, VoicePreviewReview.audioFingerprint(p))
    }
}

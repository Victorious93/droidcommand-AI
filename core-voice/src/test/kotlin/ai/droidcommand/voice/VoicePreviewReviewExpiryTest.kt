package ai.droidcommand.voice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Expiry of a generated voice preview and of its approval. Synthetic clock, synthetic voice; no device. */
class VoicePreviewReviewExpiryTest {
    private val binding = VoicePreviewBinding("d1", "Hello there", "conv-1", "owner", "+15550001111")
    private val ttl = VoicePreviewReview.DEFAULT_TTL_MS
    private var now = 1_000_000L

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

    private fun ready(samples: Int = 800): VoicePreviewReview =
        VoicePreviewReview(binding, clock = { now }).also { it.recordGeneration(LocalVoicePreviewResult.Ready(preview(samples))) }

    @Test
    fun `default lifetime matches the five minute communications request limit`() {
        assertEquals(5 * 60_000L, VoicePreviewReview.DEFAULT_TTL_MS)
    }

    @Test
    fun `before the limit the preview is ready, playable and approvable`() {
        val r = ready()
        assertEquals(now + ttl, r.state.expiresAtMs)
        now += ttl - 1
        assertEquals(VoicePreviewPhase.READY, r.state.phase)
        assertNotNull(r.playablePreview())
        assertEquals(VoicePreviewDecision.APPROVED, r.approve().decision)
        assertTrue(r.isApprovedFor(binding))
    }

    @Test
    fun `at the limit the preview expires and cannot be played or approved`() {
        val r = ready()
        now += ttl
        val s = r.state
        assertEquals(VoicePreviewPhase.EXPIRED, s.phase)
        assertNull(s.preview)
        assertNull(s.expiresAtMs)
        assertNull(r.playablePreview())
        val a = r.approve()
        assertEquals(VoicePreviewDecision.NONE, a.decision)
        assertEquals(VoicePreviewReview.EXPIRED_APPROVE_MESSAGE, a.message)
        assertFalse(r.isApprovedFor(binding))
    }

    @Test
    fun `after the limit the preview stays expired`() {
        val r = ready()
        now += ttl + 60_000L
        assertEquals(VoicePreviewPhase.EXPIRED, r.state.phase)
        assertEquals(VoicePreviewDecision.NONE, r.approve().decision)
        assertEquals(VoicePreviewPhase.EXPIRED, r.decline().phase)
        assertNull(r.playablePreview())
    }

    @Test
    fun `an approval expires together with its preview`() {
        val r = ready()
        r.approve()
        now += ttl - 1
        assertTrue(r.isApprovedFor(binding))
        now += 1
        assertFalse(r.isApprovedFor(binding))
        assertEquals(VoicePreviewDecision.NONE, r.state.decision)
        assertEquals(VoicePreviewPhase.EXPIRED, r.state.phase)
        assertTrue(r.state.message!!.contains("expired"))
    }

    @Test
    fun `approve exactly at the limit is refused even if nothing read the state before`() {
        val r = ready()
        r.approve()
        now += ttl
        assertEquals(VoicePreviewDecision.NONE, r.approve().decision)
    }

    @Test
    fun `regenerate makes a fresh preview with a fresh expiry`() {
        val r = ready()
        r.approve()
        now += ttl + 5_000L
        assertEquals(VoicePreviewPhase.EXPIRED, r.state.phase)
        r.beginGeneration()
        val s = r.recordGeneration(LocalVoicePreviewResult.Ready(preview(400)))
        assertEquals(VoicePreviewPhase.READY, s.phase)
        assertEquals(VoicePreviewDecision.NONE, s.decision)
        assertEquals(now + ttl, s.expiresAtMs)
        assertEquals(2, s.generations)
        now += ttl - 1
        assertEquals(VoicePreviewDecision.APPROVED, r.approve().decision)
        now += 1
        assertEquals(VoicePreviewPhase.EXPIRED, r.state.phase)
    }

    @Test
    fun `regenerating before expiry also restarts the clock`() {
        val r = ready()
        now += ttl / 2
        r.beginGeneration()
        r.recordGeneration(LocalVoicePreviewResult.Ready(preview(300)))
        now += ttl / 2 + 1 // past the first preview's limit, before the second one's
        assertEquals(VoicePreviewPhase.READY, r.state.phase)
    }

    @Test
    fun `a failed regeneration after expiry leaves no preview and no expiry`() {
        val r = ready()
        now += ttl
        r.beginGeneration()
        val s = r.recordGeneration(LocalVoicePreviewResult.Rejected.SYNTHESIS_FAILED)
        assertEquals(VoicePreviewPhase.FAILED, s.phase)
        assertNull(s.expiresAtMs)
        assertEquals(VoicePreviewDecision.NONE, r.approve().decision)
    }

    @Test
    fun `discarding for revocation drops the preview and the approval`() {
        val r = ready()
        r.approve()
        val s = r.discardForRevocation("Drafts were switched off.")
        assertEquals(VoicePreviewPhase.EMPTY, s.phase)
        assertNull(s.preview)
        assertEquals(VoicePreviewDecision.NONE, s.decision)
        assertNull(r.playablePreview())
        assertFalse(r.isApprovedFor(binding))
        assertEquals("Drafts were switched off.", s.message)
    }

    @Test
    fun `a non-positive lifetime is rejected`() {
        assertTrue(runCatching { VoicePreviewReview(binding, ttlMs = 0) }.isFailure)
    }

    @Test
    fun `a clock reading before generation permanently invalidates approval`() {
        val review = ready()
        review.approve()
        now -= 1
        assertEquals(VoicePreviewPhase.EXPIRED, review.state.phase)
        now += 2
        assertFalse(review.isApprovedFor(binding))
        assertNull(review.playablePreview())
    }

    @Test
    fun `preview parser rejects truncated padded and inconsistent PCM snapshots`() {
        val wav = preview().copyWavBytes()
        assertNotNull(WavHeader.parse(wav))
        assertNull(WavHeader.parse(wav.copyOf(wav.size - 2)))
        assertNull(WavHeader.parse(wav.copyOf(wav.size + 2)))
        for (offset in listOf(4, 12, 16, 28, 32, 36, 40)) {
            val changed = wav.copyOf()
            changed[offset] = (changed[offset].toInt() xor 1).toByte()
            assertNull(WavHeader.parse(changed), "header offset $offset")
        }
    }
}

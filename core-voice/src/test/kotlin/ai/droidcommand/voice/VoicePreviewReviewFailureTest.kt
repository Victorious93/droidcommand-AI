package ai.droidcommand.voice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Failure, duplicate-request and rejected-approval cases for [VoicePreviewReview] (checklist item in
 * docs/COMMUNICATIONS_REMAINING_WORK.md: "revocation during synthesis, invalid audio, oversize, provider failure,
 * changed recipient, duplicate request and rejected approval"). Synthetic only: no device, no real voice.
 */
class VoicePreviewReviewFailureTest {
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

    private fun ready(): VoicePreviewReview =
        VoicePreviewReview(binding).also { it.recordGeneration(LocalVoicePreviewResult.Ready(preview())) }

    @Test
    fun `every rejection reason leaves no preview, no approval and an explanation`() {
        for (reason in LocalVoicePreviewResult.Rejected.entries) {
            val r = ready()
            r.approve()
            val s = r.recordGeneration(reason)
            assertEquals(VoicePreviewPhase.FAILED, s.phase, reason.name)
            assertNull(s.preview, reason.name)
            assertEquals(VoicePreviewDecision.NONE, s.decision, reason.name)
            assertFalse(s.message.isNullOrBlank(), reason.name)
            assertEquals(VoicePreviewDecision.NONE, r.approve().decision, reason.name)
            assertEquals(VoicePreviewDecision.NONE, r.decline().decision, reason.name)
            assertFalse(r.isApprovedFor(binding), reason.name)
        }
    }

    @Test
    fun `each rejection reason has its own message`() {
        val messages = LocalVoicePreviewResult.Rejected.entries.map { VoicePreviewReview.rejectionMessage(it) }
        assertEquals(messages.size, messages.toSet().size)
    }

    @Test
    fun `an approval tapped while a new preview is generating does not survive either outcome`() {
        val ready = ready()
        ready.beginGeneration()
        assertNull(ready.playablePreview())
        assertNull(ready.state.expiresAtMs)
        assertEquals(VoicePreviewDecision.NONE, ready.approve().decision)
        assertEquals(VoicePreviewDecision.NONE, ready.recordGeneration(LocalVoicePreviewResult.Ready(preview(400))).decision)

        val failed = ready()
        failed.beginGeneration()
        failed.approve()
        assertEquals(VoicePreviewDecision.NONE, failed.recordGeneration(LocalVoicePreviewResult.Rejected.CANCELLED).decision)
        assertFalse(failed.isApprovedFor(binding))
    }

    @Test
    fun `cancelled generation after an approval removes the old preview`() {
        val r = ready()
        r.approve()
        r.beginGeneration()
        r.recordGeneration(LocalVoicePreviewResult.Rejected.CANCELLED)
        assertNull(r.state.preview)
        assertFalse(r.isApprovedFor(binding))
    }

    @Test
    fun `duplicate approve is idempotent and duplicate decline stays declined`() {
        val r = ready()
        val first = r.approve()
        val second = r.approve()
        assertEquals(VoicePreviewDecision.APPROVED, second.decision)
        assertEquals(first.preview, second.preview)
        assertEquals(1, second.generations)

        val d = ready()
        d.decline()
        assertEquals(VoicePreviewDecision.DECLINED, d.decline().decision)
        assertEquals(VoicePreviewDecision.DECLINED, d.approve().decision)
        assertTrue(d.state.message!!.contains("declined"))
    }

    @Test
    fun `decline after approve replaces the approval`() {
        val r = ready()
        r.approve()
        assertEquals(VoicePreviewDecision.DECLINED, r.decline().decision)
        assertFalse(r.isApprovedFor(binding))
    }

    @Test
    fun `a declined preview can be approved only after a successful regenerate`() {
        val r = ready()
        r.decline()
        r.beginGeneration()
        r.recordGeneration(LocalVoicePreviewResult.Rejected.SYNTHESIS_FAILED)
        assertEquals(VoicePreviewDecision.NONE, r.approve().decision)
        r.beginGeneration()
        r.recordGeneration(LocalVoicePreviewResult.Ready(preview(300)))
        assertEquals(VoicePreviewDecision.APPROVED, r.approve().decision)
    }

    @Test
    fun `approval does not count for a changed binding even before invalidation runs`() {
        val r = ready()
        r.approve()
        assertFalse(r.isApprovedFor(binding.copy(recipient = "+15550002222")))
        assertFalse(r.isApprovedFor(binding.copy(recipient = null)))
        assertFalse(r.isApprovedFor(binding.copy(draftId = "d2")))
        assertTrue(r.isApprovedFor(binding))
    }

    @Test
    fun `invalidation after a failure keeps the generation count and requires a new preview`() {
        val r = ready()
        r.recordGeneration(LocalVoicePreviewResult.Rejected.UNAVAILABLE)
        val changed = binding.copy(transcript = "Edited")
        val s = r.invalidateIfChanged(changed)
        assertEquals(2, s.generations)
        assertEquals(changed, s.binding)
        assertEquals(VoicePreviewPhase.EMPTY, s.phase)
        assertEquals(VoicePreviewDecision.NONE, r.approve().decision)
    }

    @Test
    fun `a different draft id is a changed binding`() {
        val r = ready()
        r.approve()
        val s = r.invalidateIfChanged(binding.copy(draftId = "d2"))
        assertNull(s.preview)
        assertNotEquals(VoicePreviewDecision.APPROVED, s.decision)
    }

    @Test
    fun `decline and approve with nothing generated are refused with a message`() {
        val r = VoicePreviewReview(binding)
        assertEquals(VoicePreviewDecision.NONE, r.decline().decision)
        assertTrue(r.state.message!!.contains("no preview"))
        assertEquals(VoicePreviewDecision.NONE, r.approve().decision)
        assertEquals(0, r.state.generations)
    }
}

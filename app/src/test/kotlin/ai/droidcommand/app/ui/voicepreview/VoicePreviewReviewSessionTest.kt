package ai.droidcommand.app.ui.voicepreview

import ai.droidcommand.voice.LocalVoicePreviewBuilder
import ai.droidcommand.voice.LocalVoicePreviewResult
import ai.droidcommand.voice.NeuralSynthesizer
import ai.droidcommand.voice.VoicePreviewBinding
import ai.droidcommand.voice.VoicePreviewDecision
import ai.droidcommand.voice.VoicePreviewPhase
import ai.droidcommand.voice.VoicePreviewReview
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Revocation of the conversation's draft permission around voice preview generation, plus expiry as seen through the
 * review session used by the review screen. Synthetic draft, permission and voice; JVM only, no device.
 */
class VoicePreviewReviewSessionTest {
    private val conversation = "conv-1"
    private var draft: VoicePreviewBinding? = VoicePreviewBinding("d1", "Hello there", conversation, "owner", "+15550001111")
    private var draftsOn = true
    private var stopped = false
    private var bindingReads = 0
    private var duringBindingRead: () -> Unit = {}
    private var now = 5_000_000L
    private var synthesisRuns = 0

    /** Runs while the fake voice is "speaking", to change consent mid-synthesis. */
    private var duringSynthesis: () -> Unit = {}

    private fun ready(isCancelled: () -> Boolean = { false }, duringChunk: () -> Unit = {}): LocalVoicePreviewResult {
        val synth = object : NeuralSynthesizer {
            override val available = true
            override val sampleRate = 16_000
            override fun synthesize(text: String, onChunk: (FloatArray) -> Boolean) {
                if (onChunk(FloatArray(800) { 0.1f })) {
                    duringChunk()
                    onChunk(FloatArray(800) { 0.1f })
                }
            }
        }
        return LocalVoicePreviewBuilder(synth).build("Hello there", isCancelled = isCancelled)
    }

    private fun session() = VoicePreviewReviewSession(
        draftId = "d1",
        currentBinding = {
            bindingReads++
            duringBindingRead()
            draft
        },
        localSnapshot = { draft?.let { VoicePreviewDraftSnapshot(it.draftId, it.transcript, it.conversation) } },
        conversationAllowed = { draftsOn && it == conversation },
        emergencyStopped = { stopped },
        synthesize = { _, cancelled ->
            synthesisRuns++
            ready(cancelled, duringSynthesis)
        },
        clock = { now },
    )

    /** Opens and generates one preview the way the ViewModel does. */
    private fun opened(): VoicePreviewReviewSession = session().also {
        assertTrue(it.open())
        generate(it)
    }

    private fun generate(s: VoicePreviewReviewSession) {
        val forBinding = s.beginGeneration() ?: return
        val result = s.synthesize(forBinding)
        s.finishGeneration(forBinding, result)
    }

    @Test
    fun `a preview generated while drafts stay on is ready and approvable`() {
        val s = opened()
        assertEquals(VoicePreviewPhase.READY, s.state!!.phase)
        s.approve()
        assertEquals(VoicePreviewDecision.APPROVED, s.state!!.decision)
        assertFalse(s.revoked)
    }

    @Test
    fun `drafts switched off while the voice is generating discards the finished preview`() {
        val s = session()
        assertTrue(s.open())
        duringSynthesis = { draftsOn = false }
        generate(s)
        assertEquals(1, synthesisRuns)
        assertTrue(s.revoked)
        val st = s.state!!
        assertNull(st.preview)
        assertEquals(VoicePreviewDecision.NONE, st.decision)
        assertEquals(VoicePreviewReviewSession.REVOKED, st.message)
        s.approve()
        assertEquals(VoicePreviewDecision.NONE, s.state!!.decision)
        assertNull(s.playablePreview())
    }

    @Test
    fun `drafts switched off during regeneration discards the old approved preview too`() {
        val s = opened()
        s.approve()
        assertEquals(VoicePreviewDecision.APPROVED, s.state!!.decision)
        duringSynthesis = { draftsOn = false }
        generate(s)
        assertNull(s.state!!.preview)
        assertEquals(VoicePreviewDecision.NONE, s.state!!.decision)
        assertTrue(s.revoked)
    }

    @Test
    fun `switching drafts back on does not bring back a preview discarded by revocation`() {
        val s = session()
        assertTrue(s.open())
        duringSynthesis = { draftsOn = false }
        generate(s)
        draftsOn = true
        s.refreshLocal()
        assertFalse(s.revoked)
        assertNull(s.state!!.preview)
        s.approve()
        assertEquals(VoicePreviewDecision.NONE, s.state!!.decision)
        duringSynthesis = {}
        generate(s)
        assertEquals(VoicePreviewPhase.READY, s.state!!.phase)
        s.approve()
        assertEquals(VoicePreviewDecision.APPROVED, s.state!!.decision)
    }

    @Test
    fun `drafts switched off after approval drops the approval and blocks playback`() {
        val s = opened()
        s.approve()
        draftsOn = false
        s.approve()
        assertTrue(s.revoked)
        assertEquals(VoicePreviewDecision.NONE, s.state!!.decision)
        assertNull(s.playablePreview())
    }

    @Test
    fun `drafts switched off before regenerating skips the voice entirely`() {
        val s = opened()
        draftsOn = false
        generate(s)
        assertEquals(1, synthesisRuns)
        assertTrue(s.revoked)
        assertNull(s.state!!.preview)
    }

    @Test
    fun `drafts already off when the review opens generates nothing`() {
        draftsOn = false
        val s = session()
        assertFalse(s.open())
        assertEquals(VoicePreviewReviewSession.REVOKED_BEFORE_OPEN, s.unavailable)
        generate(s)
        assertEquals(0, synthesisRuns)
        assertNull(s.state)
    }

    @Test
    fun `the timer refresh notices drafts switched off without a tap`() {
        val s = opened()
        draftsOn = false
        s.refreshLocal()
        assertTrue(s.revoked)
        assertNull(s.state!!.preview)
    }

    @Test
    fun `a draft dismissed while generating is discarded`() {
        val s = session()
        assertTrue(s.open())
        duringSynthesis = { draft = null }
        generate(s)
        assertEquals(VoicePreviewReviewSession.DRAFT_GONE, s.unavailable)
        assertNull(s.state!!.preview)
    }

    @Test
    fun `a draft edited while generating does not keep audio of the old text`() {
        val s = session()
        assertTrue(s.open())
        duringSynthesis = { draft = draft!!.copy(transcript = "Edited text") }
        generate(s)
        assertEquals(VoicePreviewPhase.EMPTY, s.state!!.phase)
        assertNull(s.state!!.preview)
        assertEquals("Edited text", s.state!!.binding.transcript)
    }

    @Test
    fun `a recipient changed while generating drops the result`() {
        val s = session()
        assertTrue(s.open())
        duringSynthesis = { draft = draft!!.copy(recipient = "+15550002222") }
        generate(s)
        assertNull(s.state!!.preview)
        s.approve()
        assertEquals(VoicePreviewDecision.NONE, s.state!!.decision)
    }

    @Test
    fun `observed revocation followed by reenable cannot revive an in-flight generation`() {
        val s = session()
        assertTrue(s.open())
        val generation = assertNotNull(s.beginGeneration())
        val result = s.synthesize(generation)
        draftsOn = false
        s.refreshLocal()
        assertTrue(s.revoked)
        draftsOn = true
        s.refreshLocal()
        s.finishGeneration(generation, result)
        assertNull(s.state!!.preview)
        s.approve()
        assertEquals(VoicePreviewDecision.NONE, s.state!!.decision)
        generate(s)
        assertEquals(VoicePreviewPhase.READY, s.state!!.phase)
    }

    @Test
    fun `observed edit followed by reverting the text invalidates the in-flight generation`() {
        val s = session()
        assertTrue(s.open())
        val generation = assertNotNull(s.beginGeneration())
        val result = s.synthesize(generation)
        val original = draft
        draft = draft!!.copy(transcript = "Changed")
        s.refreshLocal()
        draft = original
        s.refreshLocal()
        s.finishGeneration(generation, result)
        assertNull(s.state!!.preview)
        assertEquals(VoicePreviewDecision.NONE, s.state!!.decision)
        generate(s)
        assertNotNull(s.playablePreview())
    }

    @Test
    fun `duplicate generation completion cannot replace a reviewed preview or extend expiry`() {
        val s = session()
        assertTrue(s.open())
        val generation = assertNotNull(s.beginGeneration())
        val result = s.synthesize(generation)
        s.finishGeneration(generation, result)
        s.approve()
        val reviewed = s.state!!
        now += 1_000
        s.finishGeneration(generation, ready())
        assertEquals(reviewed, s.state)
    }

    @Test
    fun `an older completion cannot replace a newer attempt for the same binding`() {
        val s = session()
        assertTrue(s.open())
        val older = assertNotNull(s.beginGeneration())
        val oldResult = s.synthesize(older)
        val newer = assertNotNull(s.beginGeneration())
        s.finishGeneration(older, oldResult)
        assertNull(s.state!!.preview)
        s.finishGeneration(newer, s.synthesize(newer))
        s.approve()
        val reviewed = s.state!!
        s.finishGeneration(older, oldResult)
        assertEquals(reviewed, s.state)
    }

    @Test
    fun `an invalidated generation cannot start synthesis after permission returns`() {
        val s = session()
        assertTrue(s.open())
        val generation = assertNotNull(s.beginGeneration())
        draftsOn = false
        s.refreshLocal()
        draftsOn = true
        s.refreshLocal()
        assertEquals(LocalVoicePreviewResult.Rejected.CANCELLED, s.synthesize(generation))
        assertEquals(0, synthesisRuns)
    }

    @Test
    fun `regeneration immediately removes the previous playable or approvable preview`() {
        val s = opened()
        s.approve()
        assertNotNull(s.beginGeneration())
        assertNull(s.playablePreview())
        s.approve()
        assertEquals(VoicePreviewDecision.NONE, s.state!!.decision)
        assertNull(s.state!!.expiresAtMs)
    }

    @Test
    fun `emergency stop refuses opening before recipient lookup or synthesis`() {
        stopped = true
        val s = session()
        assertFalse(s.open())
        assertEquals(VoicePreviewReviewSession.STOPPED_BEFORE_OPEN, s.unavailable)
        assertEquals(0, bindingReads)
        assertEquals(0, synthesisRuns)
    }

    @Test
    fun `emergency stop engaged during recipient lookup refuses generation`() {
        duringBindingRead = { stopped = true }
        val s = session()
        assertFalse(s.open())
        assertEquals(VoicePreviewReviewSession.STOPPED_BEFORE_OPEN, s.unavailable)
        assertEquals(1, bindingReads)
        assertEquals(0, synthesisRuns)
    }

    @Test
    fun `emergency stop during PCM synthesis cancels and discards the attempt`() {
        val s = session()
        assertTrue(s.open())
        val generation = assertNotNull(s.beginGeneration())
        duringSynthesis = { stopped = true }
        val result = s.synthesize(generation)
        assertEquals(LocalVoicePreviewResult.Rejected.CANCELLED, result)
        assertTrue(s.revoked)
        assertEquals(VoicePreviewReviewSession.STOPPED, s.state!!.message)
        stopped = false
        s.refreshLocal()
        s.finishGeneration(generation, ready())
        assertNull(s.playablePreview())
        s.approve()
        assertEquals(VoicePreviewDecision.NONE, s.state!!.decision)
        duringSynthesis = {}
        generate(s)
        assertNotNull(s.playablePreview())
    }

    @Test
    fun `emergency stop after approval clears audio and does not revive it on release`() {
        val s = opened()
        s.approve()
        assertEquals(VoicePreviewDecision.APPROVED, s.state!!.decision)
        val readsBeforeStop = bindingReads
        stopped = true
        assertNull(s.playablePreview())
        s.approve()
        assertNull(s.beginGeneration())
        assertEquals(readsBeforeStop, bindingReads)
        assertEquals(VoicePreviewDecision.NONE, s.state!!.decision)
        assertEquals(VoicePreviewReviewSession.STOPPED, s.state!!.message)
        stopped = false
        s.refreshLocal()
        assertNull(s.playablePreview())
        assertFalse(s.revoked)
        generate(s)
        assertNotNull(s.playablePreview())
    }

    @Test
    fun `worker cancellation during a PCM callback produces no playable preview`() {
        val s = session()
        assertTrue(s.open())
        val generation = assertNotNull(s.beginGeneration())
        var cancelled = false
        duringSynthesis = { cancelled = true }
        val result = s.synthesize(generation) { cancelled }
        assertEquals(LocalVoicePreviewResult.Rejected.CANCELLED, result)
        s.finishGeneration(generation, result)
        assertNull(s.playablePreview())
        assertEquals(VoicePreviewDecision.NONE, s.state!!.decision)
    }

    @Test
    fun `expiry is enforced through the session for approve and playback`() {
        val s = opened()
        assertNotNull(s.playablePreview())
        now += VoicePreviewReview.DEFAULT_TTL_MS - 1
        assertEquals(VoicePreviewPhase.READY, s.state!!.phase)
        now += 1
        assertNull(s.playablePreview())
        s.approve()
        assertEquals(VoicePreviewDecision.NONE, s.state!!.decision)
        assertEquals(VoicePreviewPhase.EXPIRED, s.state!!.phase)
        generate(s)
        assertEquals(VoicePreviewPhase.READY, s.state!!.phase)
        assertNotNull(s.playablePreview())
    }
}

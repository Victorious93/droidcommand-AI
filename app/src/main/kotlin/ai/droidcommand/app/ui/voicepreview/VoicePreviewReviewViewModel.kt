package ai.droidcommand.app.ui.voicepreview

import ai.droidcommand.app.communications.DraftRuntime
import ai.droidcommand.app.voice.VoiceRuntime
import ai.droidcommand.voice.LocalVoicePreviewBuilder
import ai.droidcommand.voice.LocalVoicePreviewResult
import ai.droidcommand.voice.VoicePreviewBinding
import ai.droidcommand.voice.VoicePreviewReview
import ai.droidcommand.voice.VoicePreviewReviewState
import ai.droidcommand.voice.WavHeader
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class VoicePreviewReviewUi(
    val review: VoicePreviewReviewState? = null,
    val generating: Boolean = false,
    val playing: Boolean = false,
    val durationMs: Long? = null,
    val fingerprint: String? = null,
    /** Set when the draft can no longer be reviewed at all. */
    val unavailable: String? = null,
    /** True while conversation permission is off or the emergency stop is on. */
    val revoked: Boolean = false,
)

/**
 * Owner-facing review of one listen-only voice preview made from a reply draft, using the on-device neural voice.
 * It never sends, never hands the audio to VictorSMS and never changes the draft. The review rules, expiry and the
 * fail-closed check of the conversation's draft permission live in [VoicePreviewReviewSession].
 * COMPILES; NEVER RUN on a device.
 */
@HiltViewModel
class VoicePreviewReviewViewModel @Inject constructor(
    private val drafts: DraftRuntime,
    private val voice: VoiceRuntime,
) : ViewModel() {
    private val mutable = MutableStateFlow(VoicePreviewReviewUi())
    val ui: StateFlow<VoicePreviewReviewUi> = mutable.asStateFlow()

    private var session: VoicePreviewReviewSession? = null
    private var draftId: String? = null
    private var generationJob: Job? = null
    private var tickerJob: Job? = null
    private val player = WavPreviewPlayer()

    /** Opens the review for [id] and generates the first preview. */
    fun open(id: String) {
        if (draftId == id) return
        draftId = id
        viewModelScope.launch {
            val s = VoicePreviewReviewSession(
                draftId = id,
                clock = android.os.SystemClock::elapsedRealtime,
                currentBinding = ::currentBinding,
                localSnapshot = ::localSnapshot,
                conversationAllowed = { conversation -> conversation in drafts.inbox.enabledAt() },
                emergencyStopped = drafts::isEmergencyStopped,
                synthesize = { text, cancelled ->
                    voice.refresh()
                    val synth = voice.neuralSynthesizer()
                    if (synth == null) LocalVoicePreviewResult.Rejected.UNAVAILABLE else LocalVoicePreviewBuilder(synth).build(text, isCancelled = cancelled)
                },
            )
            val generateFirst = withContext(Dispatchers.IO) { s.open() }
            session = s
            publish()
            startTicker()
            if (generateFirst) generate()
        }
    }

    private fun currentBinding(id: String): VoicePreviewBinding? {
        val draft = drafts.inbox.pending().firstOrNull { it.id == id && it.text.isNotBlank() } ?: return null
        return VoicePreviewBinding(
            draftId = draft.id,
            transcript = draft.text,
            conversation = draft.conversation,
            actor = "owner",
            recipient = runCatching { drafts.verifiedMediaRecipient(draft.conversation) }.getOrNull(),
        )
    }

    /** Local read only: no VictorSMS call. */
    private fun localSnapshot(id: String): VoicePreviewDraftSnapshot? {
        val draft = drafts.inbox.pending().firstOrNull { it.id == id && it.text.isNotBlank() } ?: return null
        return VoicePreviewDraftSnapshot(draft.id, draft.text, draft.conversation)
    }

    fun regenerate() = generate()

    private fun generate() {
        val s = session ?: return
        if (generationJob?.isActive == true) return
        stopPlayback()
        generationJob = viewModelScope.launch {
            val generation = withContext(Dispatchers.IO) { s.beginGeneration() }
            if (generation == null) {
                publish()
                return@launch
            }
            mutable.value = mutable.value.copy(generating = true)
            publish()
            val result = withContext(Dispatchers.IO) { s.synthesize(generation) { !isActive } }
            // Re-check consent and the draft: a result that finished after drafts were switched off is dropped.
            withContext(Dispatchers.IO) { s.finishGeneration(generation, result) }
            mutable.value = mutable.value.copy(generating = false)
            publish()
        }
    }

    fun play() {
        val s = session ?: return
        viewModelScope.launch {
            val preview = withContext(Dispatchers.IO) { s.playablePreview() }
            publish()
            if (preview == null) return@launch
            mutable.value = mutable.value.copy(playing = true)
            player.play(preview.copyWavBytes()) {
                viewModelScope.launch { mutable.value = mutable.value.copy(playing = false) }
            }
        }
    }

    fun stopPlayback() {
        player.stop()
        mutable.value = mutable.value.copy(playing = false)
    }

    fun approve() {
        val s = session ?: return
        viewModelScope.launch {
            // Re-read consent and the draft so an expired preview, a revoked conversation, or an edited text or
            // changed recipient cannot be approved against a stale preview.
            withContext(Dispatchers.IO) { s.approve() }
            publish()
        }
    }

    fun decline() {
        val s = session ?: return
        stopPlayback()
        viewModelScope.launch {
            withContext(Dispatchers.IO) { s.decline() }
            publish()
        }
    }

    /** While the screen is open, notice expiry and a switched-off conversation without waiting for a tap. */
    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = viewModelScope.launch {
            while (isActive) {
                delay(TICK_MS)
                val s = session ?: continue
                // Observe revocation and local edits during synthesis too; a stale attempt must not be restored.
                withContext(Dispatchers.IO) { s.refreshLocal() }
                publish()
            }
        }
    }

    private fun publish() {
        val s = session
        val st = s?.state
        val info = st?.preview?.let { WavHeader.parse(it.copyWavBytes()) }
        mutable.value = mutable.value.copy(
            review = st,
            durationMs = info?.durationMs,
            fingerprint = st?.preview?.let { VoicePreviewReview.audioFingerprint(it) },
            unavailable = if (s != null) s.unavailable else mutable.value.unavailable,
            revoked = s?.revoked ?: false,
        )
        if (mutable.value.playing && (st?.preview == null || s?.revoked == true)) {
            player.stop()
            mutable.value = mutable.value.copy(playing = false)
        }
    }

    override fun onCleared() {
        generationJob?.cancel()
        tickerJob?.cancel()
        player.release()
    }

    private companion object {
        const val TICK_MS = 1_000L
    }
}

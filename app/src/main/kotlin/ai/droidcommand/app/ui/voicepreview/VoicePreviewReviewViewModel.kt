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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
)

/**
 * Owner-facing review of one listen-only voice preview made from a reply draft, using the on-device neural voice.
 * It never sends, never hands the audio to VictorSMS and never changes the draft. COMPILES; NEVER RUN on a device.
 */
@HiltViewModel
class VoicePreviewReviewViewModel @Inject constructor(
    private val drafts: DraftRuntime,
    private val voice: VoiceRuntime,
) : ViewModel() {
    private val mutable = MutableStateFlow(VoicePreviewReviewUi())
    val ui: StateFlow<VoicePreviewReviewUi> = mutable.asStateFlow()

    private var review: VoicePreviewReview? = null
    private var draftId: String? = null
    private var generationJob: Job? = null
    private val player = WavPreviewPlayer()

    /** Opens the review for [id] and generates the first preview. */
    fun open(id: String) {
        if (draftId == id) return
        draftId = id
        viewModelScope.launch {
            val binding = withContext(Dispatchers.IO) { currentBinding(id) }
            if (binding == null) {
                mutable.value = VoicePreviewReviewUi(unavailable = "That reply draft is no longer available.")
                return@launch
            }
            review = VoicePreviewReview(binding)
            publish()
            generate()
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

    fun regenerate() = generate()

    private fun generate() {
        val r = review ?: return
        val id = draftId ?: return
        if (generationJob?.isActive == true) return
        stopPlayback()
        r.beginGeneration()
        mutable.value = mutable.value.copy(generating = true)
        publish()
        generationJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                // Re-read the draft so an edited text or a changed recipient invalidates the old decision.
                val latest = currentBinding(id)
                if (latest == null) {
                    null
                } else {
                    r.invalidateIfChanged(latest)
                    voice.refresh()
                    val synth = voice.neuralSynthesizer()
                    if (synth == null) LocalVoicePreviewResult.Rejected.UNAVAILABLE else LocalVoicePreviewBuilder(synth).build(latest.transcript)
                }
            }
            if (result == null) {
                mutable.value = mutable.value.copy(generating = false, unavailable = "That reply draft is no longer available.")
                return@launch
            }
            r.recordGeneration(result)
            mutable.value = mutable.value.copy(generating = false)
            publish()
        }
    }

    fun play() {
        val preview = review?.state?.preview ?: return
        mutable.value = mutable.value.copy(playing = true)
        player.play(preview.copyWavBytes()) {
            viewModelScope.launch { mutable.value = mutable.value.copy(playing = false) }
        }
    }

    fun stopPlayback() {
        player.stop()
        mutable.value = mutable.value.copy(playing = false)
    }

    fun approve() {
        val r = review ?: return
        val id = draftId ?: return
        viewModelScope.launch {
            // Re-read the draft so an edited text or changed recipient cannot be approved against a stale preview.
            val latest = withContext(Dispatchers.IO) { currentBinding(id) }
            if (latest == null) {
                mutable.value = mutable.value.copy(unavailable = "That reply draft is no longer available.")
                return@launch
            }
            r.invalidateIfChanged(latest)
            r.approve()
            publish()
        }
    }

    fun decline() {
        stopPlayback()
        review?.decline()
        publish()
    }

    private fun publish() {
        val s = review?.state
        val info = s?.preview?.let { WavHeader.parse(it.copyWavBytes()) }
        mutable.value = mutable.value.copy(
            review = s,
            durationMs = info?.durationMs,
            fingerprint = s?.preview?.let { VoicePreviewReview.audioFingerprint(it) },
        )
    }

    override fun onCleared() {
        generationJob?.cancel()
        player.release()
    }
}

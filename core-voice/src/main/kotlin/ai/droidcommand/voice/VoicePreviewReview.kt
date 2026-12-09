package ai.droidcommand.voice

import java.security.MessageDigest

/**
 * What a generated voice preview is bound to: the draft text (transcript), the conversation, who is acting and the
 * recipient. A decision only counts while the binding it was made for is unchanged.
 */
data class VoicePreviewBinding(
    val draftId: String,
    val transcript: String,
    val conversation: String,
    /** Who asked for the preview, e.g. the owner. */
    val actor: String,
    /** Recipient as verified by VictorSMS, or null when it is not known. */
    val recipient: String?,
)

enum class VoicePreviewDecision { NONE, APPROVED, DECLINED }

enum class VoicePreviewPhase {
    /** Nothing generated yet. */
    EMPTY,

    /** A preview is ready to listen to. */
    READY,

    /** The last generation was refused or failed; nothing playable exists. */
    FAILED,
}

data class VoicePreviewReviewState(
    val binding: VoicePreviewBinding,
    val phase: VoicePreviewPhase = VoicePreviewPhase.EMPTY,
    val preview: LocalVoicePreview? = null,
    val decision: VoicePreviewDecision = VoicePreviewDecision.NONE,
    /** Plain-English explanation of the last change, shown on the review screen. */
    val message: String? = null,
    /** How many previews were generated for this review. */
    val generations: Int = 0,
)

/**
 * Pure review logic for one listen-only voice preview: generate, listen, decline, regenerate, approve.
 *
 * Guarantees, all covered by tests:
 * - Nothing here sends, drafts, or hands anything to another app. [VoicePreviewDecision.APPROVED] only records that the
 *   owner liked this exact preview; the draft stays a draft until the normal confirmed send path.
 * - A decision is tied to the binding and to the preview it was made for. Editing the transcript, or changing the
 *   conversation, actor or recipient, or regenerating, clears it ([invalidateIfChanged], [recordGeneration]).
 * - Approve is refused unless a preview is ready and has not been declined.
 * - Size and length limits are [LocalVoicePreviewBuilder]'s; a refused generation leaves no preview behind.
 */
class VoicePreviewReview(binding: VoicePreviewBinding) {
    var state: VoicePreviewReviewState = VoicePreviewReviewState(binding)
        private set

    /** Marks a generation as started. The decision is cleared because a new preview is coming. */
    fun beginGeneration(): VoicePreviewReviewState {
        state = state.copy(decision = VoicePreviewDecision.NONE, message = "Generating the voice preview…")
        return state
    }

    /** Records the outcome of one generation. A rejection removes any earlier preview and any decision. */
    fun recordGeneration(result: LocalVoicePreviewResult): VoicePreviewReviewState {
        state = when (result) {
            is LocalVoicePreviewResult.Ready -> state.copy(
                phase = VoicePreviewPhase.READY,
                preview = result.preview,
                decision = VoicePreviewDecision.NONE,
                message = "Listen to the preview, then decline, regenerate or approve it. Nothing is sent from here.",
                generations = state.generations + 1,
            )
            is LocalVoicePreviewResult.Rejected -> state.copy(
                phase = VoicePreviewPhase.FAILED,
                preview = null,
                decision = VoicePreviewDecision.NONE,
                message = rejectionMessage(result),
                generations = state.generations + 1,
            )
        }
        return state
    }

    /** The owner approves this exact preview. Local only: never sends and never changes the draft. */
    fun approve(): VoicePreviewReviewState {
        state = when {
            state.decision == VoicePreviewDecision.DECLINED ->
                state.copy(message = "This preview was declined. Regenerate it first if you want to approve one.")
            state.phase != VoicePreviewPhase.READY || state.preview == null ->
                state.copy(message = "There is no preview to approve yet.")
            else -> state.copy(
                decision = VoicePreviewDecision.APPROVED,
                message = "Approved for your own review only. Nothing was sent; the draft is still a draft and sending still needs the normal confirmed path.",
            )
        }
        return state
    }

    /** The owner declines this preview. It stays listenable but can no longer be approved until regenerated. */
    fun decline(): VoicePreviewReviewState {
        state = if (state.phase == VoicePreviewPhase.READY && state.preview != null) {
            state.copy(
                decision = VoicePreviewDecision.DECLINED,
                message = "Declined. Nothing was sent. Regenerate to try again.",
            )
        } else {
            state.copy(message = "There is no preview to decline.")
        }
        return state
    }

    /**
     * Call whenever the caller learns the current binding (e.g. the draft text or the verified recipient changed).
     * If it differs from the one the preview was generated for, the preview and any decision are dropped.
     */
    fun invalidateIfChanged(current: VoicePreviewBinding): VoicePreviewReviewState {
        if (current != state.binding) {
            state = VoicePreviewReviewState(
                binding = current,
                generations = state.generations,
                message = "The text or recipient changed, so the old preview and its decision no longer count. Generate a new preview.",
            )
        }
        return state
    }

    /** True only when the owner approved, the preview still exists, and [current] is the binding it was approved for. */
    fun isApprovedFor(current: VoicePreviewBinding): Boolean =
        state.decision == VoicePreviewDecision.APPROVED && state.preview != null && current == state.binding

    companion object {
        fun rejectionMessage(reason: LocalVoicePreviewResult.Rejected): String = when (reason) {
            LocalVoicePreviewResult.Rejected.INVALID_TEXT -> "There is no text to speak, or it is longer than 2,000 characters."
            LocalVoicePreviewResult.Rejected.UNAVAILABLE -> "The on-device neural voice is not installed or cannot load. Download it under Settings → Voice models."
            LocalVoicePreviewResult.Rejected.INVALID_AUDIO -> "The voice produced no usable audio."
            LocalVoicePreviewResult.Rejected.TOO_LARGE -> "The audio would be larger than the 128 KiB preview limit. Use shorter text."
            LocalVoicePreviewResult.Rejected.CANCELLED -> "Preview generation was cancelled."
            LocalVoicePreviewResult.Rejected.SYNTHESIS_FAILED -> "The voice failed to generate audio."
        }

        /** Short fingerprint of the audio, so the screen can show which preview a decision belongs to. */
        fun audioFingerprint(preview: LocalVoicePreview): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(preview.copyWavBytes())
            return digest.take(6).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }
    }
}

/** Reads the header of a WAV produced by [LocalVoicePreviewBuilder]; null if it is not a valid PCM WAV. */
data class WavInfo(val sampleRate: Int, val pcmBytes: Int) {
    val durationMs: Long get() = if (sampleRate <= 0) 0 else pcmBytes * 1000L / (sampleRate * 2L)
}

object WavHeader {
    fun parse(wav: ByteArray): WavInfo? {
        if (wav.size < 44) return null
        if (String(wav, 0, 4, Charsets.US_ASCII) != "RIFF" || String(wav, 8, 4, Charsets.US_ASCII) != "WAVE") return null
        fun le16(o: Int) = (wav[o].toInt() and 0xff) or ((wav[o + 1].toInt() and 0xff) shl 8)
        fun le32(o: Int) = le16(o) or (le16(o + 2) shl 16)
        if (le16(20) != 1 || le16(22) != 1 || le16(34) != 16) return null // PCM, mono, 16-bit
        val rate = le32(24)
        val declared = le32(40)
        val available = wav.size - 44
        if (rate <= 0 || declared < 0) return null
        return WavInfo(rate, minOf(declared, available))
    }
}

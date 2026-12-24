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

    /** The preview (and any approval of it) passed its time limit; it no longer counts and is not playable. */
    EXPIRED,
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
    /** When the current preview stops counting, or null when there is no preview. */
    val expiresAtMs: Long? = null,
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
 * - A preview expires [ttlMs] after it was generated. At and after that moment it is dropped together with any
 *   approval, and approve is refused until a new preview is generated ([expireIfDue]).
 * - Size and length limits are [LocalVoicePreviewBuilder]'s; a refused generation leaves no preview behind.
 *
 * Not thread-safe by itself; the caller serialises access.
 */
class VoicePreviewReview(
    binding: VoicePreviewBinding,
    private val clock: () -> Long = System::currentTimeMillis,
    private val ttlMs: Long = DEFAULT_TTL_MS,
) {
    init {
        require(ttlMs > 0) { "A voice preview lifetime must be positive." }
    }

    private var current: VoicePreviewReviewState = VoicePreviewReviewState(binding)

    /** The current state, with expiry applied first, so a stale preview is never reported as ready or approved. */
    val state: VoicePreviewReviewState
        get() {
            expireIfDue()
            return current
        }

    private fun expireIfDue() {
        val expiresAt = current.expiresAtMs ?: return
        if (current.phase == VoicePreviewPhase.READY && clock() !in (expiresAt - ttlMs) until expiresAt) {
            current = current.copy(
                phase = VoicePreviewPhase.EXPIRED,
                preview = null,
                decision = VoicePreviewDecision.NONE,
                message = EXPIRED_MESSAGE,
                expiresAtMs = null,
            )
        }
    }

    /** The preview that may be played right now, or null when there is none or it has expired. */
    fun playablePreview(): LocalVoicePreview? = state.let { if (it.phase == VoicePreviewPhase.READY) it.preview else null }

    /** Marks a generation as started. The previous preview and its decision no longer count. */
    fun beginGeneration(): VoicePreviewReviewState {
        current = state.copy(
            phase = VoicePreviewPhase.EMPTY,
            preview = null,
            decision = VoicePreviewDecision.NONE,
            message = "Generating the voice preview…",
            expiresAtMs = null,
        )
        return current
    }

    /** Records the outcome of one generation. A rejection removes any earlier preview and any decision. */
    fun recordGeneration(result: LocalVoicePreviewResult): VoicePreviewReviewState {
        val before = state
        current = when (result) {
            is LocalVoicePreviewResult.Ready -> before.copy(
                phase = VoicePreviewPhase.READY,
                preview = result.preview,
                decision = VoicePreviewDecision.NONE,
                message = "Listen to the preview, then decline, regenerate or approve it. Nothing is sent from here.",
                generations = before.generations + 1,
                expiresAtMs = clock() + ttlMs,
            )
            is LocalVoicePreviewResult.Rejected -> before.copy(
                phase = VoicePreviewPhase.FAILED,
                preview = null,
                decision = VoicePreviewDecision.NONE,
                message = rejectionMessage(result),
                generations = before.generations + 1,
                expiresAtMs = null,
            )
        }
        return current
    }

    /**
     * Drops the preview and any decision because the conversation's permission was taken away. The next successful
     * generation starts over.
     */
    fun discardForRevocation(message: String): VoicePreviewReviewState {
        current = state.copy(
            phase = VoicePreviewPhase.EMPTY,
            preview = null,
            decision = VoicePreviewDecision.NONE,
            message = message,
            expiresAtMs = null,
        )
        return current
    }

    /** The owner approves this exact preview. Local only: never sends and never changes the draft. */
    fun approve(): VoicePreviewReviewState {
        val s = state
        current = when {
            s.phase == VoicePreviewPhase.EXPIRED -> s.copy(message = EXPIRED_APPROVE_MESSAGE)
            s.decision == VoicePreviewDecision.DECLINED ->
                s.copy(message = "This preview was declined. Regenerate it first if you want to approve one.")
            s.phase != VoicePreviewPhase.READY || s.preview == null ->
                s.copy(message = "There is no preview to approve yet.")
            else -> s.copy(
                decision = VoicePreviewDecision.APPROVED,
                message = "Approved for your own review only. Nothing was sent; the draft is still a draft and sending still needs the normal confirmed path.",
            )
        }
        return current
    }

    /** The owner declines this preview. It stays listenable but can no longer be approved until regenerated. */
    fun decline(): VoicePreviewReviewState {
        val s = state
        current = when {
            s.phase == VoicePreviewPhase.EXPIRED -> s.copy(message = EXPIRED_MESSAGE)
            s.phase == VoicePreviewPhase.READY && s.preview != null -> s.copy(
                decision = VoicePreviewDecision.DECLINED,
                message = "Declined. Nothing was sent. Regenerate to try again.",
            )
            else -> s.copy(message = "There is no preview to decline.")
        }
        return current
    }

    /**
     * Call whenever the caller learns the current binding (e.g. the draft text or the verified recipient changed).
     * If it differs from the one the preview was generated for, the preview and any decision are dropped.
     */
    fun invalidateIfChanged(currentBinding: VoicePreviewBinding): VoicePreviewReviewState {
        val s = state
        if (currentBinding != s.binding) {
            current = VoicePreviewReviewState(
                binding = currentBinding,
                generations = s.generations,
                message = "The text or recipient changed, so the old preview and its decision no longer count. Generate a new preview.",
            )
        }
        return current
    }

    /** True only when the owner approved, the preview still exists and has not expired, and [bindingNow] is the binding it was approved for. */
    fun isApprovedFor(bindingNow: VoicePreviewBinding): Boolean =
        state.let { it.decision == VoicePreviewDecision.APPROVED && it.preview != null && bindingNow == it.binding }

    companion object {
        /**
         * How long a generated preview, and any approval of it, stays valid. Matches the longest lifetime a
         * communications request may carry (the communications contract caps a request at 5 minutes): a review
         * decision is about the preview the owner just heard, not one from much earlier.
         */
        const val DEFAULT_TTL_MS = 5 * 60_000L

        const val EXPIRED_MESSAGE = "This voice preview expired. Regenerate it to make a new one."
        const val EXPIRED_APPROVE_MESSAGE = "This voice preview expired, so it cannot be approved. Regenerate it to make a new one."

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
        // Only the fixed, mono PCM layout emitted by LocalVoicePreviewBuilder is supported.
        if (String(wav, 12, 4, Charsets.US_ASCII) != "fmt " || String(wav, 36, 4, Charsets.US_ASCII) != "data") return null
        if (le32(4) != wav.size - 8 || le32(16) != 16 || le16(32) != 2) return null
        if (rate !in 1..(Int.MAX_VALUE / 2) || le32(28) != rate * 2) return null
        if (declared <= 0 || declared != available || declared % 2 != 0) return null
        return WavInfo(rate, declared)
    }
}

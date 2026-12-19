package ai.droidcommand.app.ui.voicepreview

import ai.droidcommand.voice.LocalVoicePreview
import ai.droidcommand.voice.LocalVoicePreviewResult
import ai.droidcommand.voice.VoicePreviewBinding
import ai.droidcommand.voice.VoicePreviewReview
import ai.droidcommand.voice.VoicePreviewReviewState

/** The reply draft as it is right now, read without asking VictorSMS anything. */
data class VoicePreviewDraftSnapshot(
    val draftId: String,
    val transcript: String,
    val conversation: String,
)

/**
 * The review steps behind [VoicePreviewReviewViewModel], free of Android and coroutine code so they can be tested on
 * the JVM: opening a draft, generating, finishing a generation, approving, declining and choosing what may be played.
 *
 * Fail-closed consent: before a generation starts, when it finishes, and before approve, play or a refresh, the draft
 * must still be pending AND drafts must still be switched on for its conversation ([conversationAllowed]). If either
 * stopped being true, the preview and any decision are dropped and nothing can be approved or played until the owner
 * switches drafts back on and regenerates. A generation that finishes after the draft text or recipient changed is
 * also dropped, because its audio speaks the old text.
 *
 * Nothing here sends, drafts or hands anything to VictorSMS. Every method is synchronised, because generation runs on
 * a worker thread while taps and the refresh timer arrive from the main thread.
 */
class VoicePreviewReviewSession(
    private val draftId: String,
    private val currentBinding: (String) -> VoicePreviewBinding?,
    private val localSnapshot: (String) -> VoicePreviewDraftSnapshot?,
    private val conversationAllowed: (String) -> Boolean,
    private val synthesize: (String) -> LocalVoicePreviewResult,
    private val clock: () -> Long = System::currentTimeMillis,
    private val ttlMs: Long = VoicePreviewReview.DEFAULT_TTL_MS,
) {
    var review: VoicePreviewReview? = null
        private set

    /** Set when the draft can no longer be reviewed at all. */
    var unavailable: String? = null
        private set

    /** True while the conversation's draft permission is off. */
    var revoked: Boolean = false
        private set

    val state: VoicePreviewReviewState? @Synchronized get() = review?.state

    /** A particular attempt, even when the binding is identical to an earlier attempt. */
    class Generation internal constructor(internal val binding: VoicePreviewBinding)

    private var activeGeneration: Generation? = null

    private sealed interface Access {
        data class Allowed(val binding: VoicePreviewBinding) : Access
        data object DraftGone : Access
        data object Revoked : Access
    }

    private fun access(): Access {
        val binding = currentBinding(draftId) ?: return Access.DraftGone
        return if (conversationAllowed(binding.conversation)) Access.Allowed(binding) else Access.Revoked
    }

    /** Opens the review. Returns true when the first preview should be generated. */
    @Synchronized
    fun open(): Boolean {
        activeGeneration = null
        unavailable = null
        return when (val a = access()) {
            Access.DraftGone -> {
                review = null
                unavailable = DRAFT_GONE
                false
            }
            Access.Revoked -> {
                review = null
                revoked = true
                unavailable = REVOKED_BEFORE_OPEN
                false
            }
            is Access.Allowed -> {
                revoked = false
                review = VoicePreviewReview(a.binding, clock, ttlMs)
                true
            }
        }
    }

    /**
     * Checks consent and the binding, then starts a new attempt. Its identity, not just the binding, must match
     * at completion. Returns null when nothing may be generated (see [unavailable], [revoked] and the review message).
     */
    @Synchronized
    fun beginGeneration(): Generation? {
        val r = review ?: return null
        return when (val a = access()) {
            Access.DraftGone -> {
                draftGone()
                null
            }
            Access.Revoked -> {
                revoke(r)
                null
            }
            is Access.Allowed -> {
                revoked = false
                unavailable = null
                r.invalidateIfChanged(a.binding)
                r.beginGeneration()
                Generation(a.binding).also { activeGeneration = it }
            }
        }
    }

    /** Blocking: call off the main thread. Do not hold the session lock while the voice is running. */
    fun synthesize(generation: Generation): LocalVoicePreviewResult {
        if (!synchronized(this) { activeGeneration === generation }) return LocalVoicePreviewResult.Rejected.CANCELLED
        return synthesize.invoke(generation.binding.transcript)
    }

    /**
     * Records a finished generation, unless the draft disappeared, its conversation's permission was revoked, or its
     * text or recipient changed while the voice was working. In those cases the result is dropped.
     */
    @Synchronized
    fun finishGeneration(generation: Generation, result: LocalVoicePreviewResult) {
        // A duplicate, superseded or invalidated attempt must never resurrect audio or replace a newer decision.
        if (activeGeneration !== generation) return
        activeGeneration = null
        val r = review ?: return
        when (val a = access()) {
            Access.DraftGone -> draftGone()
            Access.Revoked -> revoke(r)
            is Access.Allowed -> {
                revoked = false
                if (a.binding != generation.binding) r.invalidateIfChanged(a.binding) else r.recordGeneration(result)
            }
        }
    }

    @Synchronized
    fun approve() {
        val r = review ?: return
        when (val a = access()) {
            Access.DraftGone -> draftGone()
            Access.Revoked -> revoke(r)
            is Access.Allowed -> {
                revoked = false
                invalidateIfChanged(r, a.binding)
                r.approve()
            }
        }
    }

    @Synchronized
    fun decline() {
        val r = review ?: return
        refreshLocal()
        if (unavailable == null && !revoked) r.decline()
    }

    /**
     * Local-only refresh for the timer while the screen is open: notices a dismissed draft, drafts switched off for
     * the conversation, an edited text, and expiry. It does not ask VictorSMS for the recipient.
     */
    @Synchronized
    fun refreshLocal() {
        val r = review ?: return
        if (unavailable == DRAFT_GONE) return
        val snap = localSnapshot(draftId)
        if (snap == null) {
            draftGone()
            return
        }
        if (!conversationAllowed(snap.conversation)) {
            revoke(r)
            return
        }
        if (revoked) {
            // Drafts were switched back on. The discarded preview stays discarded until the owner regenerates.
            revoked = false
        }
        val bound = r.state.binding
        if (snap.draftId != bound.draftId || snap.transcript != bound.transcript || snap.conversation != bound.conversation) {
            invalidateIfChanged(r, bound.copy(draftId = snap.draftId, transcript = snap.transcript, conversation = snap.conversation))
        }
        r.state // applies expiry
    }

    /** The audio that may be played now, or null when consent is gone, the preview expired, or there is none. */
    @Synchronized
    fun playablePreview(): LocalVoicePreview? {
        val r = review ?: return null
        when (val a = access()) {
            Access.DraftGone -> {
                draftGone()
                return null
            }
            Access.Revoked -> {
                revoke(r)
                return null
            }
            is Access.Allowed -> {
                revoked = false
                invalidateIfChanged(r, a.binding)
            }
        }
        return r.playablePreview()
    }

    private fun invalidateIfChanged(r: VoicePreviewReview, binding: VoicePreviewBinding) {
        if (r.state.binding != binding) activeGeneration = null
        r.invalidateIfChanged(binding)
    }

    private fun draftGone() {
        activeGeneration = null
        review?.discardForRevocation(DRAFT_GONE)
        unavailable = DRAFT_GONE
    }

    private fun revoke(r: VoicePreviewReview) {
        activeGeneration = null
        revoked = true
        r.discardForRevocation(REVOKED)
    }

    companion object {
        const val DRAFT_GONE = "That reply draft is no longer available."
        const val REVOKED = "Drafts were switched off for this conversation, so the voice preview and any decision were discarded. Nothing was sent. Switch drafts back on for it in Communications, then regenerate."
        const val REVOKED_BEFORE_OPEN = "Drafts are switched off for this conversation, so no voice preview can be reviewed. Switch drafts back on for it in Communications first."
    }
}

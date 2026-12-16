package ai.droidcommand.voice

/**
 * Foreground Talk to PC turn boundary. Pure JVM: this does not record, send, speak or open a connection.
 *
 * The UI must supply a fresh target only when the owner-selected, authenticated PC route is known to
 * run the model on the PC. A pin is an opaque settings revision, not a credential. Call [end] on
 * leaving foreground or changing route. An action sink must be nonblocking: it enqueues or cancels
 * work; it must not wait for an engine or network callback while this gate owns the turn.
 */
class PcVoiceTurnGate<Target : Any> {
    class Token internal constructor()

    enum class Stage { IDLE, LISTENING, REVIEW, WAITING_FOR_REPLY, REPLIED }

    private data class Active<Target>(
        val token: Token,
        val target: Target,
        val stage: Stage,
    )

    private var active: Active<Target>? = null

    @Synchronized
    fun stage(): Stage = active?.stage ?: Stage.IDLE

    /** Explicit foreground Start, after the microphone permission and PC route checks succeed. */
    @Synchronized
    fun begin(
        foreground: Boolean,
        microphonePermitted: Boolean,
        verifiedPc: Target?,
    ): Token? {
        if (!foreground || !microphonePermitted || verifiedPc == null || active != null) return null
        return Token().also { active = Active(it, verifiedPc, Stage.LISTENING) }
    }

    /** A capture result is a draft for review; it must not initiate a request. */
    @Synchronized
    fun transcript(token: Token, text: String, onDraft: (String) -> Unit): Boolean {
        val turn = active ?: return false
        if (turn.token !== token || turn.stage != Stage.LISTENING) return false
        val draft = text.trim()
        if (draft.isEmpty()) return false
        active = turn.copy(stage = Stage.REVIEW)
        onDraft(draft)
        return true
    }

    /** Accept only an explicit Send tap for this draft, using the same freshly verified pin. */
    @Synchronized
    fun submit(
        token: Token,
        reviewedText: String,
        currentPc: Target?,
        enqueuePcOnly: (Target, String) -> Unit,
    ): Boolean {
        val turn = active ?: return false
        if (turn.token !== token || turn.stage != Stage.REVIEW) return false
        if (turn.target != currentPc) {
            active = null
            return false
        }
        val message = reviewedText.trim()
        if (message.isEmpty() || message.startsWith('/')) return false
        active = turn.copy(stage = Stage.WAITING_FOR_REPLY)
        enqueuePcOnly(turn.target, message)
        return true
    }

    /** Only the explicitly sent turn may publish and enqueue playback, at most once. */
    @Synchronized
    fun reply(
        token: Token,
        fromPc: Target,
        currentPc: Target?,
        text: String,
        onReply: (String) -> Unit,
    ): Boolean {
        val turn = active ?: return false
        if (turn.token !== token || turn.stage != Stage.WAITING_FOR_REPLY) return false
        if (turn.target != currentPc || turn.target != fromPc) {
            active = null
            return false
        }
        val message = text.trim()
        if (message.isEmpty()) return false
        active = turn.copy(stage = Stage.REPLIED)
        onReply(message)
        return true
    }

    /** Invalidate first: cancellation can synchronously deliver old STT or request callbacks. */
    @Synchronized
    fun end(cancelTurn: (Token) -> Unit = {}) {
        val previous = active ?: return
        active = null
        cancelTurn(previous.token)
    }
}

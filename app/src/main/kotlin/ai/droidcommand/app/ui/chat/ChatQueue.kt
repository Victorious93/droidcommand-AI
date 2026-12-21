package ai.droidcommand.app.ui.chat

/** One message typed while an earlier one was still being answered (Victorious Framework, 2026-12-21). */
data class QueuedMessage(val id: Long, val text: String)

/**
 * Messages waiting behind the reply in progress, sent one at a time in the order they were typed (plan
 * `docs/RIVAL_FEATURE_PLAN.md` R3 step 1). Pure, so the ordering rules run in a JVM test:
 *
 * - at most [MAX] wait; a sixth is refused, not dropped silently;
 * - the next one is sent only after a reply arrived. A failed or stopped turn **pauses** the queue, because the
 *   later messages may depend on the one that failed; the owner resumes it or clears it;
 * - each queued message goes through `ChatViewModel.send` when its turn comes, so slash commands, routing checks and
 *   tool approvals apply to it then, in order, exactly as if it had just been typed.
 */
internal object ChatQueue {
    const val MAX = 5

    fun hasRoom(queue: List<QueuedMessage>): Boolean = queue.size < MAX

    /** [queue] with [text] at the end, or unchanged when full or [text] is blank. */
    fun add(queue: List<QueuedMessage>, id: Long, text: String): List<QueuedMessage> {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || !hasRoom(queue)) return queue
        return queue + QueuedMessage(id, trimmed)
    }

    fun remove(queue: List<QueuedMessage>, id: Long): List<QueuedMessage> = queue.filterNot { it.id == id }

    /** The message to send now and what is left, or null and [queue] unchanged when nothing should go. */
    fun next(queue: List<QueuedMessage>, sending: Boolean, paused: Boolean): Pair<QueuedMessage?, List<QueuedMessage>> =
        if (sending || paused || queue.isEmpty()) null to queue else queue.first() to queue.drop(1)

    /** Whether a finished turn pauses the queue: only a reply lets the next message go on its own. */
    fun pausesAfter(replied: Boolean, queue: List<QueuedMessage>): Boolean = !replied && queue.isNotEmpty()

    const val PAUSED_NOTICE = "Your queued messages are waiting. Tap Send next to go on, or Clear to drop them."
    const val FULL_ERROR = "Up to 5 messages can wait. Remove one, or wait for the reply."
}

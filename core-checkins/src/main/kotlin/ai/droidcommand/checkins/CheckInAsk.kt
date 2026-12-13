package ai.droidcommand.checkins

sealed class CheckInLlmOutcome {
    data class Text(val reply: String) : CheckInLlmOutcome()

    /** Provider missing or policy has nowhere to send. Do not retry. */
    data class NotConfigured(val message: String) : CheckInLlmOutcome()

    data class Failed(val message: String) : CheckInLlmOutcome()
}

/**
 * One prompt, one reply, no tools. Implementations must not attach a tool
 * runner, must not offer tools on the request, and must refuse a model
 * tool-call instead of executing it.
 */
fun interface CheckInAsk {
    fun complete(prompt: String): CheckInLlmOutcome
}

object CheckInPrompt {
    const val SYSTEM =
        "You are a scheduled check-in. Answer the owner's prompt in plain text. " +
            "You have no tools. Do not send messages, change settings, run commands, " +
            "open apps, or take any other action. If you cannot answer from what you know, say so."

    fun wrap(userPrompt: String): String = SYSTEM + "\n\n" + userPrompt.trim()
}

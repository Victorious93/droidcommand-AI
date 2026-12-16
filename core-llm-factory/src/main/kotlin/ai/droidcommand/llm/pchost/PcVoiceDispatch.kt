package ai.droidcommand.llm.pchost

import ai.droidcommand.agent.Message
import ai.droidcommand.agent.Role
import ai.droidcommand.llm.LlmRequest
import ai.droidcommand.llm.LlmResponse
import ai.droidcommand.llm.routing.InferencePolicy
import ai.droidcommand.remote.RequestCancellation

/**
 * A non-secret snapshot supplied by the owner-selected PC settings and a fresh authenticated
 * inspection on the private route. The caller must check the pin again immediately before
 * opening a connection, and must never fall back to a general Chat sender.
 */
internal data class PcVoiceRoute(
    val settingsRevision: String,
    val policy: InferencePolicy,
    val target: PcHostTarget,
    val authenticatedPrivateConnection: Boolean,
    val inspectedLocation: PcModelLocation,
    val inspectedUpstream: String? = null,
) {
    val eligible: Boolean
        get() = settingsRevision.isNotBlank() && policy == InferencePolicy.PC_ONLY &&
            authenticatedPrivateConnection && target.model.isNotBlank() &&
            target.location == PcModelLocation.SERVER_LOCAL && target.upstream == null &&
            inspectedLocation == PcModelLocation.SERVER_LOCAL && inspectedUpstream == null
}

/** One reviewed text turn, without a history, tool catalog, search or alternative provider. */
internal class PcVoiceDispatch private constructor(
    private val pin: PcVoiceRoute,
    private val text: String,
) {
    val target: PcHostTarget get() = pin.target
    val cancellation = RequestCancellation()
    private var claimed = false
    private var finished = false

    /** The owner must already have pressed Send for this reviewed text. Invoked at most once. */
    @Synchronized
    fun claim(foreground: Boolean, freshRoute: PcVoiceRoute?): LlmRequest? {
        if (claimed || finished || cancellation.isCancelled) return null
        if (!foreground || freshRoute?.eligible != true || freshRoute != pin) {
            finished = true
            return null
        }
        claimed = true
        return LlmRequest(
            systemPrompt = null,
            messages = listOf(Message(Role.USER, text)),
            maxOutputTokens = 512,
        )
    }

    /** Only final text from the pinned turn is eligible for playback; never interpret tool calls. */
    @Synchronized
    fun finish(foreground: Boolean, freshRoute: PcVoiceRoute?, response: LlmResponse): String? {
        if (!claimed || finished || cancellation.isCancelled) return null
        finished = true
        if (!foreground || freshRoute?.eligible != true || freshRoute != pin) return null
        return (response as? LlmResponse.Text)?.content?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun end() {
        synchronized(this) { finished = true }
        cancellation.cancel()
    }

    companion object {
        fun fromSendTap(pinnedRoute: PcVoiceRoute?, reviewedText: String): PcVoiceDispatch? {
            val text = reviewedText.trim()
            if (pinnedRoute?.eligible != true || text.isEmpty() || text.startsWith('/') || text.length > 4_000) return null
            return PcVoiceDispatch(pinnedRoute, text)
        }
    }
}

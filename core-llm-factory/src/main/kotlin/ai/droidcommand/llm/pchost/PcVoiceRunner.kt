package ai.droidcommand.llm.pchost

import ai.droidcommand.llm.LlmRequest
import ai.droidcommand.llm.LlmResponse
import ai.droidcommand.remote.RequestCancellation
import ai.droidcommand.remote.RequestCancelled

/**
 * An ephemeral binding created by the PC route owner, after authenticated inspection over its
 * private connection. The runner cannot reconstruct the endpoint or redirect to a different one.
 * Implementations must not retry, follow redirects, send tools, or fall back to another provider.
 */
internal interface PcVoicePrivateSession {
    val route: PcVoiceRoute
    fun complete(request: LlmRequest, cancellation: RequestCancellation): LlmResponse
}

internal sealed interface PcVoiceRunResult {
    data class Text(val value: String) : PcVoiceRunResult
    data object Unavailable : PcVoiceRunResult
    data object Ended : PcVoiceRunResult
}

/**
 * Run on a worker, not the UI thread. Resolver returns only the current authenticated private PC
 * binding. The receiver still has to deliver [PcVoiceRunResult.Text] through its foreground turn
 * gate with the original token, since End may race with delivery after this method returns.
 */
internal class PcVoiceRunner(
    private val foreground: () -> Boolean,
    private val resolve: () -> PcVoicePrivateSession?,
) {
    fun run(dispatch: PcVoiceDispatch): PcVoiceRunResult {
        if (!foreground() || dispatch.cancellation.isCancelled) {
            dispatch.end()
            return PcVoiceRunResult.Ended
        }
        val session = resolve() ?: run {
            dispatch.end()
            return PcVoiceRunResult.Unavailable
        }
        val request = dispatch.claim(foreground(), session.route) ?: return rejected(dispatch)
        if (!foreground()) {
            dispatch.end()
            return PcVoiceRunResult.Ended
        }
        val reply = try {
            dispatch.cancellation.throwIfCancelled()
            session.complete(request, dispatch.cancellation)
        } catch (_: RequestCancelled) {
            dispatch.end()
            return PcVoiceRunResult.Ended
        }
        if (!foreground() || dispatch.cancellation.isCancelled) {
            dispatch.end()
            return PcVoiceRunResult.Ended
        }
        val current = resolve()
        val text = dispatch.finish(foreground(), current?.route, reply) ?: return rejected(dispatch)
        return PcVoiceRunResult.Text(text)
    }

    private fun rejected(dispatch: PcVoiceDispatch): PcVoiceRunResult =
        if (dispatch.cancellation.isCancelled || !foreground()) {
            PcVoiceRunResult.Ended
        } else {
            PcVoiceRunResult.Unavailable
        }
}

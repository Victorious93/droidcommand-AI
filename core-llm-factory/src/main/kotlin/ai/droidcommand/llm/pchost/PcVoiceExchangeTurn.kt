package ai.droidcommand.llm.pchost

import ai.droidcommand.remote.RequestCancellation
import ai.droidcommand.remote.RequestCancelled
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * The adapter owns the single private HTTPS exchange. It requests the bearer synchronously,
 * after verifying the actual socket, immediately before the only write. It must stop on null.
 * The supplied measurement must describe that socket on every call, not an earlier probe.
 */
internal interface PcVoiceAuthenticatedExchange : AutoCloseable {
    fun postOnce(
        body: ByteArray,
        authorize: (measure: () -> Pair<PcHostTarget, PcVoicePrivateBinding>?) -> String?,
    ): PcVoiceChatReply?

    /** Idempotent, thread-safe cancellation, including before the connection opens. */
    override fun close()
}

/** Offline boundary for an adapter that cannot expose a pre-open authenticated socket. */
internal class PcVoiceExchangeTurn(
    private val approved: PcVoiceRoute,
    private val current: () -> PcVoiceRoute?,
    // Cold factory: constructs a handle only. All connection activity starts in postOnce.
    private val createExchange: (PcVoiceRoute) -> PcVoiceAuthenticatedExchange?,
    private val readBearer: (PcVoiceRoute) -> String?,
) {
    private enum class Authorization { UNUSED, CHECKING, ISSUED, REFUSED }

    private val used = AtomicBoolean()

    fun complete(reviewedText: String, cancellation: RequestCancellation): String? {
        if (!used.compareAndSet(false, true)) return null
        val binding = approved.binding ?: return null
        if (!approved.eligible || !binding.isWellFormed || !approved.target.address.https) return null
        val body = PcVoiceChatJson.encode(approved.target.model, reviewedText) ?: return null
        fun stillCurrent() = !cancellation.isCancelled && current() == approved
        if (!stillCurrent()) return null
        val expected = approved.target to binding
        val state = AtomicReference(Authorization.UNUSED)
        return try {
            val exchange = createExchange(approved) ?: return null
            exchange.use {
                cancellation.attach(exchange::close)
                try {
                    if (!stillCurrent()) return null
                    val reply = authorizeExchange(exchange, body, expected, state, ::stillCurrent) ?: return null
                    if (state.get() != Authorization.ISSUED || !stillCurrent()) {
                        reply.body.close()
                        return null
                    }
                    readPcVoiceReply(reply)?.takeIf { state.get() == Authorization.ISSUED && stillCurrent() }
                } finally {
                    state.set(Authorization.REFUSED)
                    cancellation.detach()
                }
            }
        } catch (_: IOException) {
            null
        } catch (_: RequestCancelled) {
            null
        }
    }

    private fun authorizeExchange(
        exchange: PcVoiceAuthenticatedExchange,
        body: ByteArray,
        expected: Pair<PcHostTarget, PcVoicePrivateBinding>,
        state: AtomicReference<Authorization>,
        stillCurrent: () -> Boolean,
    ): PcVoiceChatReply? {
        val callerThread = Thread.currentThread()
        return exchange.postOnce(body) authorize@{ measure ->
            if (Thread.currentThread() !== callerThread) {
                state.set(Authorization.REFUSED)
                return@authorize null
            }
            if (!state.compareAndSet(Authorization.UNUSED, Authorization.CHECKING)) {
                state.set(Authorization.REFUSED)
                return@authorize null
            }
            fun matches() =
                state.get() == Authorization.CHECKING &&
                    stillCurrent() &&
                    measure() == expected &&
                    stillCurrent()
            if (matches()) {
                val token = readBearer(approved)?.takeIf { it.isNotBlank() }
                if (token != null && matches() && state.compareAndSet(Authorization.CHECKING, Authorization.ISSUED)) {
                    return@authorize token
                }
            }
            state.set(Authorization.REFUSED)
            null
        }
    }
}

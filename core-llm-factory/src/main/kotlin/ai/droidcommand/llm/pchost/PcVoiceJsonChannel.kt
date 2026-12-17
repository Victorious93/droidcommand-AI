package ai.droidcommand.llm.pchost

import java.io.InputStream
import java.util.concurrent.atomic.AtomicBoolean

/** Port for a future pinned connection. No implementation starts network I/O here. */
internal interface PcVoiceChatExchange : AutoCloseable {
    fun verifiedPeer(): Pair<PcHostTarget, PcVoicePrivateBinding>?

    /** One POST only, on the already authenticated peer. Never follows up or retries. */
    fun postOnce(body: ByteArray, bearer: String): PcVoiceChatReply

    /** Aborts in-flight I/O. Implementations must tolerate concurrent, repeated closes. */
    override fun close()
}

internal data class PcVoiceChatReply(val status: Int, val body: InputStream)

/** Connects the typed turn to the codec, without selecting or opening a transport. */
internal class PcVoiceJsonChannel(private val exchange: PcVoiceChatExchange) : PcVoiceOneShotChannel {
    private val used = AtomicBoolean()

    override fun verifiedPeer() = exchange.verifiedPeer()

    override fun postReviewedText(text: String, bearer: String): String? {
        if (!used.compareAndSet(false, true)) return null
        val target = verifiedPeer()?.first ?: return null
        val payload = PcVoiceChatJson.encode(target.model, text) ?: return null
        val reply = exchange.postOnce(payload, bearer)
        return reply.body.use { body ->
            if (reply.status != 200) return null
            val buffer = ByteArray(PcVoiceChatJson.MAX_REPLY_BYTES + 1)
            var length = 0
            while (length < buffer.size) {
                val count = body.read(buffer, length, buffer.size - length)
                if (count < 0) return PcVoiceChatJson.decode(reply.status, buffer.copyOf(length))
                if (count == 0) return null
                length += count
            }
            null
        }
    }

    override fun close() = exchange.close()
}

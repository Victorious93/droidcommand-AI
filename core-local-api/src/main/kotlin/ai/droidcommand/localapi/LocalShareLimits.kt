package ai.droidcommand.localapi

import java.util.ArrayDeque

/**
 * Caps on the on-phone model server. One completion at a time (the loaded GGUF is not safe to share
 * across threads). A second caller gets HTTP 429 rather than a queue that could hide a stuck request.
 */
data class LocalShareLimits(
    val maxBodyBytes: Int = DEFAULT_MAX_BODY_BYTES,
    val maxCompletionTokens: Int = DEFAULT_MAX_COMPLETION_TOKENS,
    val maxRequestsPerMinute: Int = DEFAULT_MAX_REQUESTS_PER_MINUTE,
    val windowMs: Long = 60_000L,
) {
    companion object {
        const val DEFAULT_MAX_BODY_BYTES = 256 * 1024
        const val DEFAULT_MAX_COMPLETION_TOKENS = 512
        const val DEFAULT_MAX_REQUESTS_PER_MINUTE = 20
    }
}

class LocalShareRateLimiter(
    private val limits: LocalShareLimits = LocalShareLimits(),
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    private val lock = Any()
    private val hits = linkedMapOf<String, ArrayDeque<Long>>()

    fun allow(tokenId: String): Boolean = synchronized(lock) {
        val now = nowMs()
        val windowStart = now - limits.windowMs
        val q = hits.getOrPut(tokenId) { ArrayDeque() }
        while (q.isNotEmpty() && q.peekFirst() < windowStart) q.removeFirst()
        if (q.size >= limits.maxRequestsPerMinute) return false
        q.addLast(now)
        true
    }
}

class LocalShareGate {
    private val lock = Any()
    private var busy = false

    fun tryEnter(): Boolean = synchronized(lock) {
        if (busy) return false
        busy = true
        true
    }

    fun leave() {
        synchronized(lock) { busy = false }
    }
}

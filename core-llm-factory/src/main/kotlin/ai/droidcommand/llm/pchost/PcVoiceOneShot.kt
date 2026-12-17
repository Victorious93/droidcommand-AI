package ai.droidcommand.llm.pchost

import ai.droidcommand.remote.RequestCancellation
import ai.droidcommand.remote.RequestCancelled
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A dedicated chat socket authenticated before reading credentials. The peer measurement must
 * come from this connection, not settings or an earlier probe. A future adapter must enforce
 * the selected endpoint and network itself, and must not redirect, retry, or add tools.
 */
internal interface PcVoiceOneShotChannel : AutoCloseable {
    fun verifiedPeer(): Pair<PcHostTarget, PcVoicePrivateBinding>?

    fun postReviewedText(text: String, bearer: String): String?

    /** Must be idempotent, safe from another thread, and abort blocked socket I/O. */
    override fun close()
}

/**
 * Holds the single outbound attempt for a reviewed foreground turn. The owner supplies a current,
 * unexpired route or null on End, route loss or replacement. No provider is wired to this port.
 */
internal class PcVoiceOneShot(
    private val approvedRoute: PcVoiceRoute,
    private val currentRoute: () -> PcVoiceRoute?,
    private val openWithoutCredentials: (PcVoiceRoute) -> PcVoiceOneShotChannel?,
    private val readBearer: (PcVoiceRoute) -> String?,
) {
    private val used = AtomicBoolean()

    fun complete(reviewedText: String, cancellation: RequestCancellation): String? {
        if (!used.compareAndSet(false, true)) return null
        val binding = approvedRoute.binding ?: return null
        if (!approvedRoute.eligible || !binding.isWellFormed || !approvedRoute.target.address.https) return null
        val text = reviewedText.trim()
        if (text.isEmpty() || text.startsWith('/') || text.length > 4_000) return null
        if (cancellation.isCancelled || currentRoute() != approvedRoute) return null
        val expectedPeer = approvedRoute.target to binding
        return try {
            val channel = openWithoutCredentials(approvedRoute) ?: return null
            channel.use {
                cancellation.attach(channel::close)
                try {
                    fun stillApproved() =
                        !cancellation.isCancelled && currentRoute() == approvedRoute && channel.verifiedPeer() == expectedPeer

                    if (!stillApproved()) return null
                    val bearer = readBearer(approvedRoute)?.takeIf { it.isNotBlank() } ?: return null
                    if (!stillApproved()) return null
                    val response = channel.postReviewedText(text, bearer)
                    response?.takeIf { stillApproved() }
                } finally {
                    cancellation.detach()
                }
            }
        } catch (_: IOException) {
            null
        } catch (_: RequestCancelled) {
            null
        }
    }
}

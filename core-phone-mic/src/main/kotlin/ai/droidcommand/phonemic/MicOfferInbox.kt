package ai.droidcommand.phonemic

import java.util.concurrent.CopyOnWriteArrayList

/**
 * A PC's microphone offer that arrived over fleet messaging, waiting for the phone's owner to review it.
 *
 * It exists so the offer line (which holds a one-time secret) never has to be pasted, and so it never leaves the channel
 * it arrived on: it is held **in memory only** (not in preferences, a database, a log or a backup), is replaced by a newer
 * one, expires with the offer itself, and is consumed by [take] when the owner chooses to use it. Receiving an offer never
 * starts anything: the owner still opens the app, sees which PC it is, and taps "Use". Pure JVM.
 */
class MicOfferInbox(private val nowSeconds: () -> Long = { System.currentTimeMillis() / 1000 }) {
    /** What the owner may see. Deliberately has no secret field. */
    data class Pending(val pcId: String, val deviceId: String, val host: String, val expiresAtS: Long)

    sealed interface Result {
        data object Accepted : Result
        data class Rejected(val reason: String) : Result
    }

    private val lock = Any()
    private var line: String? = null
    private var offer: MicOffer? = null
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    /**
     * Fleet `node_message` hook. Only the coordinator's own message on the reserved topic is accepted: a message relayed
     * from another phone carries that phone's id in [fromDevice] and is ignored, even if it uses the same topic.
     */
    fun onNodeMessage(fromDevice: String, topic: String, offerLine: String?): Result {
        if (topic != TOPIC) return Result.Rejected("not a microphone offer")
        if (fromDevice != COORDINATOR) return Result.Rejected("not from the coordinator")
        val text = offerLine?.trim() ?: return Result.Rejected("no offer in the message")
        if (text.length > MAX_LINE) return Result.Rejected("offer too long")
        val o = MicOffer.parse(text) ?: return Result.Rejected("malformed offer")
        if (o.provider != Provider.DROIDCOMMAND.wire) return Result.Rejected("offer is for a different app")
        if (o.expired(nowSeconds())) return Result.Rejected("offer already expired")
        synchronized(lock) {
            line = text
            offer = o
        }
        listeners.forEach { it() }
        return Result.Accepted
    }

    /** The offer waiting for the owner, or null (an expired one is dropped here). */
    fun pending(): Pending? = synchronized(lock) {
        val o = offer ?: return null
        if (o.expired(nowSeconds())) {
            clearLocked()
            return null
        }
        Pending(o.pcId, o.deviceId, o.host, o.expiresAtS)
    }

    /** Consume the offer line exactly once, for the owner's explicit "Use". Returns null if none or expired. */
    fun take(): String? {
        val out = synchronized(lock) {
            val o = offer
            val l = line
            clearLocked()
            if (o == null || l == null || o.expired(nowSeconds())) null else l
        }
        listeners.forEach { it() }
        return out
    }

    fun dismiss() {
        synchronized(lock) { clearLocked() }
        listeners.forEach { it() }
    }

    fun addListener(l: () -> Unit) {
        listeners.add(l)
    }
    fun removeListener(l: () -> Unit) {
        listeners.remove(l)
    }

    private fun clearLocked() {
        line = null
        offer = null
    }

    companion object {
        const val TOPIC = "victor.mic.offer"
        const val COORDINATOR = "coordinator"
        const val MAX_LINE = 1024
    }
}

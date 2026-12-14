package ai.droidcommand.app.ui.share

import java.security.SecureRandom

/** Volatile handoff protocol only. All calls must be serialized by the Android main thread. */
internal object SharedTextReceiveLease {
    const val RECEIVE_MILLIS = 45_000L
    const val PREVIEW_MILLIS = 25_000L
    const val MAX_TEXT_CHARS = 4_096

    private val random = SecureRandom()
    private val noncePattern = Regex("[0-9a-f]{32}")

    private fun nonce(): String {
        val bytes = ByteArray(16).also(random::nextBytes)
        val hex = "0123456789abcdef"
        return buildString(32) {
            for (byte in bytes) {
                append(hex[(byte.toInt() ushr 4) and 15])
                append(hex[byte.toInt() and 15])
            }
        }
    }

    private fun live(now: Long, deadline: Long, duration: Long): Boolean =
        now >= 0 && deadline > now && deadline - now <= duration

    private fun eligible(text: String): Boolean = text.length in 1..MAX_TEXT_CHARS && text.isNotBlank() && '\u0000' !in text

    class Request(val previewNonce: String, val expiresAt: Long)

    class Grant(val previewNonce: String, val challenge: String, val expiresAt: Long)

    // Not data classes: their incidental string representations must not contain shared content.
    class Offer(val grant: Grant, val text: String)

    class Receipt internal constructor(val text: String)

    /** Construct only when the owner explicitly chooses to offer the exact text shown in preview. */
    class Preview(private val clock: () -> Long) {
        private val previewNonce = nonce()
        private val expiresAt = clock() + PREVIEW_MILLIS
        private var closed = false

        fun request(): Request? = Request(previewNonce, expiresAt).takeIf { !closed && live(clock(), expiresAt, PREVIEW_MILLIS) }

        fun offer(grant: Grant, text: String): Offer? {
            val now = clock()
            if (closed || !live(now, expiresAt, PREVIEW_MILLIS) || !eligible(text)) return null
            if (grant.previewNonce != previewNonce || !noncePattern.matches(grant.challenge)) return null
            if (grant.expiresAt > expiresAt || !live(now, grant.expiresAt, PREVIEW_MILLIS)) return null
            closed = true
            return Offer(grant, text)
        }

        fun close() {
            closed = true
        }
    }

    /** Owned by the existing main Activity instance, never an Application singleton or saved state. */
    class Main(private val clock: () -> Long) {
        private var deadline: Long? = null
        private var grant: Grant? = null
        private var receipt: Receipt? = null
        private var receiptDeadline: Long? = null

        fun arm(foreground: Boolean): Boolean {
            if (!foreground) return false
            clear()
            deadline = clock() + RECEIVE_MILLIS
            return true
        }

        fun challenge(request: Request): Grant? {
            val now = clock()
            val limit = deadline ?: return null
            if (!live(now, limit, RECEIVE_MILLIS)) {
                clear()
                return null
            }
            if (!noncePattern.matches(request.previewNonce) || !live(now, request.expiresAt, PREVIEW_MILLIS)) return null
            if (grant != null) return null
            return Grant(request.previewNonce, nonce(), minOf(limit, request.expiresAt)).also { grant = it }
        }

        /** A broadcast can stage data only. It cannot return a receipt or invoke anything. */
        fun stage(offer: Offer): Boolean {
            val expected = grant ?: return false
            val now = clock()
            if (!live(now, expected.expiresAt, PREVIEW_MILLIS)) {
                clear()
                return false
            }
            if (
                offer.grant.previewNonce != expected.previewNonce || offer.grant.challenge != expected.challenge ||
                offer.grant.expiresAt != expected.expiresAt || !eligible(offer.text)
            ) {
                return false
            }
            deadline = null
            grant = null
            receipt = Receipt(offer.text)
            receiptDeadline = expected.expiresAt
            return true
        }

        fun pending(foreground: Boolean): Receipt? {
            val limit = receiptDeadline ?: return null
            if (!live(clock(), limit, PREVIEW_MILLIS)) {
                clear()
                return null
            }
            return if (foreground) receipt else null
        }

        /** Call only from a separate owner confirmation for the exact currently displayed receipt. */
        fun consume(confirmedReceipt: Receipt, foreground: Boolean): String? {
            val shown = pending(foreground)
            if (shown !== confirmedReceipt) return null
            clear()
            return shown.text
        }

        fun clear() {
            deadline = null
            grant = null
            receipt = null
            receiptDeadline = null
        }
    }
}

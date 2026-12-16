package ai.droidcommand.screen.supervised

/**
 * Recordings must never keep typed passwords, OTPs, or card numbers, and must
 * never keep text typed while a password field is on screen.
 */
object SecretRedaction {
    private val TOKEN = Regex(
        """(?i)\b(?:password|passwd|passphrase|otp|api[_-]?key|secret|token|cvv|cvc)\s*[=:]\s*\S{4,}""",
    )

    fun mustOmit(text: String, observation: ScreenObservation): Boolean {
        if (observation.elements.any { it.password }) return true
        return mustOmitText(text)
    }

    fun mustOmitText(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        if (HandBackDetector.looksLikeSecret(trimmed)) return true
        if (looksLikeOtp(trimmed)) return true
        if (TOKEN.containsMatchIn(trimmed)) return true
        return false
    }

    fun looksLikeOtp(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        if (!trimmed.all { it.isDigit() }) return false
        return trimmed.length in 4..8
    }
}

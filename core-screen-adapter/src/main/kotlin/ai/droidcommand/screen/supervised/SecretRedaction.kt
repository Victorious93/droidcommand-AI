package ai.droidcommand.screen.supervised

/**
 * Always-on protection for screen snapshots, typed secrets, and screenshot files.
 *
 * Recordings must never keep typed passwords, OTPs, or card numbers, and must
 * never keep text typed while a password field is on screen.
 *
 * Model prompts and logs use [redactText] / [protectObservation]: secret shapes
 * are stripped, and an unsafe screenshot is omitted with a plain-English notice
 * rather than sent or stored. This is not a user switch.
 */
object SecretRedaction {
    const val MASK = "[redacted]"

    const val SCREENSHOT_OMITTED_NOTICE =
        "The screenshot was omitted for privacy because this screen has a password field, a sign-in code, or payment details."

    private val SECRET_KEY = Regex(
        "(?i)^(pass(word|wd|phrase)?|secret|token|api[_-]?key|apikey|authorization|bearer|credential|private[_-]?key|cookie|session|otp|pin|cvv|cvc|iban|routing|account)$",
    )

    private val TOKEN = Regex(
        """(?i)\b(?:password|passwd|passphrase|otp|api[_-]?key|secret|token|cvv|cvc)\s*[=:]\s*\S{4,}""",
    )

    private val SHAPES = listOf(
        Regex("(?i)bearer\\s+[A-Za-z0-9._~+/=-]{16,}"),
        Regex("sk-[A-Za-z0-9_-]{16,}"),
        Regex("gh[pousr]_[A-Za-z0-9]{20,}"),
        Regex("xox[abprs]-[A-Za-z0-9-]{10,}"),
        Regex("AKIA[0-9A-Z]{16}"),
        Regex("AIza[0-9A-Za-z_-]{30,}"),
        Regex("\\beyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}"),
        Regex("-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*?(-----END [A-Z ]*PRIVATE KEY-----|$)"),
        Regex("(?i)\\b(pass(word|wd)?|secret|token|api[_-]?key|authorization)\\b\\s*[=:]\\s*\\S+"),
        Regex("(?i)\\b(otp|2fa|one[\\s-]?time (?:pass)?code|verification code|auth(?:entication)? code)\\b[^0-9]{0,24}\\d{4,8}\\b"),
        Regex("(?i)\\b(cvv|cvc|cvc2|cid|security code)\\b\\s*[=:]?\\s*\\d{3,4}\\b"),
        Regex("(?i)\\b(routing(?:\\s*(?:number|no\\.?))?|aba|sort code)\\b\\s*[=:]?\\s*\\d{6,9}\\b"),
        Regex("(?i)\\b(account(?:\\s*(?:number|no\\.?))?|iban)\\b\\s*[=:]\\s*[A-Za-z0-9]{6,}\\b"),
    )

    private val CARD = Regex("""(?<!\d)(?:\d[ \-]?){12,18}\d(?!\d)""")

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

    /** True when a screenshot of [observation] must not be sent, stored, or shown. */
    fun mustOmitScreenshot(observation: ScreenObservation): Boolean {
        if (HandBackDetector.isSensitiveForModel(observation)) return true
        val blob = observation.elements.joinToString("\n") { "${it.text}\n${it.contentDescription}\n${it.resourceId}" }
        return mustOmitText(blob) || containsSensitiveShape(blob)
    }

    /**
     * Drops an unsafe screenshot and attaches [SCREENSHOT_OMITTED_NOTICE].
     * Element labels used for matching are left unchanged; [labelledForModel] redacts them separately.
     */
    fun protectObservation(observation: ScreenObservation): ScreenObservation {
        if (!mustOmitScreenshot(observation)) return observation
        return observation.copy(screenshotPath = null, screenshotOmittedNotice = SCREENSHOT_OMITTED_NOTICE)
    }

    fun protectPrompt(text: String): String = redactText(text)

    fun protectPayload(input: Map<String, String>): Map<String, String> =
        input.mapValues { (key, value) ->
            if (SECRET_KEY.containsMatchIn(key)) MASK else redactText(value)
        }

    fun redactText(text: String): String {
        var s = text
        for (shape in SHAPES) s = shape.replace(s, MASK)
        s = CARD.replace(s) { match ->
            val digits = match.value.filter { it.isDigit() }
            if (digits.length in 13..19) MASK else match.value
        }
        return s
    }

    fun containsSensitiveShape(text: String): Boolean = redactText(text) != text
}

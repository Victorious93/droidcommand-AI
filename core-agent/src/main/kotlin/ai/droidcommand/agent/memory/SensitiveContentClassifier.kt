package ai.droidcommand.agent.memory

/**
 * Heuristic, pattern-based sensitivity check (Part 1 §2 / Part 4 §19: credentials must never reach
 * ordinary memory records). It is a best-effort filter, not a guarantee: a secret in an unrecognised
 * format passes, and the personal-data patterns can over-match (a long digit run may look like a
 * phone number). Findings name the *kind* of match and never echo the matched text.
 *
 * [redactSecrets] / [protectPayload] are also the always-on scrub used before a prompt, tool payload,
 * or audit line is stored or sent to a model. They do not need a user switch.
 */
object SensitiveContentClassifier {
    const val MASK = "[redacted]"

    data class Classification(val sensitivity: Sensitivity, val reasons: List<String>)

    private class Pattern(val kind: String, val regex: Regex)

    private val secretKey = Regex(
        "(?i)^(pass(word|wd|phrase)?|secret|token|api[_-]?key|apikey|authorization|bearer|credential|private[_-]?key|cookie|session|otp|pin|cvv|cvc|iban|routing|account)$",
    )

    private val secretPatterns = listOf(
        Pattern("private key block", Regex("-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*?(-----END [A-Z ]*PRIVATE KEY-----|$)")),
        Pattern("provider API key (sk-)", Regex("\\bsk-[A-Za-z0-9_\\-]{16,}")),
        Pattern("provider API key (gsk_)", Regex("\\bgsk_[A-Za-z0-9]{20,}")),
        Pattern("GitHub token", Regex("\\bgh[pousr]_[A-Za-z0-9]{20,}")),
        Pattern("AWS access key id", Regex("\\bAKIA[0-9A-Z]{16}\\b")),
        Pattern("Google API key", Regex("\\bAIza[0-9A-Za-z_\\-]{30,}")),
        Pattern("Slack token", Regex("\\bxox[abprs]-[A-Za-z0-9-]{10,}")),
        Pattern("JWT", Regex("\\beyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}")),
        Pattern("bearer token", Regex("(?i)\\bbearer\\s+[A-Za-z0-9._~+/=-]{16,}")),
        Pattern(
            "credential assignment",
            Regex("(?i)\\b(password|passwd|pwd|passphrase|secret|api[_-]?key|access[_-]?token|auth[_-]?token|token|authorization)\\b\\s*[:=]\\s*\\S{4,}"),
        ),
        Pattern(
            "otp assignment",
            Regex("(?i)\\b(otp|2fa|one[\\s-]?time (?:pass)?code|verification code|auth(?:entication)? code)\\b[^0-9]{0,24}\\d{4,8}\\b"),
        ),
        Pattern("card number", Regex("(?<!\\d)(?:\\d[ \\-]?){12,18}\\d(?!\\d)")),
        Pattern("cvv", Regex("(?i)\\b(cvv|cvc|cvc2|cid|security code)\\b\\s*[=:]?\\s*\\d{3,4}\\b")),
        Pattern(
            "bank routing",
            Regex("(?i)\\b(routing(?:\\s*(?:number|no\\.?))?|aba|sort code)\\b\\s*[=:]?\\s*\\d{6,9}\\b"),
        ),
        Pattern(
            "bank account",
            Regex("(?i)\\b(account(?:\\s*(?:number|no\\.?))?|iban)\\b\\s*[=:]\\s*[A-Za-z0-9]{6,}\\b"),
        ),
    )

    private val personalPatterns = listOf(
        Pattern("email address", Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+\\.[A-Za-z0-9.-]+")),
        Pattern("phone-number-like digits", Regex("(?<![\\w.])\\+?\\d[\\d\\s().-]{8,}\\d(?![\\w.])")),
        Pattern("SSN-like number", Regex("\\b\\d{3}-\\d{2}-\\d{4}\\b")),
    )

    fun classify(text: String): Classification {
        val secrets = secretPatterns.filter { it.regex.containsMatchIn(text) }.map { it.kind }.filter { kind ->
            kind != "card number" || looksLikeCard(text)
        }
        if (secrets.isNotEmpty()) return Classification(Sensitivity.SECRET, secrets)
        val personal = personalPatterns.filter { it.regex.containsMatchIn(text) }.map { it.kind }
        if (personal.isNotEmpty()) return Classification(Sensitivity.PERSONAL, personal)
        return Classification(Sensitivity.NORMAL, emptyList())
    }

    /**
     * [text] with every secret match replaced by [MASK]. Personal data is left alone.
     * Card-like digit runs are only masked when they are 13–19 digits (spaces and dashes allowed).
     */
    fun redactSecrets(text: String): String {
        var s = text
        for (p in secretPatterns) {
            s = if (p.kind == "card number") redactCards(s) else p.regex.replace(s, MASK)
        }
        return s
    }

    /** Values under secret-looking keys are fully masked; other values have secret shapes stripped. */
    fun protectPayload(input: Map<String, String>): Map<String, String> =
        input.mapValues { (key, value) ->
            if (secretKey.containsMatchIn(key)) MASK else redactSecrets(value)
        }

    fun isSecretKey(key: String): Boolean = secretKey.containsMatchIn(key)

    private fun redactCards(text: String): String =
        secretPatterns.first { it.kind == "card number" }.regex.replace(text) { match ->
            val digits = match.value.filter { it.isDigit() }
            if (digits.length in 13..19) MASK else match.value
        }

    private fun looksLikeCard(text: String): Boolean {
        val match = secretPatterns.first { it.kind == "card number" }.regex.find(text) ?: return false
        val digits = match.value.filter { it.isDigit() }
        return digits.length in 13..19
    }
}

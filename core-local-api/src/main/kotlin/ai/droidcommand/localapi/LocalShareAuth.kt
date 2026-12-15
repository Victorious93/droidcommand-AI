package ai.droidcommand.localapi

object LocalShareAuth {
    fun bearerFrom(authorization: String?): String? {
        if (authorization.isNullOrBlank()) return null
        val value = authorization.trim()
        if (!value.startsWith("Bearer ", ignoreCase = true)) return null
        val token = value.substring(7).trim()
        return token.takeIf { it.isNotEmpty() }
    }
}

object LocalShareLog {
    /**
     * Strips bearer tokens and `dca_` secrets from a string that might be logged. Prompt text is
     * never passed in by the server; this is a second belt if a caller slips.
     */
    fun redact(text: String): String {
        var out = text
        out = BEARER.replace(out, "Bearer [redacted]")
        out = TOKEN.replace(out, "dca_[redacted]")
        return out
    }

    private val BEARER = Regex("Bearer\\s+\\S+", RegexOption.IGNORE_CASE)
    private val TOKEN = Regex("dca_[0-9a-fA-F]{16,}")
}

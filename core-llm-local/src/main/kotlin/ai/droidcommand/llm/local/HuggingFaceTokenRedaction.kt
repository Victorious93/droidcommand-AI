package ai.droidcommand.llm.local

/**
 * Keeps a Hugging Face token out of logs, error text, and settings backups.
 * The token itself lives only in the encrypted secrets vault.
 */
object HuggingFaceTokenRedaction {
    const val SECRET_ID = HuggingFaceGgufClient.SECRET_ID
    const val PLACEHOLDER = "[huggingface-token]"
    private const val HEADER = "authorization"
    private val HF_TOKEN = Regex("""hf_[A-Za-z0-9]+""")
    private val BEARER = Regex("""(?i)bearer\s+[A-Za-z0-9._\-]+""")

    fun redact(text: String, token: String? = null): String {
        var out = text
        val trimmed = token?.trim().orEmpty()
        if (trimmed.isNotEmpty()) {
            out = out.replace(trimmed, PLACEHOLDER)
        }
        out = HF_TOKEN.replace(out, PLACEHOLDER)
        out = BEARER.replace(out, "Bearer $PLACEHOLDER")
        return out
    }

    fun redactHeaders(headers: Map<String, String>, token: String? = null): Map<String, String> =
        headers.mapValues { (key, value) ->
            if (key.equals(HEADER, ignoreCase = true)) "Bearer $PLACEHOLDER" else redact(value, token)
        }

    fun backupMentionsToken(encoded: String): Boolean {
        val folded = encoded.lowercase()
        return folded.contains(SECRET_ID) ||
            folded.contains("hf_") ||
            folded.contains("huggingface.hub") ||
            folded.contains("huggingfacetoken")
    }
}

package ai.droidcommand.app.ui.share

/** A preview accepts text only, never active links, commands, or attachment data. */
internal object SharedTextPolicy {
    private const val MAX_LENGTH = 8192

    fun allows(action: String?, type: String?, hasAttachments: Boolean): Boolean =
        action == "android.intent.action.SEND" && type == "text/plain" && !hasAttachments

    fun preview(text: CharSequence?, copiedText: CharSequence? = null): String? {
        if (text !is String || text.length !in 1..MAX_LENGTH || text.isBlank()) return null
        if (copiedText != null && (copiedText !is String || copiedText != text)) return null
        var i = 0
        while (i < text.length) {
            val char = text[i++]
            when {
                char.isHighSurrogate() -> if (i >= text.length || !text[i++].isLowSurrogate()) return null
                char.isLowSurrogate() || char in '\u202A'..'\u202E' -> return null
                char.isISOControl() && char !in "\n\r\t" -> return null
            }
        }
        return text
    }
}

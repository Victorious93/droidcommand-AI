package ai.droidcommand.assistants

/**
 * Named colours copied from the app's fleet neon accents (`:app` Color.kt /
 * `FleetThemeDefaults`). These are labels the owner picks for an assistant
 * chip. They are not a live theme overlay and they do not read FleetCatalog.
 */
enum class AssistantAccent(val hex: String, val label: String) {
    CYAN("#FF4FD1F5", "Cyan"),
    MAGENTA("#FFFF2BD6", "Magenta"),
    BLUE("#FF5AA9FF", "Blue"),
    INDIGO("#FF5B6CFF", "Indigo"),
    TEAL("#FF2ED3C6", "Teal"),
    PURPLE("#FFB39DFF", "Purple"),
    ORANGE("#FFFFB074", "Orange"),
    GREEN("#FF5EE09A", "Green"),
    ;

    companion object {
        fun fromWire(raw: String?): AssistantAccent {
            if (raw.isNullOrBlank()) return BLUE
            val key = raw.trim().uppercase()
            return entries.firstOrNull { it.name == key } ?: BLUE
        }
    }
}

/** Simple named icons the Chat chip can draw. Unknown names fall back to chat. */
enum class AssistantGlyph(val label: String) {
    CHAT("Chat"),
    CODE("Code"),
    SCHOOL("School"),
    BRUSH("Brush"),
    SCIENCE("Science"),
    PSYCHOLOGY("Mind"),
    BOLT("Bolt"),
    STAR("Star"),
    ;

    companion object {
        fun fromWire(raw: String?): AssistantGlyph {
            if (raw.isNullOrBlank()) return CHAT
            val key = raw.trim().uppercase()
            return entries.firstOrNull { it.name == key } ?: CHAT
        }
    }
}

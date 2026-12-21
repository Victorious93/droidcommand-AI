package ai.droidcommand.generatedui

/**
 * How a card becomes Victorious's next chat message. The return value is always ordinary
 * text (or null to do nothing). Callers must send it through the normal chat path
 * and must not treat it as a tool call, approval, URL, or UI action.
 */
object AnswerCardDispatch {
    fun present(text: String, enabled: Boolean): AnswerCardPresentation {
        if (!enabled) return AnswerCardPresentation.Plain(text)
        return when (val parsed = AnswerCardParser.parseMessage(text)) {
            is AnswerCardParse.Found -> AnswerCardPresentation.Card(parsed.surroundingText, parsed.card)
            is AnswerCardParse.Absent, is AnswerCardParse.Rejected -> AnswerCardPresentation.Plain(text)
        }
    }

    /**
     * Final gate before Chat sends a card answer. Off, blank, slash-command-shaped,
     * or oversized text is dropped, so a tap cannot switch providers or run a command.
     */
    fun chatReply(enabled: Boolean, text: String): String? {
        if (!enabled) return null
        val trimmed = text.trim()
        if (trimmed.isEmpty() || trimmed.length > AnswerCardLimits.MAX_REPLY_CHARS) return null
        if (trimmed.startsWith("/")) return null
        if (trimmed.any { it.isISOControl() && it != '\n' }) return null
        return trimmed
    }

    fun choice(card: AnswerCard.Choice, optionId: String): String? =
        card.options.find { it.id == optionId }?.label

    fun yesNo(yes: Boolean): String = if (yes) "Yes" else "No"

    fun form(card: AnswerCard.Form, values: Map<String, String>): String? {
        val lines = ArrayList<String>(card.fields.size)
        for (field in card.fields) {
            val value = values[field.id]?.trim().orEmpty()
            if (value.isEmpty() || value.length > AnswerCardLimits.MAX_FIELD_VALUE_CHARS) return null
            if (value.startsWith("/")) return null
            if (value.any { it.isISOControl() && it != '\n' }) return null
            lines += "${field.label}: $value"
        }
        return lines.joinToString("\n")
    }
}

sealed class AnswerCardPresentation {
    data class Plain(val text: String) : AnswerCardPresentation()

    data class Card(
        val surroundingText: String,
        val card: AnswerCard,
    ) : AnswerCardPresentation()
}

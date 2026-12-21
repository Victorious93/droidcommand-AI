package ai.droidcommand.generatedui

/**
 * Instructions for the model about answer cards. Callers must add this only when the
 * generated-UI switch is on. When the switch is off, do not mention cards at all.
 */
object AnswerCardPrompt {
    val SYSTEM: String = """
When you need Victorious to pick among a few options, answer yes or no, or fill a tiny form, you may include exactly one fenced block whose language is answer-card, containing one JSON object and nothing else.

Allowed shapes (unknown keys are rejected and the card is shown as plain text):
- {"type":"choice","prompt":"Which color?","options":[{"id":"blue","label":"Blue"},{"id":"red","label":"Red"}]}
- {"type":"yesno","prompt":"Does this look right?"}
- {"type":"form","prompt":"Your details","fields":[{"id":"name","label":"Name","hint":"optional extra"}]}

Rules: at most one card; at most ${AnswerCardLimits.MAX_OPTIONS} options or ${AnswerCardLimits.MAX_FIELDS} fields; short labels; ids start with a letter then letters, digits or underscore. A tap or Submit sends Victorious's answer as his next chat message and nothing else. A card cannot run a tool, approve anything, open a link, copy, change settings, or tap the phone. Do not use a card to approve a communications send, a voice preview, or any other confirmation that has its own screen. If the question is not a simple choice, write ordinary text.
    """.trimIndent()

    fun appendTo(existing: String?, enabled: Boolean): String? {
        val base = existing?.trim()?.takeIf { it.isNotEmpty() }
        if (!enabled) return base
        return listOfNotNull(base, SYSTEM).joinToString("\n\n")
    }
}

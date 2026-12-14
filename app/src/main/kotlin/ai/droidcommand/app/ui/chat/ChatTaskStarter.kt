package ai.droidcommand.app.ui.chat

/** Original draft-only prompts. Selecting one never routes, sends or reads anything. */
internal enum class ChatTaskStarter(val label: String, val prompt: String) {
    SUMMARIZE("Summarize text", "Summarize the text below in three bullets. Flag anything unclear instead of guessing:"),
    DRAFT("Draft a reply", "Draft a reply to the message below. Suggest wording only; don't send anything:"),
    COMPARE("Compare options", "Compare the options below against my priorities. Explain the main tradeoff:"),
    NOTES("Organize notes", "Turn the notes below into decisions, open questions, and next steps. Don't invent missing details:"),
}

internal fun fillBlankChatDraft(current: String, starter: ChatTaskStarter): String =
    if (current.isBlank()) starter.prompt else current

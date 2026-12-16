package ai.droidcommand.assistants

/**
 * A named Chat assistant the owner can switch to. Instructions become
 * system text. Tools and skills can only narrow what the app already
 * permits. An assistant never turns on a Settings switch, never approves
 * a tool, and never skips a confirm.
 *
 * [DefaultAssistants.ID] is the built-in default: empty instructions, no
 * extra tool or skill restriction, and [AssistantModelChoice.CURRENT].
 * That matches today's Chat behaviour.
 */
data class CustomAssistant(
    val id: String,
    val name: String,
    val instructions: String = "",
    val glyph: AssistantGlyph = AssistantGlyph.CHAT,
    val accent: AssistantAccent = AssistantAccent.BLUE,
    val model: AssistantModelChoice = AssistantModelChoice.CURRENT,
    val temperature: Double? = null,
    val maxOutputTokens: Int? = null,
    /**
     * Tools this assistant may *offer*. Null means "do not change Chat's
     * current tool access" (the default assistant). An empty set means
     * chat-only. Non-empty is intersected with the app's real allow-list.
     */
    val allowedTools: Set<String>? = null,
    /** Skill file names this assistant may inject. Null = today's "all currently on" behaviour. */
    val allowedSkills: Set<String>? = null,
    /**
     * Names shown after an import so the owner can tick them again.
     * Never treated as a grant.
     */
    val declaredTools: List<String> = emptyList(),
    val declaredSkills: List<String> = emptyList(),
    val enabled: Boolean = true,
    val builtIn: Boolean = false,
) {
    fun isDefault(): Boolean = id == DefaultAssistants.ID
}

object DefaultAssistants {
    const val ID = "default"
    const val NAME = "Default"

    fun builtIn(): CustomAssistant = CustomAssistant(
        id = ID,
        name = NAME,
        instructions = "",
        glyph = AssistantGlyph.CHAT,
        accent = AssistantAccent.BLUE,
        model = AssistantModelChoice.CURRENT,
        temperature = null,
        maxOutputTokens = null,
        allowedTools = null,
        allowedSkills = null,
        enabled = true,
        builtIn = true,
    )

    /** True when this assistant adds nothing on top of today's Chat path. */
    fun matchesCurrentChat(assistant: CustomAssistant): Boolean =
        assistant.isDefault() &&
            assistant.instructions.isBlank() &&
            assistant.model == AssistantModelChoice.CURRENT &&
            assistant.temperature == null &&
            assistant.maxOutputTokens == null &&
            assistant.allowedTools == null &&
            assistant.allowedSkills == null &&
            assistant.enabled &&
            assistant.builtIn
}

object AssistantLimits {
    const val MAX_NAME = 60
    const val MAX_INSTRUCTIONS = 8_000
    const val MIN_TEMPERATURE = 0.0
    const val MAX_TEMPERATURE = 2.0
    const val MIN_OUTPUT_TOKENS = 16
    const val MAX_OUTPUT_TOKENS = 8_192

    fun validate(name: String, instructions: String, temperature: Double?, maxOutputTokens: Int?): String? = when {
        name.isBlank() -> "Give the assistant a name."
        name.length > MAX_NAME -> "Keep the name under $MAX_NAME characters."
        instructions.length > MAX_INSTRUCTIONS -> "Keep the instructions under $MAX_INSTRUCTIONS characters."
        temperature != null && (temperature < MIN_TEMPERATURE || temperature > MAX_TEMPERATURE) ->
            "Temperature must be between $MIN_TEMPERATURE and $MAX_TEMPERATURE."
        maxOutputTokens != null && (maxOutputTokens < MIN_OUTPUT_TOKENS || maxOutputTokens > MAX_OUTPUT_TOKENS) ->
            "Length must be between $MIN_OUTPUT_TOKENS and $MAX_OUTPUT_TOKENS tokens."
        else -> null
    }
}

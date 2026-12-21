package ai.droidcommand.generatedui

/**
 * A small question the model may show in Chat when the generated-UI switch is on.
 * The only thing a card can do is produce ordinary chat text for Victorious's next message.
 *
 * Inspired by Kai's interactive UI (https://github.com/SimonSchubert/Kai, Apache-2.0): ideas only;
 * schema, parser and renderer are original to this repo.
 */
sealed class AnswerCard {
    abstract val prompt: String

    data class Choice(
        override val prompt: String,
        val options: List<AnswerOption>,
    ) : AnswerCard()

    data class YesNo(
        override val prompt: String,
    ) : AnswerCard()

    data class Form(
        override val prompt: String,
        val fields: List<AnswerField>,
    ) : AnswerCard()
}

data class AnswerOption(
    val id: String,
    val label: String,
)

data class AnswerField(
    val id: String,
    val label: String,
    val hint: String? = null,
)

object AnswerCardLimits {
    const val FENCE_LANGUAGE = "answer-card"
    const val MAX_JSON_CHARS = 2048
    const val MAX_PROMPT_CHARS = 200
    const val MAX_LABEL_CHARS = 40
    const val MAX_HINT_CHARS = 80
    const val MAX_ID_CHARS = 32
    const val MAX_OPTIONS = 6
    const val MAX_FIELDS = 3
    const val MAX_FIELD_VALUE_CHARS = 200
    const val MAX_REPLY_CHARS = 600
    const val MAX_FENCES = 1

    val ID_PATTERN = Regex("^[A-Za-z][A-Za-z0-9_]{0,31}$")
}

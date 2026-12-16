package ai.droidcommand.benchmark

import ai.droidcommand.screen.supervised.ScreenObservation

/** What proposes the next step: a model, or the scripted [OraclePlanner]. Returns the model's raw reply text. */
fun interface StepModel {
    fun next(prompt: String, observation: ScreenObservation): String
}

/**
 * Plays a task's [OracleStep] script through the same JSON a model would send, so a CI run with no model proves the
 * harness, the planner parser and the screen backend end to end. Its score measures the harness, not an AI.
 */
class OraclePlanner(private val script: List<OracleStep>) : StepModel {
    private var index = 0

    override fun next(prompt: String, observation: ScreenObservation): String {
        val step = script.getOrNull(index++) ?: OracleStep.Done
        return when (step) {
            is OracleStep.OpenApp -> json("open_app", "package" to step.packageName)
            is OracleStep.Tap -> {
                val element = observation.elements.firstOrNull { it.displayLabel().equals(step.label, ignoreCase = true) }
                    ?: observation.elements.firstOrNull {
                        it.text.equals(step.label, ignoreCase = true) || it.contentDescription.equals(step.label, ignoreCase = true)
                    }
                if (element == null) {
                    json("hand_back", reason = "Oracle could not find '${step.label}' on screen")
                } else {
                    """{"action":"tap","element":${element.id},"reason":${quote("oracle tap ${step.label}")}}"""
                }
            }
            is OracleStep.Type -> json("type", "text" to step.text)
            OracleStep.Back -> json("back")
            OracleStep.Home -> json("home")
            OracleStep.Done -> json("done")
        }
    }

    private fun json(action: String, vararg fields: Pair<String, String>, reason: String = "oracle step"): String = buildString {
        append("{\"action\":").append(quote(action))
        fields.forEach { (k, v) -> append(',').append(quote(k)).append(':').append(quote(v)) }
        append(",\"reason\":").append(quote(reason)).append('}')
    }

    companion object {
        fun quote(value: String): String = buildString {
            append('"')
            value.forEach { c ->
                when (c) {
                    '"' -> append("\\\"")
                    '\\' -> append("\\\\")
                    '\n' -> append("\\n")
                    else -> if (c < ' ') append(' ') else append(c)
                }
            }
            append('"')
        }
    }
}

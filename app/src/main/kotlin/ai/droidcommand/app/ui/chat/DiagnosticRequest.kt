package ai.droidcommand.app.ui.chat

import ai.droidcommand.agent.Message
import ai.droidcommand.agent.Role
import ai.droidcommand.llm.LlmRequest

// Rebuild observations from a closed vocabulary. Discard suggestions, date and any extra prose.
private val categories = linkedMapOf(
    "Battery" to listOf("20% or less, not charging", "20% or less, charging", "Above 20%"),
    "Thermal stress" to listOf("Severe or higher", "Light or moderate", "No thermal stress reported"),
    "System RAM" to listOf("Android reports low memory", "No low-memory flag"),
    "App storage volume" to listOf("Less than 1 GiB available", "At least 1 GiB available"),
    "SELinux" to listOf("Enforcing", "Permissive", "Disabled"),
)

internal fun diagnosticObservations(report: String): String? {
    if (report.length !in 1..2048) return null
    val lines = report.trim().lines()
    if (lines.first() != "VictorRoot · System health" ||
        lines.last() != "Snapshot only. Unavailable readings cannot be assessed.") return null
    val observations = lines.drop(1).dropLast(1).filterNot {
        it.startsWith("Scan time (UTC) ") || it.startsWith("  ")
    }
    if (observations.size != categories.size) return null
    val clean = categories.entries.mapIndexed { index, (label, allowed) ->
        val value = (allowed + "Unavailable").singleOrNull { observations[index] == "$label · $it" }
            ?: return null
        "$label · $value"
    }
    return clean.joinToString("\n")
}

internal fun diagnosticHandoff(report: String): String? {
    val observations = diagnosticObservations(report) ?: return null
    return "VictorRoot · System health\n$observations\nSnapshot only. Unavailable readings cannot be assessed."
}

internal fun diagnosticRequest(report: String): LlmRequest? {
    val observations = diagnosticObservations(report) ?: return null
    return LlmRequest(
        systemPrompt = "Explain this user-provided Android snapshot in plain language. State uncertainties. " +
            "Do not assume unavailable readings are healthy. Suggest only non-destructive observations. " +
            "Do not give commands, propose system changes or claim to have inspected the phone.",
        messages = listOf(Message(Role.USER, observations)),
        tools = emptyList(),
        temperature = 0.2,
        maxOutputTokens = 384,
    )
}

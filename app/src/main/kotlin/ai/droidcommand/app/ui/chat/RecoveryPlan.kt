package ai.droidcommand.app.ui.chat

import ai.droidcommand.agent.Message
import ai.droidcommand.agent.Role
import ai.droidcommand.llm.LlmRequest

internal data class RecoveryStep(
    val id: String,
    val evidence: String,
    val action: String,
    val impact: String,
    val recovery: String,
    val verify: String,
)

internal fun recoveryOptions(report: String): List<RecoveryStep> {
    val readings = diagnosticObservations(report)?.lines() ?: return emptyList()
    val options = mutableListOf<RecoveryStep>()
    for (line in readings) {
        when (line) {
            "Thermal stress · Severe or higher" -> return listOf(
                RecoveryStep(
                    "COOL",
                    line,
                    "Pause demanding work using the app’s own pause control.",
                    "An active job may take longer. Save progress before pausing.",
                    "Leave the job paused until thermal stress drops. Resume one task at a time.",
                    "Rescan in VictorRoot before resuming. If stress stays severe, keep the job paused.",
                ),
            )
            "Thermal stress · Light or moderate" -> options += RecoveryStep(
                "MONITOR",
                line,
                "Defer starting another intensive job and compare a second scan.",
                "New work will start later.",
                "Resume the queue one job at a time once readings settle.",
                "Check thermal stress again after each restart. Pause if it rises.",
            )
            "Battery · 20% or less, not charging", "Battery · 20% or less, charging" -> options += RecoveryStep(
                "POWER",
                line,
                "Save progress and postpone long jobs until the battery recovers.",
                "Scheduled work may be delayed.",
                "Resume from the saved checkpoint when power is stable.",
                "Confirm the next scan shows battery above 20% before restarting.",
            )
            "System RAM · Android reports low memory" -> options += RecoveryStep(
                "MEMORY",
                line,
                "Save open work and close one unused foreground app normally.",
                "Unsaved edits could be lost. Leave active transfers alone.",
                "Reopen the app and restore the saved session if needed.",
                "Rescan and check whether Android still reports low memory.",
            )
            "App storage volume · Less than 1 GiB available" -> options += RecoveryStep(
                "SPACE",
                line,
                "Pause new downloads and inspect large files in Android storage settings.",
                "Downloads will wait. This review requires no file deletion.",
                "Resume pending downloads after checking available space.",
                "Rescan and compare available space with the full download size.",
            )
            "SELinux · Permissive", "SELinux · Disabled" -> options += RecoveryStep(
                "POLICY",
                line,
                "Compare the reported mode with the documentation for this exact ROM build.",
                "A mismatch needs investigation. Leave the policy unchanged.",
                "No rollback is needed for a read-only comparison.",
                "Rescan in VictorRoot and contact the ROM maintainer if the mismatch persists.",
            )
        }
    }
    return options
}

internal fun rankingRequest(report: String): LlmRequest? {
    val steps = recoveryOptions(report)
    if (steps.size < 2 || steps.any { it.id == "MEMORY" }) return null
    return LlmRequest(
        systemPrompt = "Choose the most useful first check. Reply with exactly one listed ID, with no punctuation or explanation.",
        messages = listOf(Message(Role.USER, steps.joinToString("\n") { "${it.id} = ${it.evidence}. ${it.action}" })),
        tools = emptyList(),
        temperature = 0.0,
        maxOutputTokens = 16,
    )
}

internal fun rankedStep(report: String, output: String): RecoveryStep? {
    if (output.length > 48 || rankingRequest(report) == null) return null
    return recoveryOptions(report).singleOrNull { it.id == output.trim() }
}

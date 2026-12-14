package ai.droidcommand.app.ui.coding

import ai.droidcommand.app.ui.components.PillTone
import ai.droidcommand.coding.CodingPhase
import ai.droidcommand.coding.CodingSession

/** Where one of the three steps stands. */
enum class StepMark { DONE, CURRENT, TODO, STOPPED }

data class CodingStep(val label: String, val mark: StepMark)

internal data class CodingPreflight(val title: String, val workspace: String, val detail: String, val canStart: Boolean)

internal enum class CodingSection(val label: String) { PLAN("Plan"), REVIEW("Review"), RESULT("Result") }
internal data class CodingSectionContent(val section: CodingSection, val body: String)

/**
 * How the coding session screen shows progress. Pure, so it is JVM-tested. The session itself still comes from
 * [ai.droidcommand.coding.LocalCodingTunnel], a stand-in that records canned text; nothing here makes it do more.
 */
internal object CodingPresentation {
    private val LABELS = CodingSection.entries.map { it.label }

    fun preflight(paired: Boolean): CodingPreflight = if (paired) {
        CodingPreflight(
            title = "Paired host offline",
            workspace = "No workspace connected",
            detail = "Paired mode is selected, but no host is connected. No live coding session can start.",
            canStart = false,
        )
    } else {
        CodingPreflight(
            title = "On-device preview",
            workspace = "No repository opened",
            detail = "This shows sample plan, review, and result steps. It does not run a model or edit any files.",
            canStart = true,
        )
    }

    /**
     * Plan, Review, Result with where each stands. A cancelled session keeps no record of the phase it stopped in, but an
     * empty edit means it stopped during the plan, so that is what decides which step is marked stopped.
     */
    fun steps(session: CodingSession): List<CodingStep> {
        val marks = when (session.phase) {
            CodingPhase.PLAN -> listOf(StepMark.CURRENT, StepMark.TODO, StepMark.TODO)
            CodingPhase.EDIT -> listOf(StepMark.DONE, StepMark.CURRENT, StepMark.TODO)
            CodingPhase.REPORT -> listOf(StepMark.DONE, StepMark.DONE, StepMark.DONE)
            CodingPhase.CANCELLED ->
                if (session.edit.isEmpty()) {
                    listOf(StepMark.STOPPED, StepMark.TODO, StepMark.TODO)
                } else {
                    listOf(StepMark.DONE, StepMark.STOPPED, StepMark.TODO)
                }
        }
        return LABELS.zip(marks) { label, mark -> CodingStep(label, mark) }
    }

    fun phaseLabel(phase: CodingPhase): Pair<String, PillTone> = when (phase) {
        CodingPhase.PLAN -> "Plan preview" to PillTone.Neutral
        CodingPhase.EDIT -> "Review preview" to PillTone.Neutral
        CodingPhase.REPORT -> "Preview complete" to PillTone.Success
        CodingPhase.CANCELLED -> "Cancelled" to PillTone.Warning
    }

    /** The button that moves a session on, or null once there is nothing to move on to. */
    fun continueLabel(phase: CodingPhase): String? = when (phase) {
        CodingPhase.PLAN -> "Continue to review"
        CodingPhase.EDIT -> "Continue to result"
        CodingPhase.REPORT, CodingPhase.CANCELLED -> null
    }

    /** Navigation exposes only content already recorded for this preview. */
    fun sections(session: CodingSession): List<CodingSectionContent> = buildList {
        if (session.plan.isNotBlank()) add(CodingSectionContent(CodingSection.PLAN, session.plan))
        if (session.edit.isNotBlank()) add(CodingSectionContent(CodingSection.REVIEW, session.edit))
        if (session.report.isNotBlank()) add(CodingSectionContent(CodingSection.RESULT, session.report))
    }

    fun visibleSection(session: CodingSession, requested: CodingSection?): CodingSectionContent? {
        val available = sections(session)
        return available.firstOrNull { it.section == requested } ?: available.lastOrNull()
    }
}

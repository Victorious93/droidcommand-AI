package ai.droidcommand.app.ui.coding

import ai.droidcommand.app.ui.components.PillTone
import ai.droidcommand.coding.CodingPhase
import ai.droidcommand.coding.CodingSession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CodingPresentationTest {
    private fun session(phase: CodingPhase, edit: String = "", report: String = "") =
        CodingSession(id = "s", goal = "g", phase = phase, plan = "the plan", edit = edit, report = report)

    private fun marks(s: CodingSession) = CodingPresentation.steps(s).map { it.mark }

    @Test
    fun `there are always three steps in plan, review, result order`() {
        for (phase in CodingPhase.entries) {
            assertEquals(listOf("Plan", "Review", "Result"), CodingPresentation.steps(session(phase)).map { it.label })
        }
    }

    @Test
    fun `a running session shows what is done, what is current and what is left`() {
        assertEquals(listOf(StepMark.CURRENT, StepMark.TODO, StepMark.TODO), marks(session(CodingPhase.PLAN)))
        assertEquals(listOf(StepMark.DONE, StepMark.CURRENT, StepMark.TODO), marks(session(CodingPhase.EDIT, edit = "e")))
        assertEquals(listOf(StepMark.DONE, StepMark.DONE, StepMark.DONE), marks(session(CodingPhase.REPORT, "e", "r")))
    }

    @Test
    fun `a cancelled session marks the step it stopped in`() {
        assertEquals(listOf(StepMark.STOPPED, StepMark.TODO, StepMark.TODO), marks(session(CodingPhase.CANCELLED, report = "c")))
        assertEquals(listOf(StepMark.DONE, StepMark.STOPPED, StepMark.TODO), marks(session(CodingPhase.CANCELLED, edit = "e", report = "c")))
    }

    @Test
    fun `only a finished session is shown as done, and only a cancelled one as a warning`() {
        assertEquals("Preview complete" to PillTone.Success, CodingPresentation.phaseLabel(CodingPhase.REPORT))
        assertEquals("Cancelled" to PillTone.Warning, CodingPresentation.phaseLabel(CodingPhase.CANCELLED))
        assertEquals(PillTone.Neutral, CodingPresentation.phaseLabel(CodingPhase.PLAN).second)
        assertEquals(PillTone.Neutral, CodingPresentation.phaseLabel(CodingPhase.EDIT).second)
    }

    @Test
    fun `the continue button exists only while there is a next step`() {
        assertEquals("Continue to review", CodingPresentation.continueLabel(CodingPhase.PLAN))
        assertEquals("Continue to result", CodingPresentation.continueLabel(CodingPhase.EDIT))
        assertNull(CodingPresentation.continueLabel(CodingPhase.REPORT))
        assertNull(CodingPresentation.continueLabel(CodingPhase.CANCELLED))
    }

    @Test
    fun `preflight never presents a repository or paired host as connected`() {
        val local = CodingPresentation.preflight(paired = false)
        assertEquals("On-device preview", local.title)
        assertEquals("No repository opened", local.workspace)
        assertTrue(local.canStart)
        val paired = CodingPresentation.preflight(paired = true)
        assertEquals("Paired host offline", paired.title)
        assertEquals("No workspace connected", paired.workspace)
        assertFalse(paired.canStart)
    }

    @Test
    fun `only recorded sections are available and incomplete choices fall back to latest`() {
        val plan = session(CodingPhase.PLAN)
        assertEquals(listOf(CodingSection.PLAN), CodingPresentation.sections(plan).map { it.section })
        assertEquals(CodingSection.PLAN, CodingPresentation.visibleSection(plan, CodingSection.RESULT)?.section)
        val review = session(CodingPhase.EDIT, edit = "e")
        assertEquals(listOf(CodingSection.PLAN, CodingSection.REVIEW), CodingPresentation.sections(review).map { it.section })
        assertEquals(CodingSection.REVIEW, CodingPresentation.visibleSection(review, null)?.section)
        assertNull(CodingPresentation.visibleSection(plan.copy(plan = ""), null))
    }

    @Test
    fun `jumping between completed sections does not change the actual phase`() {
        val finished = session(CodingPhase.REPORT, edit = "edit preview", report = "result preview")
        assertEquals("the plan", CodingPresentation.visibleSection(finished, CodingSection.PLAN)?.body)
        assertEquals("edit preview", CodingPresentation.visibleSection(finished, CodingSection.REVIEW)?.body)
        assertEquals("result preview", CodingPresentation.visibleSection(finished, null)?.body)
        assertEquals(CodingPhase.REPORT, finished.phase)
    }

    @Test
    fun `cancellation shows its result but does not expose a missing review`() {
        val cancelled = session(CodingPhase.CANCELLED, report = "Cancelled without edits")
        assertEquals(
            listOf(CodingSection.PLAN, CodingSection.RESULT),
            CodingPresentation.sections(cancelled).map { it.section },
        )
        assertEquals("Cancelled without edits", CodingPresentation.visibleSection(cancelled, null)?.body)
        assertEquals("Cancelled", CodingPresentation.phaseLabel(cancelled.phase).first)
    }
}

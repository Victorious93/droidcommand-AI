package ai.droidcommand.app.automation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VictorTaskerWorkflowEditingTest {
    private val keys = listOf("a", "b", "c").map { AutomationKey(it, it.uppercase(), AutomationAction.Shell("ls", "")) }
    private val flow = VictorTaskerWorkflow("wf", "Flow", listOf("a", "b", "c"))

    @Test fun movesStepsUpAndDown() {
        assertEquals(listOf("b", "a", "c"), VictorTaskerWorkflowEditing.moveStep(flow.stepIds, 1, 0))
        assertEquals(listOf("b", "c", "a"), VictorTaskerWorkflowEditing.moveStep(flow.stepIds, 0, 2))
        assertEquals(flow.stepIds, VictorTaskerWorkflowEditing.moveStep(flow.stepIds, 0, -1))
        assertEquals(flow.stepIds, VictorTaskerWorkflowEditing.moveStep(flow.stepIds, 2, 3))
    }

    @Test fun removesAndCapsSteps() {
        assertEquals(listOf("a", "c"), VictorTaskerWorkflowEditing.removeStep(flow.stepIds, 1))
        assertEquals(flow.stepIds, VictorTaskerWorkflowEditing.removeStep(flow.stepIds, 5))
        val full = List(VictorTaskerWorkflowCodec.MAX_STEPS) { "a" }
        assertEquals(full, VictorTaskerWorkflowEditing.addStep(full, "b"))
        assertEquals(listOf("a", "b"), VictorTaskerWorkflowEditing.addStep(listOf("a"), "b"))
    }

    @Test fun updateKeepsIdAndValidates() {
        val other = VictorTaskerWorkflow("x", "Other", listOf("a"))
        val next = VictorTaskerWorkflowEditing.update(listOf(flow, other), keys, "wf", "  Renamed ", listOf("c", "a"))
        assertEquals(listOf(VictorTaskerWorkflow("wf", "Renamed", listOf("c", "a")), other), next)
        assertNull(VictorTaskerWorkflowEditing.update(listOf(flow), keys, "missing", "N", listOf("a")))
        assertNull(VictorTaskerWorkflowEditing.update(listOf(flow), keys, "wf", " ", listOf("a")))
        assertNull(VictorTaskerWorkflowEditing.update(listOf(flow), keys, "wf", "N", emptyList()))
        assertNull(VictorTaskerWorkflowEditing.update(listOf(flow), keys, "wf", "N", listOf("gone")))
        assertTrue(VictorTaskerWorkflowEditing.update(listOf(flow), keys, "wf", "N", List(33) { "a" }) == null)
    }
}

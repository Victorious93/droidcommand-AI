package ai.droidcommand.app.automation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VictorTaskerWorkflowImportTest {
    private val list = AutomationKey("k1", "List", AutomationAction.Shell("ls", "-la"))
    private val existing = VictorTaskerWorkflow("wf1", "Morning", listOf("k1"))
    private val spec = VictorTaskerWorkflowTransfer.WorkflowSpec(
        "morning",
        listOf(
            VictorTaskerWorkflowTransfer.StepSpec("List", AutomationAction.Shell("ls", "-la")),
            VictorTaskerWorkflowTransfer.StepSpec("Disk", AutomationAction.Shell("df", "-h")),
        ),
    )

    private fun ids(): () -> String {
        var n = 0
        return { "new" + (++n) }
    }

    @Test fun reusesIdenticalKeysAndAddsNewOnes() {
        val plan = VictorTaskerWorkflowImport.plan(listOf(spec), listOf(list), emptyList(), setOf("ls"), false, ids())
        assertEquals(1, plan.addedKeyCount)
        assertEquals(listOf("k1", "new1"), plan.workflows.single().stepIds)
        assertEquals(setOf("df"), plan.executablesNeedingAllow)
    }

    @Test fun conflictWithoutReplaceAddsCopyAndKeepsOriginal() {
        val plan = VictorTaskerWorkflowImport.plan(listOf(spec), listOf(list), listOf(existing), setOf("ls", "df"), false, ids())
        assertEquals(2, plan.workflows.size)
        assertEquals(existing, plan.workflows[0])
        assertEquals("morning (imported)", plan.workflows[1].label)
        assertTrue(plan.replacedWorkflowIds.isEmpty())
    }

    @Test fun confirmedReplaceKeepsIdAndOverwritesSteps() {
        val plan = VictorTaskerWorkflowImport.plan(listOf(spec), listOf(list), listOf(existing), emptySet(), true, ids())
        assertEquals(1, plan.workflows.size)
        assertEquals("wf1", plan.workflows[0].id)
        assertEquals(listOf("k1", "new1"), plan.workflows[0].stepIds)
        assertEquals(listOf("wf1"), plan.replacedWorkflowIds)
    }

    @Test fun previewReportsConflictsAndExecutables() {
        val preview = VictorTaskerWorkflowImport.preview(listOf(spec), listOf(existing), setOf("ls"))
        assertEquals(listOf("morning"), preview.conflictLabels)
        assertEquals(2, preview.stepCount)
        assertEquals(setOf("df"), preview.executablesNeedingAllow)
    }

    @Test fun copyLabelStaysWithinLimit() {
        val long = spec.copy(label = "M".repeat(100))
        val plan = VictorTaskerWorkflowImport.plan(
            listOf(long), emptyList(), listOf(existing.copy(label = "M".repeat(100))), emptySet(), false, ids(),
        )
        val label = plan.workflows.last().label
        assertTrue(label.length <= 100 && label.endsWith(VictorTaskerWorkflowImport.COPY_SUFFIX))
        assertTrue(plan.workflows.all(VictorTaskerWorkflowCodec::valid))
    }
}

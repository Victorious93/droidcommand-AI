package ai.droidcommand.app.automation

/**
 * Pure list edits for the VictorTasker workflow editor. Every function returns a new list and never touches storage,
 * so the editor can preview a change before the owner saves it. Out-of-range requests return the list unchanged.
 */
object VictorTaskerWorkflowEditing {
    /** Moves the step at [from] to [to], shifting the steps in between. */
    fun moveStep(steps: List<String>, from: Int, to: Int): List<String> {
        if (from !in steps.indices || to !in steps.indices || from == to) return steps
        val next = steps.toMutableList()
        val step = next.removeAt(from)
        next.add(to, step)
        return next
    }

    /** Removes the step at [index]. */
    fun removeStep(steps: List<String>, index: Int): List<String> {
        if (index !in steps.indices) return steps
        return steps.filterIndexed { i, _ -> i != index }
    }

    /** Appends [stepId] unless the workflow is already at [VictorTaskerWorkflowCodec.MAX_STEPS]. */
    fun addStep(steps: List<String>, stepId: String): List<String> =
        if (steps.size >= VictorTaskerWorkflowCodec.MAX_STEPS) steps else steps + stepId

    /**
     * Replaces the label and steps of workflow [id], keeping its id (so its review reminder and any pending review
     * still point at it). Returns null when [id] is unknown, the result would be invalid, or a step references a key
     * that does not exist.
     */
    fun update(
        workflows: List<VictorTaskerWorkflow>,
        keys: List<AutomationKey>,
        id: String,
        label: String,
        stepIds: List<String>,
    ): List<VictorTaskerWorkflow>? {
        if (workflows.none { it.id == id }) return null
        val edited = VictorTaskerWorkflow(id, label.trim(), stepIds.toList())
        if (!VictorTaskerWorkflowCodec.valid(edited)) return null
        val keyIds = keys.map { it.id }.toSet()
        if (stepIds.any { it !in keyIds }) return null
        return workflows.map { if (it.id == id) edited else it }
    }
}

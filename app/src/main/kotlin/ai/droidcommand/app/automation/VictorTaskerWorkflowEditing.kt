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

    /** Moves the step at [from] to [to] in both the step list and its aligned options. */
    fun moveStep(steps: List<String>, options: List<VictorTaskerStepOptions>, from: Int, to: Int): Pair<List<String>, List<VictorTaskerStepOptions>> =
        moveStep(steps, from, to) to moveAny(options, from, to)

    private fun <T> moveAny(items: List<T>, from: Int, to: Int): List<T> {
        if (from !in items.indices || to !in items.indices || from == to) return items
        val next = items.toMutableList()
        next.add(to, next.removeAt(from))
        return next
    }

    /**
     * Replaces the label, steps, per-step options and total time limit of workflow [id], keeping its id (so its review
     * reminder and any pending review still point at it). Returns null when [id] is unknown, the result would be
     * invalid, a step references a key that does not exist, or an AI step asks for retries.
     */
    fun update(
        workflows: List<VictorTaskerWorkflow>,
        keys: List<AutomationKey>,
        id: String,
        label: String,
        stepIds: List<String>,
        stepOptions: List<VictorTaskerStepOptions> = emptyList(),
        totalTimeoutSeconds: Int? = null,
    ): List<VictorTaskerWorkflow>? {
        val existing = workflows.firstOrNull { it.id == id } ?: return null
        val edited = build(keys, id, label, stepIds, stepOptions, totalTimeoutSeconds ?: existing.totalTimeoutSeconds) ?: return null
        return workflows.map { if (it.id == id) edited else it }
    }

    /** A valid, normalized workflow, or null (see [problem] for the reason). */
    fun build(
        keys: List<AutomationKey>,
        id: String,
        label: String,
        stepIds: List<String>,
        stepOptions: List<VictorTaskerStepOptions>,
        totalTimeoutSeconds: Int,
    ): VictorTaskerWorkflow? {
        val workflow = VictorTaskerWorkflow(id, label.trim(), stepIds.toList(), stepOptions.toList(), totalTimeoutSeconds).normalized()
        return workflow.takeIf { problem(it, keys) == null }
    }

    /** Null when [workflow] can be saved against [keys], otherwise a plain reason to show. */
    fun problem(workflow: VictorTaskerWorkflow, keys: List<AutomationKey>): String? {
        VictorTaskerWorkflowCodec.problem(workflow)?.let { return it }
        val byId = keys.associateBy { it.id }
        workflow.stepIds.forEachIndexed { index, stepId ->
            val key = byId[stepId] ?: return "step ${index + 1} uses a key that no longer exists"
            if (key.action is AutomationAction.Ai && workflow.optionsFor(index).maxAttempts > 1) {
                return "step ${index + 1}: AI steps run once and cannot be retried"
            }
        }
        return null
    }
}

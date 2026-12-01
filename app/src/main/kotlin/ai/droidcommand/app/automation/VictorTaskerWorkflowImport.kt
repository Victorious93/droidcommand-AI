package ai.droidcommand.app.automation

/**
 * Turns parsed import specs into keys and workflows to save. Pure, so it is JVM-tested.
 *
 * - A step reuses an existing key only when label and action match exactly; otherwise a new key is created.
 * - An imported workflow whose name matches an existing one (ignoring case and surrounding spaces) is a conflict.
 *   With [replaceExisting] false it is added as a copy named "… (imported)". With [replaceExisting] true the
 *   existing workflow keeps its id but its steps are overwritten; the caller must have asked the owner to confirm,
 *   and should turn off that workflow's review reminder because its contents changed.
 * - Nothing here runs a step, changes the shell allowlist or schedules anything.
 */
object VictorTaskerWorkflowImport {
    const val COPY_SUFFIX = " (imported)"

    data class Plan(
        val keys: List<AutomationKey>,
        val workflows: List<VictorTaskerWorkflow>,
        val addedKeyCount: Int,
        val addedWorkflowIds: List<String>,
        val replacedWorkflowIds: List<String>,
        /** Shell executables used by imported steps that are not on the allowlist yet; they will be refused until allowed. */
        val executablesNeedingAllow: Set<String>,
    )

    data class Preview(
        val workflowLabels: List<String>,
        val conflictLabels: List<String>,
        val stepCount: Int,
        val executablesNeedingAllow: Set<String>,
    )

    fun preview(
        specs: List<VictorTaskerWorkflowTransfer.WorkflowSpec>,
        existing: List<VictorTaskerWorkflow>,
        allowedExecutables: Set<String>,
    ): Preview {
        val names = existing.map { normalized(it.label) }.toSet()
        return Preview(
            workflowLabels = specs.map { it.label },
            conflictLabels = specs.map { it.label }.filter { normalized(it) in names },
            stepCount = specs.sumOf { it.steps.size },
            executablesNeedingAllow = shellExecutables(specs) - allowedExecutables,
        )
    }

    fun plan(
        specs: List<VictorTaskerWorkflowTransfer.WorkflowSpec>,
        existingKeys: List<AutomationKey>,
        existingWorkflows: List<VictorTaskerWorkflow>,
        allowedExecutables: Set<String>,
        replaceExisting: Boolean,
        newId: () -> String,
    ): Plan {
        val keys = existingKeys.toMutableList()
        var addedKeys = 0
        fun keyFor(step: VictorTaskerWorkflowTransfer.StepSpec): String {
            keys.firstOrNull { it.label == step.label && it.action == step.action }?.let { return it.id }
            val key = AutomationKey(newId(), step.label, step.action)
            keys += key
            addedKeys++
            return key.id
        }

        val workflows = existingWorkflows.toMutableList()
        val added = mutableListOf<String>()
        val replaced = mutableListOf<String>()
        for (spec in specs) {
            val stepIds = spec.steps.map(::keyFor)
            val conflictIndex = workflows.indexOfFirst { normalized(it.label) == normalized(spec.label) && it.id !in added && it.id !in replaced }
            if (conflictIndex >= 0 && replaceExisting) {
                val target = workflows[conflictIndex]
                workflows[conflictIndex] = VictorTaskerWorkflow(target.id, spec.label, stepIds, spec.stepOptions, spec.totalTimeoutSeconds)
                replaced += target.id
            } else {
                val label = if (conflictIndex >= 0) copyLabel(spec.label) else spec.label
                val workflow = VictorTaskerWorkflow(newId(), label, stepIds, spec.stepOptions, spec.totalTimeoutSeconds)
                workflows += workflow
                added += workflow.id
            }
        }
        return Plan(
            keys = keys,
            workflows = workflows,
            addedKeyCount = addedKeys,
            addedWorkflowIds = added,
            replacedWorkflowIds = replaced,
            executablesNeedingAllow = shellExecutables(specs) - allowedExecutables,
        )
    }

    private fun copyLabel(label: String): String =
        label.take(VictorTaskerWorkflowTransfer.MAX_LABEL_CHARS - COPY_SUFFIX.length).trimEnd() + COPY_SUFFIX

    private fun normalized(label: String) = label.trim().lowercase()

    private fun shellExecutables(specs: List<VictorTaskerWorkflowTransfer.WorkflowSpec>): Set<String> =
        specs.flatMap { it.steps }.mapNotNull { (it.action as? AutomationAction.Shell)?.executable }.toSet()
}

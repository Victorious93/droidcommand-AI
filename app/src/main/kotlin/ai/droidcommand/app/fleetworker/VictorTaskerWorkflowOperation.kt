package ai.droidcommand.app.fleetworker

import ai.droidcommand.agent.Initiator
import ai.droidcommand.agent.SecurityLevel
import ai.droidcommand.agent.Tool
import ai.droidcommand.agent.ToolResult
import ai.droidcommand.agent.ToolSpec
import ai.droidcommand.app.automation.AutomationKey
import ai.droidcommand.app.automation.VictorTaskerFleetDispatch
import ai.droidcommand.app.automation.VictorTaskerWorkflow
import ai.droidcommand.app.automation.VictorTaskerWorkflowRunner
import ai.droidcommand.fleet.worker.ExecutionMarker
import ai.droidcommand.fleet.worker.FleetCancellationScope
import ai.droidcommand.fleet.worker.FleetOperation
import ai.droidcommand.fleet.worker.JobContext
import ai.droidcommand.security.ApprovalPrompt
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Fleet operation `victortasker_workflow`: VictorLinux asks this phone to run one workflow the owner offered.
 *
 * Arguments: `{"workflow_id": "<id>"}` and nothing else. Result on success:
 * `{"workflow_id", "run_id", "succeeded": true, "summary"}` (summary = step trail, no command output, ≤ 2000 chars).
 * A refusal before anything runs (off, not offered, missing, invalid, owner said no) is reported with no side effects;
 * a workflow that started and then failed is reported as a failure with possible side effects.
 *
 * The owner is asked on the phone before every run through [ownerApproval] directly (not the policy layer), so neither
 * batch approval nor any auto-approval setting can skip it. Every step then asks again through the secure executor.
 * Never batchable.
 */
class VictorTaskerWorkflowOperation(
    private val settings: () -> VictorTaskerFleetDispatch.Settings,
    private val workflows: () -> List<VictorTaskerWorkflow>,
    private val keys: () -> List<AutomationKey>,
    private val runner: () -> VictorTaskerWorkflowRunner,
    private val ownerApproval: ApprovalPrompt,
) : FleetOperation {
    override val op: String = VictorTaskerFleetDispatch.OP
    override val marksExecution: Boolean = true
    override val batchable: Boolean = false

    override fun prepare(ctx: JobContext): Map<String, String> {
        when (val decision = VictorTaskerFleetDispatch.authorize(ctx.args, settings(), workflows(), keys())) {
            is VictorTaskerFleetDispatch.Decision.Refused -> throw IllegalArgumentException(decision.reason)
            is VictorTaskerFleetDispatch.Decision.Allowed -> return mapOf(
                VictorTaskerFleetDispatch.ARG_WORKFLOW_ID to decision.workflow.id,
                "workflow" to decision.workflow.label,
                "steps" to decision.workflow.stepIds.size.toString(),
                "run_id" to VictorTaskerFleetDispatch.runId(ctx.jobId),
            )
        }
    }

    override fun result(ctx: JobContext, toolOutput: String): JsonObject = buildJsonObject {
        put(VictorTaskerFleetDispatch.ARG_WORKFLOW_ID, (ctx.args[VictorTaskerFleetDispatch.ARG_WORKFLOW_ID] as? JsonPrimitive)?.content.orEmpty())
        put("run_id", VictorTaskerFleetDispatch.runId(ctx.jobId))
        put("succeeded", true)
        put("summary", toolOutput.take(2000))
    }

    override fun tool(): Tool = object : Tool {
        override val spec = ToolSpec(
            name = toolName,
            description = "Run one VictorTasker workflow the owner offered to VictorLinux. The owner approves the run and every step on the phone.",
            requiredPermissions = emptySet(),
            requiresRoot = false,
            securityLevel = SecurityLevel.SENSITIVE,
            // The run-level question is asked explicitly in execute() so no policy relaxation can skip it.
            requiresConfirmation = false,
            requiredInitiator = setOf(Initiator.REMOTE),
        )

        override fun execute(input: Map<String, String>): ToolResult {
            val id = input[VictorTaskerFleetDispatch.ARG_WORKFLOW_ID] ?: return ToolResult.Failure("workflow_id missing")
            val runId = input["run_id"] ?: return ToolResult.Failure("run_id missing")
            val first = VictorTaskerFleetDispatch.authorizeId(id, settings(), workflows(), keys())
            if (first is VictorTaskerFleetDispatch.Decision.Refused) return ToolResult.Failure("Refused: ${first.reason}")
            val label = (first as VictorTaskerFleetDispatch.Decision.Allowed).workflow.label
            val question = "VictorLinux asks to run the VictorTasker workflow '$label' (${first.workflow.stepIds.size} step(s)). " +
                "Each step will ask for your approval again."
            if (!ownerApproval.requestApproval(toolName, input, question)) {
                return ToolResult.Failure("User denied authorization: the owner declined this workflow run on the phone")
            }
            if (FleetCancellationScope.isCancelled()) return ToolResult.Failure("Cancelled by the coordinator before the workflow started")
            // Re-check after the dialog: the owner may have turned the route off or edited the workflow meanwhile.
            val decision = VictorTaskerFleetDispatch.authorizeId(id, settings(), workflows(), keys())
            if (decision is VictorTaskerFleetDispatch.Decision.Refused) return ToolResult.Failure("Refused: ${decision.reason}")
            val workflow = (decision as VictorTaskerFleetDispatch.Decision.Allowed).workflow
            ExecutionMarker.mark()
            // FleetCancellationScope is thread-local to this job thread. The runner polls on this thread and abandons the
            // step thread, so a cancel seen here is latched for any check made from the step thread as well.
            val jobThread = Thread.currentThread()
            val latched = AtomicBoolean(false)
            val cancelled = {
                latched.get() || (Thread.currentThread() === jobThread && FleetCancellationScope.isCancelled()).also { if (it) latched.set(true) }
            }
            val outcome = runner().run(workflow, keys(), runId = runId, isCancelled = cancelled)
            return if (outcome.succeeded) ToolResult.Success(outcome.text) else ToolResult.Failure(outcome.text.take(400))
        }
    }
}

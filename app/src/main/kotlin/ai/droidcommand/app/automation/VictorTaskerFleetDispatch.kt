package ai.droidcommand.app.automation

import ai.droidcommand.agent.AgentMode
import ai.droidcommand.agent.Initiator
import ai.droidcommand.agent.RetryPolicy
import ai.droidcommand.agent.ToolResult
import ai.droidcommand.agent.ToolRunner
import ai.droidcommand.fleet.worker.OperationState
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Rules for the optional VictorLinux → phone workflow route (fleet operation [OP]). Pure, so it is JVM-tested.
 *
 * - Off by default. The owner turns it on in VictorTasker and offers individual workflows; nothing else is reachable.
 * - The coordinator can only name a workflow id. It cannot send steps, commands, prompts or options.
 * - The request reaches this code only through the paired, certificate-pinned fleet worker connection; an unpaired,
 *   disabled or revoked worker never receives jobs.
 * - Every run still needs the owner's approval on the phone, then every step goes through the normal secure executor
 *   with its own approval and the executable allowlist.
 * - The coordinator job id becomes the run id, so a re-delivered or retried job never runs a finished step twice.
 */
object VictorTaskerFleetDispatch {
    const val OP = "victortasker_workflow"
    const val ARG_WORKFLOW_ID = "workflow_id"
    private val ID_PATTERN = Regex("^[A-Za-z0-9-]{1,128}$")

    data class Settings(val enabled: Boolean = false, val offeredWorkflowIds: Set<String> = emptySet())

    sealed class Decision {
        data class Allowed(val workflow: VictorTaskerWorkflow) : Decision()

        data class Refused(val reason: String) : Decision()
    }

    /** Workflows the coordinator may request right now: offered by the owner, still present and still valid. */
    fun offered(settings: Settings, workflows: List<VictorTaskerWorkflow>, keys: List<AutomationKey>): List<VictorTaskerWorkflow> =
        if (!settings.enabled) {
            emptyList()
        } else {
            workflows.filter { it.id in settings.offeredWorkflowIds && VictorTaskerWorkflowEditing.problem(it, keys) == null }
        }

    /** What the capability report says about [OP]. Only "available" when on and at least one workflow is offered. */
    fun operationState(settings: Settings, workflows: List<VictorTaskerWorkflow>, keys: List<AutomationKey>): OperationState {
        if (!settings.enabled) {
            return OperationState(
                available = false,
                granted = false,
                reason = "VictorLinux workflow requests are off on this phone",
                status = "permission_needed",
                detail = "Turn on VictorLinux requests in VictorTasker",
            )
        }
        val count = offered(settings, workflows, keys).size
        if (count == 0) {
            return OperationState(
                available = false,
                granted = false,
                reason = "No workflow is offered to VictorLinux",
                status = "permission_needed",
                detail = "Offer a workflow to VictorLinux in VictorTasker",
            )
        }
        return OperationState(
            available = true,
            granted = true,
            ownerInteractionRequired = true,
            detail = "$count workflow(s) offered; the owner approves every run and every step on the phone",
        )
    }

    /** Strict argument check: exactly one string field, [ARG_WORKFLOW_ID], naming an offered, valid workflow. */
    fun authorize(args: JsonObject, settings: Settings, workflows: List<VictorTaskerWorkflow>, keys: List<AutomationKey>): Decision {
        val unknown = args.keys.firstOrNull { it != ARG_WORKFLOW_ID }
        if (unknown != null) return Decision.Refused("unknown argument '$unknown'; only '$ARG_WORKFLOW_ID' is accepted")
        val id = (args[ARG_WORKFLOW_ID] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: return Decision.Refused("'$ARG_WORKFLOW_ID' must be text")
        return authorizeId(id, settings, workflows, keys)
    }

    fun authorizeId(id: String, settings: Settings, workflows: List<VictorTaskerWorkflow>, keys: List<AutomationKey>): Decision {
        if (!ID_PATTERN.matches(id)) return Decision.Refused("'$ARG_WORKFLOW_ID' is not a valid workflow id")
        if (!settings.enabled) return Decision.Refused("VictorLinux workflow requests are off on this phone")
        if (id !in settings.offeredWorkflowIds) return Decision.Refused("this workflow is not offered to VictorLinux")
        val workflow = workflows.firstOrNull { it.id == id } ?: return Decision.Refused("this workflow no longer exists")
        VictorTaskerWorkflowEditing.problem(workflow, keys)?.let { return Decision.Refused("this workflow cannot run: $it") }
        return Decision.Allowed(workflow)
    }

    /** Coordinator job id → VictorTasker run id (idempotency key prefix). */
    fun runId(jobId: String): String = "fleet:$jobId"
}

/**
 * A [ToolRunner] that only passes the two automation-key tools through to [delegate]. A coordinator-dispatched workflow
 * therefore reaches the owner's saved shell and AI keys (still allowlisted and approved by the delegate) and nothing
 * else in the app's tool registry.
 */
class AutomationOnlyToolRunner(private val delegate: ToolRunner) : ToolRunner {
    override fun run(
        toolName: String,
        input: Map<String, String>,
        retryPolicy: RetryPolicy,
        isCancelled: () -> Boolean,
        mode: AgentMode?,
        initiator: Initiator?,
        grantId: String?,
    ): ToolResult {
        if (toolName !in ALLOWED) return ToolResult.Failure("Tool '$toolName' is not available to VictorTasker workflows")
        return delegate.run(toolName, input, retryPolicy, isCancelled, mode, initiator, grantId)
    }

    companion object {
        val ALLOWED = setOf(AutomationShellTool.NAME, AiPromptTool.NAME)
    }
}

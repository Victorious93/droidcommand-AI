package ai.droidcommand.app.automation

import ai.droidcommand.agent.AgentMode
import ai.droidcommand.agent.Initiator
import ai.droidcommand.agent.RetryPolicy
import ai.droidcommand.agent.ToolResult
import ai.droidcommand.agent.ToolRunner
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class VictorTaskerFleetDispatchTest {
    private val keys = listOf(AutomationKey("k1", "Hello", AutomationAction.Shell("printf", "hello")))
    private val workflow = VictorTaskerWorkflow("wf-1", "Hello flow", listOf("k1"))
    private val broken = VictorTaskerWorkflow("wf-2", "Broken", listOf("missing"))
    private val workflows = listOf(workflow, broken)
    private val on = VictorTaskerFleetDispatch.Settings(enabled = true, offeredWorkflowIds = setOf("wf-1", "wf-2"))

    private fun args(id: String) = buildJsonObject { put(VictorTaskerFleetDispatch.ARG_WORKFLOW_ID, id) }

    @Test fun offByDefault() {
        val settings = VictorTaskerFleetDispatch.Settings()
        assertFalse(settings.enabled)
        assertTrue(VictorTaskerFleetDispatch.offered(settings, workflows, keys).isEmpty())
        val state = VictorTaskerFleetDispatch.operationState(settings, workflows, keys)
        assertFalse(state.available)
        assertFalse(state.granted)
        assertEquals("permission_needed", state.status)
        assertIs<VictorTaskerFleetDispatch.Decision.Refused>(VictorTaskerFleetDispatch.authorize(args("wf-1"), settings, workflows, keys))
    }

    @Test fun onlyOfferedValidWorkflowsAreReported() {
        assertEquals(listOf(workflow), VictorTaskerFleetDispatch.offered(on, workflows, keys))
        val state = VictorTaskerFleetDispatch.operationState(on, workflows, keys)
        assertTrue(state.available)
        assertTrue(state.granted)
        assertTrue(state.ownerInteractionRequired)
        val none = VictorTaskerFleetDispatch.operationState(on.copy(offeredWorkflowIds = emptySet()), workflows, keys)
        assertFalse(none.available)
    }

    @Test fun authorizeAllowsAnOfferedWorkflow() {
        val decision = VictorTaskerFleetDispatch.authorize(args("wf-1"), on, workflows, keys)
        assertEquals(workflow, assertIs<VictorTaskerFleetDispatch.Decision.Allowed>(decision).workflow)
    }

    @Test fun authorizeRefusesEverythingElse() {
        fun refused(decision: VictorTaskerFleetDispatch.Decision) = assertIs<VictorTaskerFleetDispatch.Decision.Refused>(decision).reason
        assertTrue(refused(VictorTaskerFleetDispatch.authorize(args("wf-1"), on.copy(offeredWorkflowIds = setOf("wf-2")), workflows, keys)).contains("not offered"))
        assertTrue(refused(VictorTaskerFleetDispatch.authorize(args("gone"), on.copy(offeredWorkflowIds = setOf("gone")), workflows, keys)).contains("no longer exists"))
        assertTrue(refused(VictorTaskerFleetDispatch.authorize(args("wf-2"), on, workflows, keys)).contains("cannot run"))
        assertTrue(refused(VictorTaskerFleetDispatch.authorize(args("../wf-1"), on, workflows, keys)).contains("not a valid"))
        assertTrue(refused(VictorTaskerFleetDispatch.authorize(args("x".repeat(129)), on, workflows, keys)).contains("not a valid"))
        // The coordinator can name a workflow, nothing more: no steps, commands, prompts or options.
        val extra = buildJsonObject {
            put(VictorTaskerFleetDispatch.ARG_WORKFLOW_ID, "wf-1")
            put("steps", "rm -rf /")
        }
        assertTrue(refused(VictorTaskerFleetDispatch.authorize(extra, on, workflows, keys)).contains("unknown argument"))
        val number = buildJsonObject { put(VictorTaskerFleetDispatch.ARG_WORKFLOW_ID, JsonPrimitive(7)) }
        assertTrue(refused(VictorTaskerFleetDispatch.authorize(number, on, workflows, keys)).contains("must be text"))
        assertTrue(refused(VictorTaskerFleetDispatch.authorize(buildJsonObject { }, on, workflows, keys)).contains("must be text"))
    }

    @Test fun jobIdBecomesTheRunId() {
        assertEquals("fleet:job-9", VictorTaskerFleetDispatch.runId("job-9"))
    }

    @Test fun onlyAutomationToolsPassThrough() {
        val calls = mutableListOf<String>()
        val delegate = object : ToolRunner {
            override fun run(
                toolName: String,
                input: Map<String, String>,
                retryPolicy: RetryPolicy,
                isCancelled: () -> Boolean,
                mode: AgentMode?,
                initiator: Initiator?,
                grantId: String?,
            ): ToolResult {
                calls += toolName
                return ToolResult.Success("ok")
            }
        }
        val runner = AutomationOnlyToolRunner(delegate)
        assertIs<ToolResult.Success>(runner.run(AutomationShellTool.NAME, emptyMap()))
        assertIs<ToolResult.Success>(runner.run(AiPromptTool.NAME, emptyMap()))
        assertIs<ToolResult.Failure>(runner.run("shell.exec", emptyMap()))
        assertIs<ToolResult.Failure>(runner.run("ui.tap", emptyMap()))
        assertEquals(listOf(AutomationShellTool.NAME, AiPromptTool.NAME), calls)
    }
}

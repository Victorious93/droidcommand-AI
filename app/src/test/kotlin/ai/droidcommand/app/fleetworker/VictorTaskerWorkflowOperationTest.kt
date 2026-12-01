package ai.droidcommand.app.fleetworker

import ai.droidcommand.agent.AgentStateMachine
import ai.droidcommand.agent.Initiator
import ai.droidcommand.agent.PermissionCategory
import ai.droidcommand.agent.ToolExecutor
import ai.droidcommand.agent.ToolRegistry
import ai.droidcommand.agent.ToolResult
import ai.droidcommand.app.automation.AutomationAction
import ai.droidcommand.app.automation.AutomationKey
import ai.droidcommand.app.automation.AutomationOnlyToolRunner
import ai.droidcommand.app.automation.AutomationRunner
import ai.droidcommand.app.automation.AutomationShellTool
import ai.droidcommand.app.automation.InMemoryAuditSink
import ai.droidcommand.app.automation.InMemoryRunLedger
import ai.droidcommand.app.automation.VictorTaskerFleetDispatch
import ai.droidcommand.app.automation.VictorTaskerRunLedger
import ai.droidcommand.app.automation.VictorTaskerStepState
import ai.droidcommand.app.automation.VictorTaskerWorkflow
import ai.droidcommand.app.automation.VictorTaskerWorkflowRunner
import ai.droidcommand.fleet.worker.ExecutionMarker
import ai.droidcommand.fleet.worker.FleetCancellationScope
import ai.droidcommand.fleet.worker.JobContext
import ai.droidcommand.security.ApprovalPrompt
import ai.droidcommand.security.InMemoryAuditLog
import ai.droidcommand.security.SecureToolExecutor
import ai.droidcommand.security.SecurityPolicy
import ai.droidcommand.security.SecurityPolicyEnforcer
import ai.droidcommand.shell.ShellCommand
import ai.droidcommand.shell.ShellExecutionResult
import ai.droidcommand.shell.ShellExecutor
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.Collections
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

private class OkShell : ShellExecutor {
    val commands: MutableList<String> = Collections.synchronizedList(mutableListOf())

    override fun execute(command: ShellCommand, isCancelled: () -> Boolean): ShellExecutionResult {
        commands += command.executable
        return ShellExecutionResult.Success(0, "hello", "", 1)
    }
}

/** Separate answers for the run-level question (asked by the operation) and the per-step questions (asked by the executor). */
private class Owner(var runAnswer: Boolean, var stepAnswer: Boolean = true, val onRunQuestion: () -> Unit = {}) {
    val runQuestions: MutableList<String> = Collections.synchronizedList(mutableListOf())
    val stepQuestions: MutableList<String> = Collections.synchronizedList(mutableListOf())

    val runPrompt = object : ApprovalPrompt {
        override fun requestApproval(reason: String): Boolean = error("the operation must pass the tool and input")

        override fun requestApproval(toolName: String, input: Map<String, String>, reason: String): Boolean {
            runQuestions += reason
            onRunQuestion()
            return runAnswer
        }
    }

    val stepPrompt = object : ApprovalPrompt {
        override fun requestApproval(reason: String): Boolean = stepAnswer

        override fun requestApproval(toolName: String, input: Map<String, String>, reason: String): Boolean {
            stepQuestions += toolName
            return stepAnswer
        }
    }
}

class VictorTaskerWorkflowOperationTest {
    private val keys = listOf(
        AutomationKey("k1", "Hello", AutomationAction.Shell("printf", "hello")),
        AutomationKey("k2", "Again", AutomationAction.Shell("echo", "again")),
    )
    private val workflow = VictorTaskerWorkflow("wf-1", "Hello flow", listOf("k1", "k2"))
    private var settings = VictorTaskerFleetDispatch.Settings(enabled = true, offeredWorkflowIds = setOf("wf-1"))
    private val shell = OkShell()
    private val ledger = InMemoryRunLedger()
    private val audit = InMemoryAuditSink()
    private val dir = File(System.getProperty("java.io.tmpdir"), "vt-op-test-${System.nanoTime()}")

    @BeforeTest fun reset() = ExecutionMarker.reset()

    @AfterTest fun cleanUp() {
        ExecutionMarker.reset()
        dir.deleteRecursively()
    }

    private fun operation(owner: Owner, allowlist: Set<String> = setOf("printf", "echo")): VictorTaskerWorkflowOperation {
        val registry = ToolRegistry().apply { register(AutomationShellTool(shell)) }
        val state = AgentStateMachine()
        val secure = SecureToolExecutor(
            registry, ToolExecutor(registry, state), state,
            SecurityPolicyEnforcer(SecurityPolicy(grantedCategories = setOf(PermissionCategory.TERMINAL))),
            owner.stepPrompt, auditLog = InMemoryAuditLog(),
        )
        return VictorTaskerWorkflowOperation(
            settings = { settings },
            workflows = { listOf(workflow) },
            keys = { keys },
            runner = { VictorTaskerWorkflowRunner(AutomationRunner(AutomationOnlyToolRunner(secure)) { allowlist }, ledger, audit) },
            ownerApproval = owner.runPrompt,
        )
    }

    private fun job(id: String = "job-1", workflowId: String = "wf-1") =
        JobContext(id, 1, File(dir, "in"), File(dir, "out"), buildJsonObject { put(VictorTaskerFleetDispatch.ARG_WORKFLOW_ID, workflowId) }, emptyMap())

    private fun run(op: VictorTaskerWorkflowOperation, ctx: JobContext = job()): ToolResult = op.tool().execute(op.prepare(ctx))

    @Test fun specIsRemoteOnlyAndNeverBatched() {
        val op = operation(Owner(runAnswer = true))
        assertEquals("fleet.victortasker_workflow", op.toolName)
        assertEquals(setOf(Initiator.REMOTE), op.tool().spec.requiredInitiator)
        assertTrue(op.marksExecution)
        assertFalse(op.batchable)
    }

    @Test fun prepareRefusesWhenOffOrNotOffered() {
        settings = VictorTaskerFleetDispatch.Settings()
        assertFailsWith<IllegalArgumentException> { operation(Owner(true)).prepare(job()) }
        settings = VictorTaskerFleetDispatch.Settings(enabled = true, offeredWorkflowIds = setOf("other"))
        assertFailsWith<IllegalArgumentException> { operation(Owner(true)).prepare(job()) }
    }

    @Test fun ownerDeclinesTheRunAndNothingStarts() {
        val owner = Owner(runAnswer = false)
        val result = run(operation(owner))
        assertTrue(assertIs<ToolResult.Failure>(result).reason.contains("declined"))
        assertEquals(1, owner.runQuestions.size)
        assertTrue(owner.stepQuestions.isEmpty())
        assertTrue(shell.commands.isEmpty())
        assertFalse(ExecutionMarker.hasStarted())
    }

    @Test fun approvedRunAsksAgainForEveryStepAndReportsBack() {
        val owner = Owner(runAnswer = true)
        val op = operation(owner)
        val ctx = job()
        val result = run(op, ctx)
        val output = assertIs<ToolResult.Success>(result).output
        assertTrue(owner.runQuestions.single().contains("Hello flow"))
        assertEquals(listOf(AutomationShellTool.NAME, AutomationShellTool.NAME), owner.stepQuestions)
        assertEquals(listOf("printf", "echo"), shell.commands)
        assertTrue(ExecutionMarker.hasStarted())
        assertEquals(VictorTaskerStepState.SUCCEEDED, ledger.state(VictorTaskerRunLedger.key("fleet:job-1", 0)))
        assertTrue(audit.entries.isNotEmpty())
        val json = op.result(ctx, output)
        assertEquals("wf-1", json["workflow_id"].toString().trim('"'))
        assertEquals("fleet:job-1", json["run_id"].toString().trim('"'))
        assertEquals("true", json["succeeded"].toString())
    }

    @Test fun aRedeliveredJobDoesNotRepeatFinishedSteps() {
        val owner = Owner(runAnswer = true)
        val op = operation(owner)
        run(op)
        run(op)
        assertEquals(listOf("printf", "echo"), shell.commands)
    }

    @Test fun ownerDecliningAStepFailsTheRun() {
        val owner = Owner(runAnswer = true, stepAnswer = false)
        val result = run(operation(owner))
        assertIs<ToolResult.Failure>(result)
        assertTrue(shell.commands.isEmpty())
    }

    @Test fun executablesOutsideTheAllowlistAreRefused() {
        val result = run(operation(Owner(runAnswer = true), allowlist = setOf("echo")))
        assertIs<ToolResult.Failure>(result)
        assertTrue(shell.commands.isEmpty())
    }

    @Test fun turningTheRouteOffDuringTheQuestionStopsTheRun() {
        val owner = Owner(runAnswer = true, onRunQuestion = { settings = settings.copy(enabled = false) })
        val result = run(operation(owner))
        assertTrue(assertIs<ToolResult.Failure>(result).reason.startsWith("Refused"))
        assertTrue(shell.commands.isEmpty())
        assertFalse(ExecutionMarker.hasStarted())
    }

    @Test fun coordinatorCancellationBeforeStartRunsNothing() {
        val owner = Owner(runAnswer = true)
        val op = operation(owner)
        val input = op.prepare(job())
        val result = FleetCancellationScope.within({ true }) { op.tool().execute(input) }
        assertTrue(assertIs<ToolResult.Failure>(result).reason.contains("Cancelled"))
        assertTrue(shell.commands.isEmpty())
        assertFalse(ExecutionMarker.hasStarted())
    }

    @Test fun coordinatorCancellationMidRunStopsTheRemainingSteps() {
        val owner = Owner(runAnswer = true)
        val op = operation(owner)
        val input = op.prepare(job())
        val result = FleetCancellationScope.within({ shell.commands.isNotEmpty() }) { op.tool().execute(input) }
        assertTrue(assertIs<ToolResult.Failure>(result).reason.contains("Cancelled"))
        assertEquals(listOf("printf"), shell.commands)
        assertTrue(ExecutionMarker.hasStarted())
    }
}

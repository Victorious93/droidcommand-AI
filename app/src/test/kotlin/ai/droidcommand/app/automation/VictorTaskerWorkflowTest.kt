package ai.droidcommand.app.automation

import ai.droidcommand.agent.AgentStateMachine
import ai.droidcommand.agent.PermissionCategory
import ai.droidcommand.agent.ToolExecutor
import ai.droidcommand.agent.ToolRegistry
import ai.droidcommand.security.InMemoryAuditLog
import ai.droidcommand.security.SecureToolExecutor
import ai.droidcommand.security.SecurityPolicy
import ai.droidcommand.security.SecurityPolicyEnforcer
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VictorTaskerWorkflowTest {
    private val first = AutomationKey("k1", "First", AutomationAction.Shell("ls", "-la"))
    private val second = AutomationKey("k2", "Second", AutomationAction.Shell("pwd", ""))
    private val flow = VictorTaskerWorkflow("wf1", "Build → check", listOf("k1", "k2"))

    @Test fun roundTripAndPersistence() {
        val dir: File = Files.createTempDirectory("victortasker-workflows").toFile()
        try {
            val store = VictorTaskerWorkflowRegistry(dir)
            store.save(listOf(flow))
            assertEquals(listOf(flow), store.load())
            assertEquals(flow, VictorTaskerWorkflowCodec.decode(VictorTaskerWorkflowCodec.encode(flow)))
            assertFalse(File(dir, VictorTaskerWorkflowRegistry.FILE_NAME + ".tmp").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun rejectsUntrustedOrOversizedRecords() {
        assertNull(VictorTaskerWorkflowCodec.decode("v2\tid\tname\tk1"))
        assertNull(VictorTaskerWorkflowCodec.decode("v1\tid\tname"))
        assertNull(VictorTaskerWorkflowCodec.decode("v1\tid\tname\t%XX"))
        assertFalse(VictorTaskerWorkflowCodec.valid(VictorTaskerWorkflow("x", "x", emptyList())))
        assertFalse(
            VictorTaskerWorkflowCodec.valid(
                VictorTaskerWorkflow("x", "x", List(VictorTaskerWorkflowCodec.MAX_STEPS + 1) { "k1" }),
            ),
        )
    }

    private fun runner(shell: FakeShell, approval: RecordingApproval): VictorTaskerWorkflowRunner {
        val registry = ToolRegistry().apply { register(AutomationShellTool(shell)) }
        val state = AgentStateMachine()
        val secure = SecureToolExecutor(
            registry, ToolExecutor(registry, state), state,
            SecurityPolicyEnforcer(SecurityPolicy(grantedCategories = setOf(PermissionCategory.TERMINAL))),
            approval, auditLog = InMemoryAuditLog(),
        )
        return VictorTaskerWorkflowRunner(AutomationRunner(secure) { setOf("ls", "pwd") })
    }

    @Test fun refusesMissingKeyBeforeAnyExecution() {
        val shell = FakeShell()
        val approval = RecordingApproval(answer = true)
        val result = runner(shell, approval).run(flow, listOf(first))
        assertFalse(result.succeeded)
        assertTrue(result.text.contains("Missing automation key"))
        assertTrue(shell.commands.isEmpty())
        assertTrue(approval.asked.isEmpty())
    }

    @Test fun approvedWorkflowRunsBothStepsInOrder() {
        val shell = FakeShell()
        val approval = RecordingApproval(answer = true)
        val result = runner(shell, approval).run(flow, listOf(first, second))
        assertTrue(result.succeeded)
        assertEquals(listOf("ls", "pwd"), shell.commands.map { it.executable })
        assertEquals(listOf(AutomationShellTool.NAME, AutomationShellTool.NAME), approval.asked)
    }

    @Test fun deniedFirstStepPreventsSecondStep() {
        val shell = FakeShell()
        val approval = RecordingApproval(answer = false)
        val result = runner(shell, approval).run(flow, listOf(first, second))
        assertFalse(result.succeeded)
        assertTrue(shell.commands.isEmpty())
        assertEquals(1, approval.asked.size)
    }
}

package ai.droidcommand.app.automation

import ai.droidcommand.agent.AgentStateMachine
import ai.droidcommand.agent.PermissionCategory
import ai.droidcommand.agent.ToolExecutor
import ai.droidcommand.agent.ToolRegistry
import ai.droidcommand.security.ApprovalPrompt
import ai.droidcommand.security.InMemoryAuditLog
import ai.droidcommand.security.SecureToolExecutor
import ai.droidcommand.security.SecurityPolicy
import ai.droidcommand.security.SecurityPolicyEnforcer
import ai.droidcommand.shell.ShellCommand
import ai.droidcommand.shell.ShellExecutionResult
import ai.droidcommand.shell.ShellExecutor
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Shell fake that answers from a script: true = success, false = failure. Thread-safe because steps run on a worker thread. */
private class ScriptedShell(private val script: (call: Int, executable: String) -> Boolean) : ShellExecutor {
    val commands: MutableList<String> = Collections.synchronizedList(mutableListOf())

    override fun execute(command: ShellCommand, isCancelled: () -> Boolean): ShellExecutionResult {
        commands += command.executable
        return if (script(commands.size, command.executable)) {
            ShellExecutionResult.Success(0, "out-" + command.executable, "", 1)
        } else {
            ShellExecutionResult.Failure("boom")
        }
    }
}

private class CountingApproval(private val answer: Boolean, private val delayMillis: Long = 0) : ApprovalPrompt {
    val asked: MutableList<String> = Collections.synchronizedList(mutableListOf())

    override fun requestApproval(reason: String): Boolean = answer

    override fun requestApproval(toolName: String, input: Map<String, String>, reason: String): Boolean {
        asked += toolName
        if (delayMillis > 0) Thread.sleep(delayMillis)
        return answer
    }
}

class VictorTaskerWorkflowRunnerTest {
    private val keys = listOf("a", "b", "c", "d").map { AutomationKey(it, it.uppercase(), AutomationAction.Shell(it, "")) }

    private fun keyRunner(shell: ScriptedShell, approval: ApprovalPrompt): AutomationRunner {
        val registry = ToolRegistry().apply { register(AutomationShellTool(shell)) }
        val state = AgentStateMachine()
        val secure = SecureToolExecutor(
            registry, ToolExecutor(registry, state), state,
            SecurityPolicyEnforcer(SecurityPolicy(grantedCategories = setOf(PermissionCategory.TERMINAL))),
            approval, auditLog = InMemoryAuditLog(),
        )
        return AutomationRunner(secure) { setOf("a", "b", "c", "d") }
    }

    private fun flow(vararg options: VictorTaskerStepOptions, total: Int = VictorTaskerStepOptions.DEFAULT_TOTAL_TIMEOUT_SECONDS) =
        VictorTaskerWorkflow("wf", "Flow", keys.take(options.size).map { it.id }, options.toList(), total)

    private val plain = VictorTaskerStepOptions()

    @Test fun conditionsSkipStepsThatDoNotApply() {
        val shell = ScriptedShell { _, exe -> exe != "a" }
        val audit = InMemoryAuditSink()
        val runner = VictorTaskerWorkflowRunner(keyRunner(shell, CountingApproval(true)), auditSink = audit)
        val result = runner.run(
            flow(
                plain.copy(onFailure = VictorTaskerRoute.Next),
                plain.copy(condition = VictorTaskerCondition.PreviousFailed),
                plain.copy(condition = VictorTaskerCondition.PreviousFailed),
                plain.copy(condition = VictorTaskerCondition.PreviousOutputContains("out-b")),
            ),
            keys,
        )
        assertEquals(listOf("a", "b", "d"), shell.commands)
        assertFalse(result.succeeded) // step 1 failed, even though the run continued
        assertTrue(audit.entries.any { it.stepNumber == 3 && it.event == VictorTaskerStepAudit.Event.SKIPPED_CONDITION })
    }

    @Test fun failureBranchJumpsForward() {
        val shell = ScriptedShell { _, exe -> exe != "a" }
        val runner = VictorTaskerWorkflowRunner(keyRunner(shell, CountingApproval(true)))
        val result = runner.run(flow(plain.copy(onFailure = VictorTaskerRoute.GoTo(2)), plain, plain), keys)
        assertEquals(listOf("a", "c"), shell.commands)
        assertFalse(result.succeeded)
    }

    @Test fun successCanEndTheWorkflowEarly() {
        val shell = ScriptedShell { _, _ -> true }
        val result = VictorTaskerWorkflowRunner(keyRunner(shell, CountingApproval(true)))
            .run(flow(plain.copy(onSuccess = VictorTaskerRoute.Stop), plain), keys)
        assertTrue(result.succeeded)
        assertEquals(listOf("a"), shell.commands)
    }

    @Test fun retriesAreCappedAndEachTryAsksForApproval() {
        val shell = ScriptedShell { _, _ -> false }
        val approval = CountingApproval(true)
        val audit = InMemoryAuditSink()
        val result = VictorTaskerWorkflowRunner(keyRunner(shell, approval), auditSink = audit)
            .run(flow(plain.copy(maxAttempts = 3), plain), keys)
        assertFalse(result.succeeded)
        assertEquals(listOf("a", "a", "a"), shell.commands)
        assertEquals(3, approval.asked.size)
        assertEquals(2, audit.entries.count { it.event == VictorTaskerStepAudit.Event.RETRYING })
    }

    @Test fun retrySucceedsOnSecondTry() {
        val shell = ScriptedShell { call, _ -> call >= 2 }
        val result = VictorTaskerWorkflowRunner(keyRunner(shell, CountingApproval(true)))
            .run(flow(plain.copy(maxAttempts = 3)), keys)
        assertTrue(result.succeeded)
        assertEquals(2, shell.commands.size)
    }

    @Test fun deniedApprovalIsNeverRetried() {
        val shell = ScriptedShell { _, _ -> true }
        val approval = CountingApproval(false)
        val audit = InMemoryAuditSink()
        val result = VictorTaskerWorkflowRunner(keyRunner(shell, approval), auditSink = audit)
            .run(flow(plain.copy(maxAttempts = 3), plain), keys)
        assertFalse(result.succeeded)
        assertEquals(1, approval.asked.size)
        assertTrue(shell.commands.isEmpty())
        assertTrue(audit.entries.any { it.event == VictorTaskerStepAudit.Event.REFUSED })
    }

    @Test fun sameRunIdDoesNotRepeatSucceededSteps() {
        val shell = ScriptedShell { _, _ -> true }
        val ledger = InMemoryRunLedger()
        val runner = VictorTaskerWorkflowRunner(keyRunner(shell, CountingApproval(true)), ledger)
        assertTrue(runner.run(flow(plain, plain), keys, runId = "job-1").succeeded)
        assertTrue(runner.run(flow(plain, plain), keys, runId = "job-1").succeeded)
        assertEquals(listOf("a", "b"), shell.commands)
        runner.run(flow(plain, plain), keys, runId = "job-2")
        assertEquals(4, shell.commands.size)
    }

    @Test fun stepThatMayAlreadyHaveRunIsRefused() {
        val shell = ScriptedShell { _, _ -> true }
        val ledger = InMemoryRunLedger().apply { record(VictorTaskerRunLedger.key("job", 0), VictorTaskerStepState.TIMED_OUT) }
        val result = VictorTaskerWorkflowRunner(keyRunner(shell, CountingApproval(true)), ledger).run(flow(plain), keys, runId = "job")
        assertFalse(result.succeeded)
        assertTrue(result.refused)
        assertTrue(shell.commands.isEmpty())
    }

    @Test fun everyStepIsAuditedAndAuditFailureBlocksTheStep() {
        val shell = ScriptedShell { _, _ -> true }
        val audit = InMemoryAuditSink()
        VictorTaskerWorkflowRunner(keyRunner(shell, CountingApproval(true)), auditSink = audit).run(flow(plain, plain), keys, runId = "r")
        val events = audit.entries.map { it.stepNumber to it.event }
        assertTrue((1 to VictorTaskerStepAudit.Event.STARTED) in events && (1 to VictorTaskerStepAudit.Event.SUCCEEDED) in events)
        assertTrue((2 to VictorTaskerStepAudit.Event.STARTED) in events && (2 to VictorTaskerStepAudit.Event.SUCCEEDED) in events)
        assertEquals(VictorTaskerStepAudit.Event.RUN_FINISHED, audit.entries.last().event)
        assertTrue(audit.entries.all { it.runId == "r" && it.workflowId == "wf" && !it.detail.contains("out-") })

        val broken = object : VictorTaskerAuditSink {
            override fun record(entry: VictorTaskerStepAudit) = false
        }
        val blockedShell = ScriptedShell { _, _ -> true }
        val result = VictorTaskerWorkflowRunner(keyRunner(blockedShell, CountingApproval(true)), auditSink = broken).run(flow(plain), keys)
        assertFalse(result.succeeded)
        assertTrue(blockedShell.commands.isEmpty())
    }

    @Test fun timedOutStepStopsTheRunAndIsNotRetried() {
        val shell = ScriptedShell { _, _ -> true }
        val ledger = InMemoryRunLedger()
        var attempts = 0
        val timer = VictorTaskerStepTimer { _, _, _ ->
            attempts++
            VictorTaskerAttempt.TimedOut
        }
        val result = VictorTaskerWorkflowRunner(keyRunner(shell, CountingApproval(true)), ledger, timer = timer)
            .run(flow(plain.copy(maxAttempts = 3), plain), keys, runId = "t")
        assertFalse(result.succeeded)
        assertEquals(1, attempts)
        assertEquals(VictorTaskerStepState.TIMED_OUT, ledger.state(VictorTaskerRunLedger.key("t", 0)))
        assertTrue(shell.commands.isEmpty())
    }

    @Test fun workflowTimeLimitStopsLaterSteps() {
        val shell = ScriptedShell { _, _ -> true }
        var now = 0L
        val clock = {
            val t = now
            now += 6_000
            t
        }
        val result = VictorTaskerWorkflowRunner(keyRunner(shell, CountingApproval(true)), clock = clock)
            .run(flow(plain, plain, plain, total = 10), keys)
        assertFalse(result.succeeded)
        assertTrue(shell.commands.size < 3)
    }

    @Test fun cancellationBeforeStartRunsNothing() {
        val shell = ScriptedShell { _, _ -> true }
        val result = VictorTaskerWorkflowRunner(keyRunner(shell, CountingApproval(true))).run(flow(plain), keys, isCancelled = { true })
        assertTrue(result.cancelled)
        assertTrue(shell.commands.isEmpty())
    }

    @Test fun approvalArrivingAfterTheTimeLimitDoesNotRunTheCommand() {
        val shell = ScriptedShell { _, _ -> true }
        val approval = CountingApproval(answer = true, delayMillis = 400)
        val runner = keyRunner(shell, approval)
        val key = keys.first()
        val attempt = ThreadStepTimer(pollMillis = 10).attempt(100, { false }) { cancelled -> runner.run(key, cancelled) }
        assertEquals(VictorTaskerAttempt.TimedOut, attempt)
        Thread.sleep(700)
        assertEquals(1, approval.asked.size)
        assertTrue(shell.commands.isEmpty())
    }

    @Test fun ownerCancelDuringApprovalDoesNotRunTheCommand() {
        val shell = ScriptedShell { _, _ -> true }
        val approval = CountingApproval(answer = true, delayMillis = 300)
        val runner = keyRunner(shell, approval)
        var cancel = false
        val start = System.currentTimeMillis()
        val attempt = ThreadStepTimer(pollMillis = 10).attempt(5_000, { cancel || System.currentTimeMillis() - start > 50 }) { c ->
            runner.run(keys.first(), c)
        }
        cancel = true
        assertEquals(VictorTaskerAttempt.Cancelled, attempt)
        Thread.sleep(600)
        assertTrue(shell.commands.isEmpty())
    }
}

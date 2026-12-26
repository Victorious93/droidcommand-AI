package ai.droidcommand.security

import ai.droidcommand.agent.AgentStateMachine
import ai.droidcommand.agent.SecurityLevel
import ai.droidcommand.agent.Tool
import ai.droidcommand.agent.ToolExecutor
import ai.droidcommand.agent.ToolRegistry
import ai.droidcommand.agent.ToolResult
import ai.droidcommand.agent.ToolSpec
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SecureToolExecutorStopTest {
    private class CountingTool : Tool {
        override val spec = ToolSpec(name = "delete-app", description = "d", securityLevel = SecurityLevel.SENSITIVE)
        var invocations = 0
            private set

        override fun execute(input: Map<String, String>): ToolResult {
            invocations++
            return ToolResult.Success("ran")
        }
    }

    @Test
    fun `stopping while an approval is open never runs the tool`() {
        val cancelled = AtomicBoolean(false)
        val entered = CountDownLatch(1)
        val prompt = object : ApprovalPrompt {
            override fun requestApproval(reason: String): Boolean = requestApproval("delete-app", emptyMap(), reason)

            override fun requestApproval(toolName: String, input: Map<String, String>, reason: String): Boolean {
                entered.countDown()
                Thread.sleep(80)
                return true
            }
        }
        val tool = CountingTool()
        val registry = ToolRegistry().apply { register(tool) }
        val stateMachine = AgentStateMachine()
        val audit = InMemoryAuditLog()
        val secure = SecureToolExecutor(
            registry,
            ToolExecutor(registry, stateMachine, sleep = { }),
            stateMachine,
            SecurityPolicyEnforcer(SecurityPolicy()),
            prompt,
            auditLog = audit,
        )
        val worker = Thread {
            secure.run("delete-app", mapOf("package" to "com.example"), isCancelled = { cancelled.get() })
        }
        worker.start()
        assertTrue(entered.await(2, TimeUnit.SECONDS), "approval never opened")
        cancelled.set(true)
        worker.join(2_000)
        assertEquals(0, tool.invocations)
        assertTrue(audit.all().any { it.type == AuditEventType.RUN_STOPPED && it.detail == "Stopped before dispatch" })
        assertTrue(audit.all().none { it.detail.contains("com.example") })
    }

    @Test
    fun `stop just before dispatch runs zero further actions`() {
        val cancelled = AtomicBoolean(true)
        val tool = CountingTool()
        val registry = ToolRegistry().apply { register(tool) }
        val stateMachine = AgentStateMachine()
        val audit = InMemoryAuditLog()
        val secure = SecureToolExecutor(
            registry,
            ToolExecutor(registry, stateMachine, sleep = { }),
            stateMachine,
            SecurityPolicyEnforcer(SecurityPolicy()),
            ApprovalPrompt { true },
            auditLog = audit,
        )
        val result = secure.run("delete-app", mapOf("package" to "com.example"), isCancelled = { cancelled.get() })
        assertIs<ToolResult.Failure>(result)
        assertEquals("Stopped before dispatch", result.reason)
        assertEquals(0, tool.invocations)
        assertEquals(AuditEventType.RUN_STOPPED, audit.all().single().type)
    }
}

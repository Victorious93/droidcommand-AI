package ai.droidcommand.termux

import ai.droidcommand.agent.AgentStateMachine
import ai.droidcommand.agent.PermissionCategory
import ai.droidcommand.agent.ToolExecutor
import ai.droidcommand.agent.ToolRegistry
import ai.droidcommand.agent.ToolResult
import ai.droidcommand.security.ApprovalPrompt
import ai.droidcommand.security.SecureToolExecutor
import ai.droidcommand.security.SecurityPolicy
import ai.droidcommand.security.SecurityPolicyEnforcer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VictorSuiteBuildReadinessToolTest {
    private val input = mapOf("api" to "36", "buildTools" to "36.0.0")
    private val good = """
        {"schema_version":1,"host_arch":"aarch64","requested_api":36,"requested_build_tools":"36.0.0",
        "checks":{"sdk":"present","android_jar":"present","aapt2":"present_elf","d8":"present_script",
        "apksigner":"present_script","zipalign":"present_elf","java":"present_elf","javac":"present_elf"},
        "status":"present_unverified","execution_verified":false}
    """.trimIndent()

    private class RecordingExecutor(
        val result: TermuxExecutionResult,
        val available: Boolean = true,
    ) : TermuxExecutor {
        var command: TermuxCommand? = null
        override fun isAvailable() = available

        override fun execute(command: TermuxCommand, isCancelled: () -> Boolean): TermuxExecutionResult {
            this.command = command
            return result
        }
    }

    @Test
    fun `fixed argument vector and unverified result`() {
        val executor = RecordingExecutor(TermuxExecutionResult.Success(0, good, "", 0))
        val result = assertIs<ToolResult.Success>(VictorSuiteBuildReadinessTool(executor).execute(input))
        assertTrue(result.output.contains("Execution verified: false"))
        assertEquals("python3", executor.command?.executable)
        assertEquals(
            listOf(RunCommandContract.target().usrBin("vsbuild_doctor.py"), "--api", "36", "--build-tools", "36.0.0"),
            executor.command?.args,
        )
    }

    @Test
    fun `invalid input never reaches transport`() {
        val executor = RecordingExecutor(TermuxExecutionResult.Success(0, good, "", 0))
        val tool = VictorSuiteBuildReadinessTool(executor)
        assertIs<ToolResult.Failure>(tool.execute(input + ("buildTools" to "36.0.0; echo bad")))
        assertIs<ToolResult.Failure>(tool.execute(input + ("sdk" to "/tmp")))
        assertIs<ToolResult.Failure>(tool.execute(input - "api"))
        assertNull(executor.command)
    }

    @Test
    fun `missing prerequisites are a valid diagnostic`() {
        val bad = good.replace("\"aapt2\":\"present_elf\"", "\"aapt2\":\"architecture_mismatch\"")
            .replace("present_unverified", "prerequisites_missing_or_incompatible")
        val executor = RecordingExecutor(TermuxExecutionResult.Success(1, bad, "", 0))
        val result = assertIs<ToolResult.Success>(VictorSuiteBuildReadinessTool(executor).execute(input))
        assertTrue(result.output.contains("aapt2: architecture_mismatch"))
    }

    @Test
    fun `reject contradictory exit codes and invalid reports`() {
        for (response in listOf(
            TermuxExecutionResult.Success(1, good, "", 0),
            TermuxExecutionResult.Success(0, "invalid", "", 0),
            TermuxExecutionResult.Success(2, good, "", 0),
            TermuxExecutionResult.Failure("transport error"),
        )) {
            assertIs<ToolResult.Failure>(VictorSuiteBuildReadinessTool(RecordingExecutor(response)).execute(input))
        }
    }

    @Test
    fun `unavailable transport never executes`() {
        val executor = RecordingExecutor(TermuxExecutionResult.Success(0, good, "", 0), false)
        assertIs<ToolResult.Failure>(VictorSuiteBuildReadinessTool(executor).execute(input))
        assertNull(executor.command)
    }

    @Test
    fun `denied approval never executes`() {
        val executor = RecordingExecutor(TermuxExecutionResult.Success(0, good, "", 0))
        val registry = ToolRegistry().apply { register(VictorSuiteBuildReadinessTool(executor)) }
        val state = AgentStateMachine()
        val delegate = ToolExecutor(registry, state, sleep = { })
        val policy = SecurityPolicy(grantedCategories = setOf(PermissionCategory.TERMINAL))
        val secure = SecureToolExecutor(registry, delegate, state, SecurityPolicyEnforcer(policy), ApprovalPrompt { false })
        assertIs<ToolResult.Failure>(secure.run("victorsuite_build_readiness", input))
        assertNull(executor.command)
    }
}

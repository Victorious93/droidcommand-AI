package ai.droidcommand.root

import ai.droidcommand.agent.AgentStateMachine
import ai.droidcommand.agent.PermissionCategory
import ai.droidcommand.agent.SecurityLevel
import ai.droidcommand.agent.ToolExecutor
import ai.droidcommand.agent.ToolRegistry
import ai.droidcommand.agent.ToolResult
import ai.droidcommand.security.ApprovalPrompt
import ai.droidcommand.security.SecureToolExecutor
import ai.droidcommand.security.SecurityPolicy
import ai.droidcommand.security.SecurityPolicyEnforcer
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Uses fake `su` shell scripts (no real root manager here), so on-device
 * behaviour is NOT RUNTIME VERIFIED. The gate itself is core-security's.
 */
class DetectRootClientToolTest {
    private lateinit var tempDir: File

    @BeforeTest
    fun setUp() {
        tempDir = createTempDirectory("detect-root-client-tool-test").toFile()
    }

    @AfterTest
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private fun fakeSu(body: String): String {
        val file = File(tempDir, "su")
        file.writeText("#!/bin/sh\n$body\n")
        file.setExecutable(true)
        return file.absolutePath
    }

    private fun tool(su: String) = DetectRootClientTool(SuClientDetector(suExecutable = su))

    @Test
    fun `spec sits behind the root gate`() {
        val spec = DetectRootClientTool().spec
        assertEquals("detect_root_client", spec.name)
        assertTrue(spec.requiresRoot)
        assertEquals(SecurityLevel.ROOT, spec.securityLevel)
        assertEquals(PermissionCategory.ROOT, spec.permissionCategory)
        assertTrue(spec.requiresConfirmation)
    }

    @Test
    fun `reports a recognized family with its numeric version`() {
        val result = assertIs<ToolResult.Success>(tool(fakeSu("echo '27.0:MAGISKSU'")).execute(emptyMap()))
        assertTrue(result.output.contains("Magisk 27.0"))
        assertTrue(result.output.contains("does not prove root access works"))
    }

    @Test
    fun `reports an unrecognized reply as unrecognized without echoing it`() {
        val result = assertIs<ToolResult.Success>(tool(fakeSu("echo 'secret-token-123'")).execute(emptyMap()))
        assertTrue(result.output.contains(SuClientFamily.UNKNOWN.label))
        assertFalse(result.output.contains("secret-token-123"))
    }

    @Test
    fun `a failing or missing su is a failure`() {
        assertIs<ToolResult.Failure>(tool(fakeSu("exit 1")).execute(emptyMap()))
        assertIs<ToolResult.Failure>(tool(File(tempDir, "missing").absolutePath).execute(emptyMap()))
    }

    @Test
    fun `input is ignored and cannot change what runs`() {
        val su = fakeSu("echo '1.0.3:KernelSU'")
        val result = tool(su).execute(mapOf("executable" to "rm", "args" to "-rf /"))
        assertIs<ToolResult.Success>(result)
        assertTrue(result.output.contains(SuClientFamily.KERNELSU.label))
    }

    private fun secure(su: String, policy: SecurityPolicy, prompt: ApprovalPrompt): SecureToolExecutor {
        val registry = ToolRegistry().apply { register(tool(su)) }
        val stateMachine = AgentStateMachine()
        val delegate = ToolExecutor(registry, stateMachine, sleep = { })
        return SecureToolExecutor(registry, delegate, stateMachine, SecurityPolicyEnforcer(policy), prompt)
    }

    @Test
    fun `root switched off denies without prompting or running su`() {
        val marker = File(tempDir, "ran")
        val su = fakeSu("echo ran > '${marker.absolutePath}'; echo '27.0:MAGISKSU'")
        var prompts = 0
        val result = secure(
            su,
            SecurityPolicy(rootEnabled = false, rootAvailable = { true }),
            ApprovalPrompt {
                prompts++
                true
            },
        ).run("detect_root_client", emptyMap())
        assertIs<ToolResult.Failure>(result)
        assertEquals(0, prompts)
        assertFalse(marker.exists())
    }

    @Test
    fun `owner denial does not run su`() {
        val marker = File(tempDir, "ran")
        val su = fakeSu("echo ran > '${marker.absolutePath}'; echo '27.0:MAGISKSU'")
        val result = secure(
            su,
            SecurityPolicy(rootEnabled = true, rootAvailable = { true }, grantedCategories = setOf(PermissionCategory.ROOT)),
            ApprovalPrompt { false },
        ).run("detect_root_client", emptyMap())
        assertIs<ToolResult.Failure>(result)
        assertFalse(marker.exists())
    }

    @Test
    fun `approved run reaches su`() {
        val su = fakeSu("echo '11039:APatch'")
        val result = secure(
            su,
            SecurityPolicy(rootEnabled = true, rootAvailable = { true }, grantedCategories = setOf(PermissionCategory.ROOT)),
            ApprovalPrompt { true },
        ).run("detect_root_client", emptyMap())
        val ok = assertIs<ToolResult.Success>(result)
        assertTrue(ok.output.contains("APatch 11039"))
    }
}

class DetectRootClientToolReasonTest {
    @Test fun anotherCheckCanBePluggedInAndItsReasonIsShown() {
        val tool = DetectRootClientTool(SuClientCheck { SuClientReport(SuClientFamily.UNAVAILABLE, null, "it was declined in VictorSuite") })
        val r = tool.execute(emptyMap())
        kotlin.test.assertIs<ai.droidcommand.agent.ToolResult.Failure>(r)
        kotlin.test.assertTrue(r.reason.contains("it was declined in VictorSuite"))
        val ok = DetectRootClientTool(SuClientCheck { parseSuClientResponse("27.0:MAGISKSU") }).execute(emptyMap())
        kotlin.test.assertIs<ai.droidcommand.agent.ToolResult.Success>(ok)
    }
}

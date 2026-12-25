package ai.droidcommand.cli

import ai.droidcommand.agent.ToolResult
import ai.droidcommand.security.ApprovalPrompt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DetectRootClientWiringTest {
    @Test fun `detect_root_client is listed`() {
        assertTrue(buildSession(device = null).registry.list().any { it.name == "detect_root_client" })
    }

    @Test fun `the CLI never grants root so the tool is refused without asking and su is not run`() {
        var asks = 0
        val prompt = object : ApprovalPrompt {
            override fun requestApproval(reason: String): Boolean {
                asks++
                return true
            }
        }
        val session = buildSession(prompt, device = null).session
        val result = session.runPilotInstruction("detect_root_client", emptyMap())
        assertIs<ToolResult.Failure>(result)
        assertEquals(0, asks)
    }
}

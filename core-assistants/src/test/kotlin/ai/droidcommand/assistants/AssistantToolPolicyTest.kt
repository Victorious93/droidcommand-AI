package ai.droidcommand.assistants

import ai.droidcommand.agent.ToolResult
import ai.droidcommand.agent.ToolRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class AssistantToolPolicyTest {
    private val appAllowed = setOf("notes_save", "web_search", "shell")

    @Test
    fun `the default assistant does not restrict tools`() {
        val assistant = DefaultAssistants.builtIn()
        assertFalse(AssistantToolPolicy.restricts(assistant))
        assertEquals(appAllowed, AssistantToolPolicy.narrow(assistant.allowedTools, appAllowed))
    }

    @Test
    fun `an assistant can never gain a tool the app does not allow`() {
        val requested = setOf("notes_save", "root_shell", "secret_tool", "web_search")
        val narrowed = AssistantToolPolicy.narrow(requested, appAllowed)
        assertEquals(setOf("notes_save", "web_search"), narrowed)
        assertFalse("root_shell" in narrowed)
        assertFalse("secret_tool" in narrowed)
        assertTrue(narrowed.all { it in appAllowed })
    }

    @Test
    fun `new tools from other features still cannot be widened by an assistant`() {
        val appAllowed = setOf("notes_save", "screen_tap", "replay_recording", "flashlight")
        val requested = setOf("screen_tap", "replay_recording", "flashlight", "secret_tool", "root_shell")
        val narrowed = AssistantToolPolicy.narrow(requested, appAllowed)
        assertEquals(setOf("screen_tap", "replay_recording", "flashlight"), narrowed)
        assertFalse("secret_tool" in narrowed)
        assertFalse("root_shell" in narrowed)
        assertTrue(narrowed.all { it in appAllowed })
        assertEquals(emptySet(), AssistantToolPolicy.narrow(emptySet(), appAllowed))
    }

    @Test
    fun `an empty assistant allow-list offers no tools`() {
        assertEquals(emptySet(), AssistantToolPolicy.narrow(emptySet(), appAllowed))
    }

    @Test
    fun `a tool not on the assistant list is refused without calling the delegate`() {
        val probe = ProbeRunner()
        val runner = NarrowingToolRunner(probe, setOf("notes_save"))
        val result = runner.run("shell", emptyMap())
        val failure = assertIs<ToolResult.Failure>(result)
        assertTrue(failure.reason.contains("shell"))
        assertTrue(failure.reason.contains("not allowed for this assistant"))
        assertEquals(emptyList(), probe.called)
    }

    @Test
    fun `an allowed tool is passed to the delegate unchanged`() {
        val probe = ProbeRunner()
        val runner = NarrowingToolRunner(probe, setOf("notes_save"))
        val result = runner.run("notes_save", mapOf("q" to "1"))
        assertEquals(ToolResult.Success("ok:notes_save"), result)
        assertEquals(listOf("notes_save"), probe.called)
    }

    @Test
    fun `skills can only be names the app already has enabled`() {
        val enabled = setOf("summarize", "review")
        assertEquals(setOf("summarize"), AssistantToolPolicy.skills(setOf("summarize", "unknown"), enabled))
        assertEquals(enabled, AssistantToolPolicy.skills(null, enabled))
        assertEquals(emptySet(), AssistantToolPolicy.skills(emptySet(), enabled))
    }

    private class ProbeRunner : ToolRunner {
        val called = mutableListOf<String>()

        override fun run(
            toolName: String,
            input: Map<String, String>,
            retryPolicy: ai.droidcommand.agent.RetryPolicy,
            isCancelled: () -> Boolean,
            mode: ai.droidcommand.agent.AgentMode?,
            initiator: ai.droidcommand.agent.Initiator?,
            grantId: String?,
        ): ToolResult {
            called += toolName
            return ToolResult.Success("ok:$toolName")
        }
    }
}

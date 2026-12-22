package ai.droidcommand.llm.litert

import ai.droidcommand.agent.Message
import ai.droidcommand.agent.Role
import ai.droidcommand.agent.ToolCallRequest
import ai.droidcommand.agent.ToolSpec
import ai.droidcommand.llm.LlmRequest
import ai.droidcommand.llm.LlmResponse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Helper-bot tools on the faster engine (plan R1 step 2): off by default, the <tool_call> text format, parsed strictly. */
class LiteRtToolsTest {
    private val record = LiteRtModelRecord(
        id = "litert-0123456789abcdef",
        displayName = "Qwen",
        fileName = "qwen.litertlm",
        sha256 = "ab".repeat(32),
        sizeBytes = 8L,
        importedAtMillis = 1L,
        path = "/tmp/qwen.litertlm",
    )
    private val clock = ToolSpec("clock.now", "The time now")

    /** Replies with [tokens] and remembers what it was asked. */
    private class Scripted(private val tokens: List<String>) : LiteRtEngine {
        override val backend = LiteRtBackendKind.CPU
        var systemPrompt: String? = null
        var messages: List<Message> = emptyList()
        override fun load() = Unit
        override fun generate(
            systemPrompt: String?,
            messages: List<Message>,
            maxTokens: Int,
            temperature: Double?,
            cancelled: () -> Boolean,
            onToken: (String) -> Boolean,
        ) {
            this.systemPrompt = systemPrompt
            this.messages = messages
            for (t in tokens) if (cancelled() || !onToken(t)) return
        }
        override fun close() = Unit
    }

    private fun provider(engine: Scripted, allowed: Boolean) =
        LiteRtLlmProvider(record, LiteRtBackendKind.CPU, LiteRtDeviceCapabilities(), engineFor = { _, _ -> engine }, toolsAllowed = { allowed })

    private fun ask(tools: List<ToolSpec>, messages: List<Message> = listOf(Message(Role.USER, "what time is it?"))) =
        LlmRequest(systemPrompt = "Be brief.", messages = messages, tools = tools)

    @Test
    fun `tools stay off until the owner turns them on`() {
        val engine = Scripted(listOf("hi"))
        val off = provider(engine, allowed = false)
        assertFalse(off.toolSupport().supported)
        assertEquals(LiteRtLlmProvider.TOOLS_NOTICE, off.toolSupport().reason)
        assertIs<LlmResponse.Error>(off.complete(ask(listOf(clock))))
        assertTrue(provider(engine, allowed = true).toolSupport().supported)
        // A failing switch reads as off.
        val broken = LiteRtLlmProvider(record, LiteRtBackendKind.CPU, LiteRtDeviceCapabilities(), engineFor = { _, _ -> engine }, toolsAllowed = { error("x") })
        assertFalse(broken.toolSupport().supported)
    }

    @Test
    fun `a well-formed call comes back as a tool call and is never shown as text`() {
        val engine = Scripted(listOf("<tool_", "call>\n{\"name\": \"clock.now\", ", "\"arguments\": {\"zone\": \"UTC\"}}\n</tool_call>"))
        val shown = StringBuilder()
        val reply = provider(engine, allowed = true).stream(ask(listOf(clock)), { false }, {}) { shown.append(it) }
        val call = assertIs<LlmResponse.ToolCall>(reply)
        assertEquals("clock.now", call.toolName)
        assertEquals(mapOf("zone" to "UTC"), call.input)
        assertEquals("", shown.toString())
        assertTrue(engine.systemPrompt!!.startsWith("Be brief."), engine.systemPrompt)
        assertTrue(engine.systemPrompt!!.contains("<tools>") && engine.systemPrompt!!.contains("clock.now"), engine.systemPrompt)
    }

    @Test
    fun `ordinary text is streamed as usual while tools are offered`() {
        val engine = Scripted(listOf("It is ", "noon."))
        val shown = StringBuilder()
        val reply = provider(engine, allowed = true).stream(ask(listOf(clock)), { false }, {}) { shown.append(it) }
        assertEquals("It is noon.", assertIs<LlmResponse.Text>(reply).content)
        assertEquals("It is noon.", shown.toString())
    }

    @Test
    fun `a malformed or unknown call runs nothing`() {
        val unknown = Scripted(listOf("<tool_call>{\"name\": \"files.delete\", \"arguments\": {}}</tool_call>"))
        assertIs<LlmResponse.Error>(provider(unknown, allowed = true).complete(ask(listOf(clock))))
        val cut = Scripted(listOf("<tool_call>{\"name\": \"clock.now\""))
        assertIs<LlmResponse.Error>(provider(cut, allowed = true).complete(ask(listOf(clock))))
        val badName = Scripted(listOf("ok"))
        assertIs<LlmResponse.Error>(provider(badName, allowed = true).complete(ask(listOf(ToolSpec("bad name!", "x")))))
    }

    @Test
    fun `earlier calls and results are sent back as plain turns`() {
        val engine = Scripted(listOf("Noon."))
        val history = listOf(
            Message(Role.USER, "what time is it?"),
            Message(Role.ASSISTANT, "", toolCalls = listOf(ToolCallRequest("c1", "clock.now", "{}"))),
            Message(Role.TOOL, "12:00", toolCallId = "c1"),
        )
        provider(engine, allowed = true).complete(ask(listOf(clock), history))
        assertEquals(listOf(Role.USER, Role.ASSISTANT, Role.USER), engine.messages.map { it.role })
        assertTrue(engine.messages[1].content.contains("<tool_call>"))
        assertTrue(engine.messages[2].content.contains("<tool_response>\n12:00\n</tool_response>"))
    }

    @Test
    fun `resources pass the switch to the provider`() {
        var on = false
        val engine = Scripted(listOf("x"))
        val resources = LiteRtProviderResources(
            enabled = { true },
            model = { record },
            preferredBackend = { LiteRtBackendKind.CPU },
            capabilities = { LiteRtDeviceCapabilities() },
            engineFor = { _, _ -> engine },
            toolsEnabled = { on },
        )
        val p = resources.providerOrNull(record.id)!!
        assertFalse(p.toolSupport().supported)
        on = true
        assertTrue(p.toolSupport().supported)
    }
}

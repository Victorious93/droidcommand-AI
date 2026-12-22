package ai.droidcommand.app.ui.chat

import ai.droidcommand.agent.AgentMode
import ai.droidcommand.agent.Initiator
import ai.droidcommand.agent.RetryPolicy
import ai.droidcommand.agent.ToolResult
import ai.droidcommand.agent.ToolRunner
import ai.droidcommand.llm.OnDeviceStage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

class ChatStatusLineTest {
    private fun line(sending: Boolean = true, streaming: String = "", step: String? = null, approval: Boolean = false) =
        ChatStatusLine.text(sending, streaming, step, approval, idle = "Claude · claude-sonnet")

    @Test
    fun `idle shows the assistant line, even if an old step or dialog is still set`() {
        assertEquals("Claude · claude-sonnet", line(sending = false))
        assertEquals("Claude · claude-sonnet", line(sending = false, step = "shell", approval = true))
    }

    @Test
    fun `stages of one turn`() {
        assertEquals("Thinking…", line())
        assertEquals("Writing…", line(streaming = "Hel"))
        assertEquals("Working: screen tap text", line(step = "screen.tap_text"))
        assertEquals("Waiting for you", line(step = "shell", approval = true))
    }

    @Test
    fun `a running tool outranks reply text, and a dialog without a tool of this chat is not counted`() {
        assertEquals("Working: shell", line(streaming = "partial", step = "shell"))
        assertEquals("Thinking…", line(approval = true))
    }

    @Test
    fun `on-device stages, with time left once the model has been measured`() {
        fun local(stage: OnDeviceStage?, streaming: String = "") =
            ChatStatusLine.text(true, streaming, null, false, idle = "idle", localStage = stage)
        assertEquals("Loading the model…", local(OnDeviceStage.Loading))
        assertEquals("Reading your message…", local(OnDeviceStage.Reading(null)))
        assertEquals("Reading your message, about 12 s left", local(OnDeviceStage.Reading(12)))
        assertEquals("Reading your message, about 2 min left", local(OnDeviceStage.Reading(61)))
        assertEquals("Writing…", local(OnDeviceStage.Writing))
        assertEquals("Writing…", local(OnDeviceStage.Reading(5), streaming = "Hi"))
        assertEquals("idle", ChatStatusLine.text(false, "", null, false, "idle", OnDeviceStage.Loading))
    }

    @Test
    fun `a running tool still outranks an on-device stage`() {
        assertEquals("Working: shell", ChatStatusLine.text(true, "", "shell", false, "idle", OnDeviceStage.Writing))
    }

    @Test
    fun `tool labels are plain words and bounded`() {
        assertEquals("a tool", ChatStatusLine.toolLabel(" ._ "))
        assertEquals(40, ChatStatusLine.toolLabel("x".repeat(100)).length)
    }

    private class Recording(private val result: ToolResult? = null, private val error: Throwable? = null) : ToolRunner {
        val calls = mutableListOf<String>()
        override fun run(
            toolName: String,
            input: Map<String, String>,
            retryPolicy: RetryPolicy,
            isCancelled: () -> Boolean,
            mode: AgentMode?,
            initiator: Initiator?,
            grantId: String?,
        ): ToolResult {
            calls += "$toolName:$input"
            error?.let { throw it }
            return result!!
        }
    }

    @Test
    fun `step runner reports start and end and returns the delegate's result unchanged`() {
        val result = ToolResult.Success("done")
        val delegate = Recording(result)
        val steps = mutableListOf<String?>()
        val returned = ChatStepToolRunner(delegate) { steps += it }.run("shell", mapOf("cmd" to "ls"))
        assertSame(result, returned)
        assertEquals(listOf("shell:{cmd=ls}"), delegate.calls)
        assertEquals(listOf("shell", null), steps)
    }

    @Test
    fun `step runner clears the step when the tool throws and a failing listener changes nothing`() {
        val steps = mutableListOf<String?>()
        assertFailsWith<IllegalStateException> {
            ChatStepToolRunner(Recording(error = IllegalStateException("boom"))) { steps += it }.run("shell", emptyMap())
        }
        assertEquals(listOf("shell", null), steps)

        val result = ToolResult.Success("ok")
        assertSame(result, ChatStepToolRunner(Recording(result)) { error("listener broke") }.run("shell", emptyMap()))
    }

    @Test
    fun `step runner reports how each tool ended, and a thrown tool counts as not done`() {
        val outcomes = mutableListOf<ToolStepOutcome>()
        ChatStepToolRunner(Recording(ToolResult.Success("ok")), onOutcome = { outcomes += it }) {}.run("shell", emptyMap())
        ChatStepToolRunner(Recording(ToolResult.Failure("Denied by you")), onOutcome = { outcomes += it }) {}.run("screen.tap", emptyMap())
        assertFailsWith<IllegalStateException> {
            ChatStepToolRunner(Recording(error = IllegalStateException("boom")), onOutcome = { outcomes += it }) {}.run("files.move", emptyMap())
        }
        assertEquals(
            listOf(
                ToolStepOutcome("shell", ToolStepOutcome.Kind.DONE),
                ToolStepOutcome("screen.tap", ToolStepOutcome.Kind.NOT_DONE, "Denied by you"),
                ToolStepOutcome("files.move", ToolStepOutcome.Kind.NOT_DONE, "IllegalStateException"),
            ),
            outcomes,
        )
        val result = ToolResult.Failure("no")
        assertSame(result, ChatStepToolRunner(Recording(result), onOutcome = { error("listener broke") }) {}.run("shell", emptyMap()))
    }

    @Test
    fun `outcome kinds follow the tool result`() {
        assertEquals(ToolStepOutcome.Kind.DONE, ToolStepOutcome.of("a", ToolResult.Success("x")).kind)
        assertEquals(ToolStepOutcome("a", ToolStepOutcome.Kind.PARTLY_DONE, "2 of 5"), ToolStepOutcome.of("a", ToolResult.Partial("x", "2 of 5")))
        assertEquals(ToolStepOutcome("a", ToolStepOutcome.Kind.NOT_DONE, "odd state"), ToolStepOutcome.of("a", ToolResult.Unexpected("odd state")))
        assertEquals(ToolStepOutcome("a", ToolStepOutcome.Kind.NOT_DONE, "nope"), ToolStepOutcome.of("a", ToolResult.Failure("nope")))
    }

    @Test
    fun `only steps that did not fully happen get a line, with a short reason`() {
        val lines = ChatStepOutcomes.lines(
            listOf(
                ToolStepOutcome("shell", ToolStepOutcome.Kind.DONE),
                ToolStepOutcome("screen.tap_text", ToolStepOutcome.Kind.NOT_DONE, "Denied   by\nyou"),
                ToolStepOutcome("files.copy", ToolStepOutcome.Kind.PARTLY_DONE, "3 of 5 copied"),
                ToolStepOutcome("sms.draft", ToolStepOutcome.Kind.NOT_DONE, "  "),
                ToolStepOutcome("web", ToolStepOutcome.Kind.NOT_DONE, "x".repeat(200)),
            ),
        )
        assertEquals(
            listOf(
                "Not done: screen tap text (Denied by you)",
                "Partly done: files copy (3 of 5 copied)",
                "Not done: sms draft",
                "Not done: web (${"x".repeat(80)})",
            ),
            lines,
        )
        assertEquals(emptyList<String>(), ChatStepOutcomes.lines(listOf(ToolStepOutcome("shell", ToolStepOutcome.Kind.DONE))))
    }
}

package ai.droidcommand.app.ui.chat

import ai.droidcommand.agent.AgentMode
import ai.droidcommand.agent.Initiator
import ai.droidcommand.agent.RetryPolicy
import ai.droidcommand.agent.ToolResult
import ai.droidcommand.agent.ToolRunner

/**
 * What Chat's header says while a message is being answered (Victorious Framework, 2026-12-21; plan in
 * `docs/RIVAL_FEATURE_PLAN.md` R3 step 2). It replaces the single "Thinking…" with the stage the turn is in:
 *
 * - **Thinking…** — sent, nothing back yet.
 * - **Writing…** — reply text is arriving.
 * - **Working: <tool>** — the model asked for a tool and it is running.
 * - **Waiting for you** — that tool is held on the approval dialog.
 *
 * A pure function so it runs in a JVM test. When nothing is being sent the header shows [idle] (the assistant and
 * model line), exactly as before.
 */
internal object ChatStatusLine {
    const val THINKING = "Thinking…"
    const val WRITING = "Writing…"
    const val WAITING = "Waiting for you"

    fun text(sending: Boolean, streaming: String, toolStep: String?, approvalOpen: Boolean, idle: String): String = when {
        !sending -> idle
        toolStep != null && approvalOpen -> WAITING
        toolStep != null -> "Working: ${toolLabel(toolStep)}"
        streaming.isNotEmpty() -> WRITING
        else -> THINKING
    }

    /** A tool's registry name in plain words, for example `screen.tap_text` → "screen tap text". */
    fun toolLabel(toolName: String): String {
        val words = toolName.replace('_', ' ').replace('.', ' ').replace(Regex("\\s+"), " ").trim()
        return if (words.isEmpty()) "a tool" else words.take(MAX_LABEL)
    }

    private const val MAX_LABEL = 40
}

/**
 * Tells Chat which tool is running, and otherwise behaves exactly like [delegate]: same arguments, same result, same
 * exceptions. A failure in [onStep] is swallowed, so showing the status can never change what a tool does.
 * [onStep] gets the tool name when the call starts and null when it ends.
 */
internal class ChatStepToolRunner(
    private val delegate: ToolRunner,
    private val onStep: (String?) -> Unit,
) : ToolRunner {
    override fun run(
        toolName: String,
        input: Map<String, String>,
        retryPolicy: RetryPolicy,
        isCancelled: () -> Boolean,
        mode: AgentMode?,
        initiator: Initiator?,
        grantId: String?,
    ): ToolResult {
        runCatching { onStep(toolName) }
        try {
            return delegate.run(toolName, input, retryPolicy, isCancelled, mode, initiator, grantId)
        } finally {
            runCatching { onStep(null) }
        }
    }
}

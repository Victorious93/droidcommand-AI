package ai.droidcommand.app.ui.chat

import ai.droidcommand.agent.AgentMode
import ai.droidcommand.agent.Initiator
import ai.droidcommand.agent.RetryPolicy
import ai.droidcommand.agent.ToolResult
import ai.droidcommand.agent.ToolRunner
import ai.droidcommand.llm.OnDeviceStage

/**
 * What Chat's header says while a message is being answered (Victorious Framework, 2026-12-21; plan in
 * `docs/RIVAL_FEATURE_PLAN.md` R3 step 2). It replaces the single "Thinking…" with the stage the turn is in:
 *
 * - **Thinking…** — sent, nothing back yet.
 * - **Loading the model…** / **Reading your message, about 12 s left** — an on-device model's cold start and prompt
 *   reading ([OnDeviceStage]; plan R1 step 1). The time left appears once this model has answered once in this session.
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
    const val LOADING = "Loading the model…"
    const val READING = "Reading your message…"

    fun text(
        sending: Boolean,
        streaming: String,
        toolStep: String?,
        approvalOpen: Boolean,
        idle: String,
        localStage: OnDeviceStage? = null,
    ): String = when {
        !sending -> idle
        toolStep != null && approvalOpen -> WAITING
        toolStep != null -> "Working: ${toolLabel(toolStep)}"
        streaming.isNotEmpty() -> WRITING
        localStage == OnDeviceStage.Loading -> LOADING
        localStage is OnDeviceStage.Reading -> reading(localStage.secondsLeft)
        localStage == OnDeviceStage.Writing -> WRITING
        else -> THINKING
    }

    /** "Reading your message…", with the time left when there is an estimate. */
    fun reading(secondsLeft: Int?): String = when {
        secondsLeft == null || secondsLeft <= 0 -> READING
        secondsLeft < 60 -> "Reading your message, about $secondsLeft s left"
        else -> "Reading your message, about ${(secondsLeft + 59) / 60} min left"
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

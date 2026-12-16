package ai.droidcommand.assistants

import ai.droidcommand.agent.AgentMode
import ai.droidcommand.agent.Initiator
import ai.droidcommand.agent.RetryPolicy
import ai.droidcommand.agent.ToolResult
import ai.droidcommand.agent.ToolRunner
import ai.droidcommand.agent.ToolSpec

/**
 * An assistant can only *narrow* the tools Chat already offers. It cannot
 * invent a name the app does not have, cannot turn a denied tool on, and
 * cannot skip approval: every name that survives this check still goes
 * through the existing [ToolRunner] (SecureToolExecutor / approvals).
 *
 * [CustomAssistant.allowedTools] null = do not change Chat's current tool
 * access (the built-in default). Empty = chat-only. Non-empty = intersection
 * with [appAllowed].
 */
object AssistantToolPolicy {
    fun narrow(requested: Set<String>?, appAllowed: Set<String>): Set<String> {
        if (requested == null) return appAllowed
        return requested.filter { it in appAllowed }.toSet()
    }

    /** True when this assistant should wrap the Chat tool runner. */
    fun restricts(assistant: CustomAssistant): Boolean = assistant.allowedTools != null

    fun offered(appTools: List<ToolSpec>, allowedNow: Set<String>): List<ToolSpec> =
        appTools.filter { it.name in allowedNow }

    fun skills(requested: Set<String>?, appEnabled: Set<String>): Set<String> {
        if (requested == null) return appEnabled
        return requested.filter { it in appEnabled }.toSet()
    }
}

/**
 * Refuses tools not on [allowedTools] without calling [delegate]. Allowed
 * names still go through [delegate] unchanged (approvals, rate limits, and
 * safety gates stay in force). An empty allow-list refuses every tool.
 */
class NarrowingToolRunner(
    private val delegate: ToolRunner,
    private val allowedTools: Set<String>,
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
        if (toolName !in allowedTools) {
            return ToolResult.Failure("Tool '$toolName' is not allowed for this assistant")
        }
        return delegate.run(toolName, input, retryPolicy, isCancelled, mode, initiator, grantId)
    }
}

package ai.droidcommand.llm

import ai.droidcommand.agent.memory.SensitiveContentClassifier

/**
 * Always-on scrub applied immediately before a prompt, tool payload, or [LlmRequest]
 * is dispatched to any model (primary or fallback) or written to a log.
 *
 * Password values, API/auth tokens, one-time codes, and financial details are
 * replaced with [SensitiveContentClassifier.MASK]. This is not a user switch.
 */
object ModelInputGuard {
    const val MASK = SensitiveContentClassifier.MASK

    fun protectText(text: String): String = SensitiveContentClassifier.redactSecrets(text)

    fun protectPayload(input: Map<String, String>): Map<String, String> =
        SensitiveContentClassifier.protectPayload(input)

    fun protect(request: LlmRequest): LlmRequest = request.copy(
        systemPrompt = request.systemPrompt?.let(::protectText),
        messages = request.messages.map { message ->
            message.copy(
                content = protectText(message.content),
                toolCalls = message.toolCalls.map { call ->
                    call.copy(argumentsJson = protectText(call.argumentsJson))
                },
            )
        },
    )

    fun protectFields(fields: Map<String, String>): Map<String, String> =
        fields.mapValues { (_, value) -> protectText(value) }
}

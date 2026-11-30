package ai.droidcommand.fleet.worker

import ai.droidcommand.agent.Initiator
import ai.droidcommand.agent.SecurityLevel
import ai.droidcommand.agent.Tool
import ai.droidcommand.agent.ToolResult
import ai.droidcommand.agent.ToolSpec
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/**
 * Cancellation belongs to the running Fleet attempt, never to a global AI provider. The worker
 * installs the predicate on the executing thread for the duration of its policy-controlled tool
 * call, so local llama.cpp generation can poll it on every streamed token.
 */
object FleetCancellationScope {
    private val active = ThreadLocal<(() -> Boolean)?>()

    fun isCancelled(): Boolean = active.get()?.invoke() == true

    fun <T> within(cancelled: () -> Boolean, block: () -> T): T {
        val previous = active.get()
        active.set(cancelled)
        return try {
            block()
        } finally {
            if (previous == null) active.remove() else active.set(previous)
        }
    }
}

/**
 * Adapter supplied by DroidCommand's existing, shared on-device GGUF model pool.
 * This interface does not load a second model or make any network request.
 */
fun interface FleetLocalInference {
    fun generate(modelId: String, prompt: String, maxOutputTokens: Int, cancelled: () -> Boolean): String
}

/**
 * Owner-approved remote inference only. This operation is deliberately NOT registered by
 * default: an Android runtime must first prove an installed local model and expose this via
 * its live capability probe. Fleet pairing by itself never grants inference access.
 */
class FleetInferenceOperation(private val inference: FleetLocalInference) : FleetOperation {
    override val op: String = "inference.run"
    override val marksExecution: Boolean = true

    // Sensitive jobs always require a distinct on-device confirmation; no batch exemptions.
    override val batchable: Boolean = false

    override fun prepare(ctx: JobContext): Map<String, String> {
        require(ctx.inputs.isEmpty()) { "inference.run does not accept file artifacts" }
        val modelId = (ctx.args["model_id"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: throw IllegalArgumentException("model_id must be a string")
        val prompt = (ctx.args["prompt"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: throw IllegalArgumentException("prompt must be a string")
        val rawMax = ctx.args["max_tokens"]
        val maxTokens = if (rawMax == null) {
            DEFAULT_MAX_TOKENS
        } else {
            (rawMax as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
                ?: throw IllegalArgumentException("max_tokens must be an integer")
        }
        validate(modelId, prompt, maxTokens)
        return mapOf("model_id" to modelId, "prompt" to prompt, "max_tokens" to maxTokens.toString())
    }

    override fun tool(): Tool = object : Tool {
        override val spec = ToolSpec(
            name = toolName,
            description = "Run an approved prompt using one already-imported local GGUF model; response goes to the paired Fleet coordinator.",
            requiredPermissions = emptySet(),
            requiresRoot = false,
            securityLevel = SecurityLevel.SENSITIVE,
            requiresConfirmation = true,
            requiredInitiator = setOf(Initiator.REMOTE),
        )

        override fun execute(input: Map<String, String>): ToolResult {
            val modelId = input["model_id"] ?: return ToolResult.Failure("model_id missing")
            val prompt = input["prompt"] ?: return ToolResult.Failure("prompt missing")
            val maxTokens = input["max_tokens"]?.toIntOrNull()
                ?: return ToolResult.Failure("max_tokens missing or invalid")
            val problem = runCatching { validate(modelId, prompt, maxTokens) }.exceptionOrNull()
            if (problem != null) return ToolResult.Failure(problem.message ?: "Invalid inference request")
            if (FleetCancellationScope.isCancelled()) return ToolResult.Failure("cancelled")
            ExecutionMarker.mark()
            return try {
                val result = inference.generate(modelId, prompt, maxTokens, FleetCancellationScope::isCancelled)
                if (FleetCancellationScope.isCancelled()) {
                    ToolResult.Failure("cancelled")
                } else {
                    ToolResult.Success(result)
                }
            } catch (e: Exception) {
                ToolResult.Failure(if (FleetCancellationScope.isCancelled()) "cancelled" else (e.message ?: "Local inference failed").take(300))
            }
        }
    }

    override fun result(ctx: JobContext, toolOutput: String): JsonObject = buildJsonObject {
        put("output", toolOutput.take(MAX_RESULT_CHARS))
        put("truncated", toolOutput.length > MAX_RESULT_CHARS)
    }

    private fun validate(modelId: String, prompt: String, maxTokens: Int) {
        require(MODEL_ID.matches(modelId)) { "Invalid local model ID" }
        require(prompt.isNotBlank() && prompt.length <= MAX_PROMPT_CHARS) { "prompt must contain 1..8192 characters" }
        require(maxTokens in 1..MAX_OUTPUT_TOKENS) { "max_tokens must be 1..512" }
    }

    companion object {
        private val MODEL_ID = Regex("[A-Za-z0-9._:-]{1,96}")
        const val MAX_PROMPT_CHARS: Int = 8192
        const val MAX_OUTPUT_TOKENS: Int = 512
        const val DEFAULT_MAX_TOKENS: Int = 256
        const val MAX_RESULT_CHARS: Int = 2000
    }
}

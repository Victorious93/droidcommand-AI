package ai.droidcommand.llm.anthropic

import ai.droidcommand.agent.Message
import ai.droidcommand.agent.RetryPolicy
import ai.droidcommand.agent.Role
import ai.droidcommand.agent.ToolSpec
import ai.droidcommand.llm.LlmConfig
import ai.droidcommand.llm.LlmError
import ai.droidcommand.llm.LlmProvider
import ai.droidcommand.llm.LlmRequest
import ai.droidcommand.llm.LlmResponse
import ai.droidcommand.llm.ResponseFormat
import ai.droidcommand.llm.StreamingLlmProvider
import ai.droidcommand.remote.HttpTransport
import ai.droidcommand.remote.RemoteClient
import ai.droidcommand.remote.RemoteEndpoint
import ai.droidcommand.remote.RemoteResult
import ai.droidcommand.remote.ServerSentEventParser
import ai.droidcommand.remote.isTimeoutFailure
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/**
 * A real [LlmProvider] backed by Anthropic's Messages API, built on
 * core-remote's [RemoteClient] rather than a bespoke HTTP call — the same
 * transport already proven against a real local server in
 * `RemoteClientIntegrationTest`. [config]'s `authToken` is read fresh on
 * every [complete] call and never stored, matching the credential-handling
 * rule already used by `LlmConfig` and `core-config`'s loaders.
 *
 * Anthropic authenticates with an `x-api-key` header, not the `Authorization:
 * Bearer` header [RemoteClient] would attach from an `authToken` — so the
 * key is passed as an explicit request header here instead of relying on
 * that built-in mechanism.
 *
 * [stream] (ROADMAP-058) sends the same request with `"stream": true` and
 * reads Anthropic's server-sent events: `text_delta` fragments go to the
 * caller as they arrive, `input_json_delta` fragments are accumulated into
 * a tool call's input, and an in-stream `error` event becomes
 * [LlmResponse.Error]. Every other event type (`message_start`, `ping`,
 * `message_delta`, ...) is ignored.
 *
 * Structured output (ROADMAP-060): this API version has no JSON mode, so a
 * request with [LlmRequest.responseFormat] is sent as a single tool whose
 * `input_schema` is the requested schema, with `tool_choice` forcing the
 * model to call it. The tool call's input *is* the structured result and
 * is returned as [LlmResponse.Text] holding that JSON object, never as
 * [LlmResponse.ToolCall]. When streaming, the input's JSON fragments are
 * what reach the text callback.
 */
class AnthropicLlmProvider(
    override val config: LlmConfig,
    transport: HttpTransport,
    private val retryPolicy: RetryPolicy = RetryPolicy(),
    private val apiVersion: String = DEFAULT_API_VERSION,
    requireHttps: Boolean = true,
) : StreamingLlmProvider {
    private val remoteClient = RemoteClient(RemoteEndpoint(config.endpoint ?: DEFAULT_BASE_URL, requireHttps = requireHttps), transport)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    override fun complete(request: LlmRequest): LlmResponse {
        val apiKey = config.authToken()
        if (apiKey.isNullOrBlank()) {
            return LlmResponse.Error(LlmError.Authentication("No Anthropic API key configured"))
        }
        val body = encodeRequest(request, stream = false).getOrElse { return it.asError() }

        val result = remoteClient.send(
            path = "v1/messages",
            method = "POST",
            headers = headers(apiKey),
            body = body,
            retryPolicy = retryPolicy,
        )

        return when (result) {
            is RemoteResult.Success -> parseResponse(result.body, request.responseFormat)
            is RemoteResult.Failure -> LlmResponse.Error(classify(result))
        }
    }

    override fun stream(
        request: LlmRequest,
        onTextDelta: (String) -> Unit,
        onReasoningDelta: (String) -> Unit,
    ): LlmResponse {
        val apiKey = config.authToken()
        if (apiKey.isNullOrBlank()) {
            return LlmResponse.Error(LlmError.Authentication("No Anthropic API key configured"))
        }
        val body = encodeRequest(request, stream = true).getOrElse { return it.asError() }

        val accumulator = StreamAccumulator(onTextDelta, structured = request.responseFormat != null)
        val parser = ServerSentEventParser { event -> accumulator.accept(event.data) }
        val result = remoteClient.sendStreaming(
            path = "v1/messages",
            method = "POST",
            headers = headers(apiKey),
            body = body,
            retryPolicy = retryPolicy,
            onLine = parser::feed,
        )
        parser.finish()

        return when (result) {
            is RemoteResult.Success -> accumulator.result()
            is RemoteResult.Failure -> LlmResponse.Error(classify(result))
        }
    }

    private fun headers(apiKey: String) = mapOf(
        "content-type" to "application/json",
        "anthropic-version" to apiVersion,
        "x-api-key" to apiKey,
    )

    private fun encodeRequest(request: LlmRequest, stream: Boolean): Result<String> {
        val format = request.responseFormat
        if (format != null && request.tools.isNotEmpty()) {
            return Result.failure(IllegalArgumentException("responseFormat cannot be combined with tools"))
        }
        val structuredTool = format?.let {
            structuredOutputTool(it) ?: return Result.failure(IllegalArgumentException("responseFormat schema is not a JSON object"))
        }

        val (systemPrompt, messages) = toAnthropicMessages(request.systemPrompt, request.messages)
        val anthropicRequest = AnthropicRequest(
            model = config.model,
            maxTokens = request.maxOutputTokens ?: config.maxOutputTokens ?: DEFAULT_MAX_TOKENS,
            system = systemPrompt,
            messages = messages,
            temperature = request.temperature ?: config.temperature,
            tools = structuredTool?.let { listOf(it) } ?: request.tools.takeIf { it.isNotEmpty() }?.map { it.toAnthropicToolDefinition() },
            toolChoice = structuredTool?.let { AnthropicToolChoice(type = "tool", name = it.name) },
            stream = stream.takeIf { it },
        )

        return try {
            Result.success(json.encodeToString(AnthropicRequest.serializer(), anthropicRequest))
        } catch (e: SerializationException) {
            Result.failure(e)
        }
    }

    private fun Throwable.asError(): LlmResponse = LlmResponse.Error(
        LlmError.InvalidResponse(if (this is IllegalArgumentException) "Invalid request: $message" else "Failed to encode request: $message"),
    )

    private fun structuredOutputTool(format: ResponseFormat): AnthropicToolDefinition? = when (format) {
        is ResponseFormat.Json -> AnthropicToolDefinition(STRUCTURED_TOOL_NAME, STRUCTURED_TOOL_DESCRIPTION, openObjectSchema())
        is ResponseFormat.Schema -> {
            val schema = try {
                json.parseToJsonElement(format.schema) as? JsonObject
            } catch (e: SerializationException) {
                null
            }
            schema?.let { AnthropicToolDefinition(format.name, STRUCTURED_TOOL_DESCRIPTION, it) }
        }
    }

    /**
     * Builds the final [LlmResponse] from a stream's events, mirroring
     * [parseResponse]'s rules: the first `tool_use` block wins over text,
     * and a stream with no content blocks at all is an error.
     */
    private inner class StreamAccumulator(private val onTextDelta: (String) -> Unit, private val structured: Boolean) {
        private val text = StringBuilder()
        private val toolNames = sortedMapOf<Int, String>()
        private val toolInputs = mutableMapOf<Int, StringBuilder>()
        private val toolIds = mutableMapOf<Int, String?>()
        private var sawContentBlock = false
        private var error: LlmError? = null

        fun accept(data: String) {
            if (error != null) return
            val event = try {
                json.decodeFromString(AnthropicStreamEvent.serializer(), data)
            } catch (e: SerializationException) {
                error = LlmError.InvalidResponse("Malformed stream event: ${e.message}")
                return
            }
            when (event.type) {
                "content_block_start" -> {
                    sawContentBlock = true
                    val block = event.contentBlock
                    if (block?.type == "tool_use") {
                        val index = event.index ?: 0
                        toolNames[index] = block.name ?: ""
                        toolIds[index] = block.id
                        toolInputs[index] = StringBuilder()
                    }
                }
                "content_block_delta" -> {
                    val delta = event.delta ?: return
                    when (delta.type) {
                        "text_delta" -> delta.text?.takeIf { it.isNotEmpty() && !structured }?.let {
                            text.append(it)
                            onTextDelta(it)
                        }
                        "input_json_delta" -> {
                            val fragment = delta.partialJson ?: ""
                            toolInputs[event.index ?: 0]?.append(fragment)
                            if (structured && fragment.isNotEmpty()) onTextDelta(fragment)
                        }
                    }
                }
                "error" -> error = streamError(event.error)
            }
        }

        fun result(): LlmResponse {
            error?.let { return LlmResponse.Error(it) }
            if (structured) return structuredResult()
            if (toolNames.isNotEmpty()) {
                val calls = toolNames.entries.map { (index, name) ->
                    if (name.isEmpty()) return LlmResponse.Error(LlmError.InvalidResponse("tool_use content block missing 'name'"))
                    val raw = toolInputs[index]?.toString().orEmpty().ifBlank { "{}" }
                    val input = try {
                        json.parseToJsonElement(raw) as? JsonObject
                            ?: return LlmResponse.Error(LlmError.InvalidResponse("tool_use input was not a JSON object"))
                    } catch (e: SerializationException) {
                        return LlmResponse.Error(LlmError.InvalidResponse("Malformed tool_use input: ${e.message}"))
                    }
                    LlmResponse.ToolCall(name, input.flatten(), id = toolIds[index], argumentsJson = input.toString())
                }
                return LlmResponse.ToolCall.of(calls, text.toString())
            }
            if (!sawContentBlock) return LlmResponse.Error(LlmError.InvalidResponse("Stream contained no content blocks"))
            return LlmResponse.Text(text.toString())
        }

        private fun structuredResult(): LlmResponse {
            val index = toolNames.keys.firstOrNull()
                ?: return LlmResponse.Error(LlmError.InvalidResponse("Structured output requested, but the stream had no tool_use block"))
            val raw = toolInputs[index]?.toString().orEmpty().ifBlank { "{}" }
            return try {
                (json.parseToJsonElement(raw) as? JsonObject)?.let { LlmResponse.Text(it.toString()) }
                    ?: LlmResponse.Error(LlmError.InvalidResponse("Structured output was not a JSON object"))
            } catch (e: SerializationException) {
                LlmResponse.Error(LlmError.InvalidResponse("Malformed structured output: ${e.message}"))
            }
        }
    }

    /** Anthropic's in-stream errors use the same `type` names as its HTTP error bodies. */
    private fun streamError(error: AnthropicStreamError?): LlmError {
        val detail = "Stream error ${error?.type ?: "unknown"}: ${error?.message ?: ""}"
        return when (error?.type) {
            "overloaded_error", "rate_limit_error", "api_error" -> LlmError.ModelUnavailable(detail)
            "authentication_error", "permission_error" -> LlmError.Authentication(detail)
            else -> LlmError.InvalidResponse(detail)
        }
    }

    private fun parseResponse(body: String, format: ResponseFormat?): LlmResponse {
        val decoded = try {
            json.decodeFromString(AnthropicResponse.serializer(), body)
        } catch (e: SerializationException) {
            return LlmResponse.Error(LlmError.InvalidResponse("Malformed response body: ${e.message}"))
        }

        val toolUse = decoded.content.firstOrNull { it.type == "tool_use" }
        if (format != null) {
            val input = toolUse?.input
                ?: return LlmResponse.Error(LlmError.InvalidResponse("Structured output requested, but the response had no tool_use input"))
            return LlmResponse.Text(input.toString())
        }
        if (toolUse != null) {
            val calls = decoded.content.filter { it.type == "tool_use" }.map { block ->
                val name = block.name?.takeIf { it.isNotEmpty() }
                    ?: return LlmResponse.Error(LlmError.InvalidResponse("tool_use content block missing 'name'"))
                val input = block.input ?: JsonObject(emptyMap())
                LlmResponse.ToolCall(name, input.flatten(), id = block.id, argumentsJson = input.toString())
            }
            return LlmResponse.ToolCall.of(calls, decoded.content.filter { it.type == "text" }.joinToString("") { it.text ?: "" })
        }

        if (decoded.content.isEmpty()) {
            return LlmResponse.Error(LlmError.InvalidResponse("Response contained no content blocks"))
        }
        val text = decoded.content.filter { it.type == "text" }.joinToString("") { it.text ?: "" }
        return LlmResponse.Text(text)
    }

    private fun classify(failure: RemoteResult.Failure): LlmError = when {
        failure.statusCode == 401 || failure.statusCode == 403 -> LlmError.Authentication(failure.reason)
        failure.statusCode == 429 || failure.statusCode in 500..599 -> LlmError.ModelUnavailable(failure.reason)
        failure.statusCode != null -> LlmError.InvalidResponse(failure.reason)
        failure.cause.isTimeoutFailure() -> LlmError.Timeout(failure.reason)
        else -> LlmError.Network(failure.reason)
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://api.anthropic.com"
        const val DEFAULT_API_VERSION = "2023-06-01"

        /**
         * Anthropic's API rejects a request with no `max_tokens`; nothing
         * elsewhere in this repository configures one, so this is an
         * explicit, documented fallback rather than a silent invented value.
         */
        const val DEFAULT_MAX_TOKENS = 1024

        /** The tool name used for [ResponseFormat.Json], which has no caller-given schema name. */
        const val STRUCTURED_TOOL_NAME = "json_output"
        private const val STRUCTURED_TOOL_DESCRIPTION = "Respond by calling this tool; its input is your complete answer."
    }
}

/**
 * Anthropic's Messages API carries the system prompt in a single top-level
 * `system` field and only accepts `user`/`assistant` roles inside
 * `messages` — so a [Role.SYSTEM] message found mid-conversation (never
 * produced by [ai.droidcommand.agent.ConversationContext] today, but not
 * ruled out by the [Message] type) is folded into that field instead of
 * being dropped.
 *
 * An assistant [Message] that asked for tools is sent as `tool_use` blocks (after its text, if any) with the ids
 * the API gave them, and the [Role.TOOL] messages that answer it are sent as `tool_result` blocks in one `user`
 * message, each naming its `tool_use_id`: the API requires all results of one assistant turn together in the
 * very next message. A [Role.TOOL] message with no `toolCallId` (from a caller that predates call ids) is still
 * sent as plain `user` text, as before.
 */
private fun toAnthropicMessages(systemPrompt: String?, messages: List<Message>): Pair<String?, List<AnthropicMessage>> {
    val systemParts = mutableListOf<String>()
    systemPrompt?.let { systemParts += it }
    val mapped = mutableListOf<AnthropicMessage>()
    val pendingResults = mutableListOf<JsonObject>()

    fun flushResults() {
        if (pendingResults.isEmpty()) return
        mapped += AnthropicMessage("user", JsonArray(pendingResults.toList()))
        pendingResults.clear()
    }

    for (message in messages) {
        if (message.role == Role.TOOL && message.toolCallId != null) {
            pendingResults += buildJsonObject {
                put("type", JsonPrimitive("tool_result"))
                put("tool_use_id", JsonPrimitive(message.toolCallId))
                put("content", JsonPrimitive(message.content))
            }
            continue
        }
        flushResults()
        when (message.role) {
            Role.SYSTEM -> systemParts += message.content
            Role.USER -> mapped += AnthropicMessage("user", message.content)
            Role.ASSISTANT ->
                mapped += if (message.toolCalls.isEmpty()) {
                    AnthropicMessage("assistant", message.content)
                } else {
                    AnthropicMessage("assistant", JsonArray(message.toolUseBlocks()))
                }
            Role.TOOL -> mapped += AnthropicMessage("user", message.content)
        }
    }
    flushResults()

    return systemParts.joinToString("\n\n").ifBlank { null } to mapped
}

private fun Message.toolUseBlocks(): List<JsonObject> = buildList {
    if (content.isNotBlank()) {
        add(
            buildJsonObject {
                put("type", JsonPrimitive("text"))
                put("text", JsonPrimitive(content))
            },
        )
    }
    for (call in toolCalls) {
        add(
            buildJsonObject {
                put("type", JsonPrimitive("tool_use"))
                put("id", JsonPrimitive(call.id))
                put("name", JsonPrimitive(call.name))
                // Stored as text; anything that is not a JSON object is sent as an empty one rather than as invalid input.
                put("input", runCatching { Json.parseToJsonElement(call.argumentsJson) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap()))
            },
        )
    }
}

private fun ToolSpec.toAnthropicToolDefinition(): AnthropicToolDefinition =
    AnthropicToolDefinition(name = name, description = description, inputSchema = openObjectSchema())

private fun openObjectSchema(): JsonObject = buildJsonObject { put("type", JsonPrimitive("object")) }

/**
 * Anthropic's `tool_use.input` is an arbitrary JSON object, but
 * [ai.droidcommand.agent.ToolResult]'s tool contract only accepts
 * `Map<String, String>`. A primitive value is unwrapped to its literal
 * text; a nested object or array is re-serialized to compact JSON text
 * rather than dropped, so no data silently disappears even though its
 * structure is flattened.
 */
private fun JsonObject.flatten(): Map<String, String> = mapValues { (_, value) -> value.flattenToString() }

private fun JsonElement.flattenToString(): String = when (this) {
    is JsonPrimitive -> content
    else -> toString()
}

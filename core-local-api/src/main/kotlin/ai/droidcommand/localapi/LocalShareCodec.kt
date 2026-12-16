package ai.droidcommand.localapi

import ai.droidcommand.agent.Message
import ai.droidcommand.agent.Role
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

data class LocalShareChatRequest(
    val model: String?,
    val messages: List<Message>,
    val systemPrompt: String?,
    val maxTokens: Int?,
    val temperature: Double?,
    val stream: Boolean,
)

sealed class LocalShareParse {
    data class Ok(val request: LocalShareChatRequest) : LocalShareParse()
    data class Invalid(val message: String) : LocalShareParse()
    data class ToolsRefused(val message: String = LocalSharePolicy.TOOLS_REFUSED) : LocalShareParse()
}

object LocalShareCodec {
    private val json = Json { ignoreUnknownKeys = false }

    fun parseChatRequest(body: String, maxTokensCap: Int): LocalShareParse {
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()
            ?: return LocalShareParse.Invalid("Request body must be a JSON object.")
        if (LocalSharePolicy.hasToolFields(root)) return LocalShareParse.ToolsRefused()
        val messagesEl = root["messages"] as? JsonArray
            ?: return LocalShareParse.Invalid("messages must be a JSON array.")
        if (messagesEl.isEmpty()) return LocalShareParse.Invalid("messages must not be empty.")
        val parsed = mutableListOf<Message>()
        var system: String? = null
        for (element in messagesEl) {
            val obj = element as? JsonObject ?: return LocalShareParse.Invalid("Each message must be a JSON object.")
            if (obj.containsKey("tool_calls") || obj.containsKey("tool_call_id") || obj.containsKey("function_call")) {
                return LocalShareParse.ToolsRefused()
            }
            val role = obj["role"]?.jsonPrimitive?.contentOrNull
                ?: return LocalShareParse.Invalid("Each message needs a role.")
            val contentEl = obj["content"]
            val content = when (contentEl) {
                null, JsonNull -> ""
                is JsonPrimitive -> contentEl.contentOrNull ?: ""
                else -> return LocalShareParse.Invalid("Only plain text content is supported.")
            }
            when (role.lowercase()) {
                "system" -> system = listOfNotNull(system, content).joinToString("\n\n").ifBlank { system }
                "user" -> parsed += Message(Role.USER, content)
                "assistant" -> parsed += Message(Role.ASSISTANT, content)
                "tool", "function" -> return LocalShareParse.ToolsRefused()
                else -> return LocalShareParse.Invalid("Unknown message role '$role'.")
            }
        }
        if (parsed.isEmpty()) return LocalShareParse.Invalid("Need at least one user or assistant message.")
        val requested = root["max_tokens"]?.jsonPrimitive?.intOrNull
            ?: root["max_completion_tokens"]?.jsonPrimitive?.intOrNull
        val maxTokens = when {
            requested == null -> maxTokensCap
            requested <= 0 -> return LocalShareParse.Invalid("max_tokens must be a positive number.")
            else -> minOf(requested, maxTokensCap)
        }
        val stream = root["stream"]?.jsonPrimitive?.booleanOrNull ?: false
        val temperature = root["temperature"]?.jsonPrimitive?.doubleOrNull
        val model = root["model"]?.jsonPrimitive?.contentOrNull
        return LocalShareParse.Ok(
            LocalShareChatRequest(
                model = model,
                messages = parsed,
                systemPrompt = system,
                maxTokens = maxTokens,
                temperature = temperature,
                stream = stream,
            ),
        )
    }

    fun modelsJson(id: String?, ownedBy: String = "droidcommand"): String {
        val data = if (id.isNullOrBlank()) {
            JsonArray(emptyList())
        } else {
            JsonArray(listOf(modelObject(id, ownedBy)))
        }
        return JsonObject(mapOf("object" to JsonPrimitive("list"), "data" to data)).toString()
    }

    fun completionJson(
        id: String,
        model: String,
        created: Long,
        content: String,
        finishReason: String,
        promptTokens: Int,
        completionTokens: Int,
    ): String = JsonObject(
        mapOf(
            "id" to JsonPrimitive(id),
            "object" to JsonPrimitive("chat.completion"),
            "created" to JsonPrimitive(created),
            "model" to JsonPrimitive(model),
            "choices" to JsonArray(
                listOf(
                    JsonObject(
                        mapOf(
                            "index" to JsonPrimitive(0),
                            "message" to JsonObject(
                                mapOf(
                                    "role" to JsonPrimitive("assistant"),
                                    "content" to JsonPrimitive(content),
                                ),
                            ),
                            "finish_reason" to JsonPrimitive(finishReason),
                        ),
                    ),
                ),
            ),
            "usage" to JsonObject(
                mapOf(
                    "prompt_tokens" to JsonPrimitive(promptTokens),
                    "completion_tokens" to JsonPrimitive(completionTokens),
                    "total_tokens" to JsonPrimitive(promptTokens + completionTokens),
                ),
            ),
        ),
    ).toString()

    fun streamChunk(id: String, model: String, created: Long, delta: String?, finishReason: String?): String {
        val deltaObj = if (finishReason != null) {
            JsonObject(mapOf("content" to JsonNull))
        } else {
            JsonObject(mapOf("content" to JsonPrimitive(delta ?: "")))
        }
        return JsonObject(
            mapOf(
                "id" to JsonPrimitive(id),
                "object" to JsonPrimitive("chat.completion.chunk"),
                "created" to JsonPrimitive(created),
                "model" to JsonPrimitive(model),
                "choices" to JsonArray(
                    listOf(
                        JsonObject(
                            mapOf(
                                "index" to JsonPrimitive(0),
                                "delta" to deltaObj,
                                "finish_reason" to if (finishReason == null) JsonNull else JsonPrimitive(finishReason),
                            ),
                        ),
                    ),
                ),
            ),
        ).toString()
    }

    fun errorJson(message: String, type: String = "invalid_request_error"): String =
        JsonObject(
            mapOf(
                "error" to JsonObject(
                    mapOf(
                        "message" to JsonPrimitive(message),
                        "type" to JsonPrimitive(type),
                    ),
                ),
            ),
        ).toString()

    fun sseData(payload: String): String = "data: $payload\n\n"

    const val SSE_DONE = "data: [DONE]\n\n"

    private fun modelObject(id: String, ownedBy: String): JsonObject = JsonObject(
        mapOf(
            "id" to JsonPrimitive(id),
            "object" to JsonPrimitive("model"),
            "owned_by" to JsonPrimitive(ownedBy),
        ),
    )
}

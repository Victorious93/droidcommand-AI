package ai.droidcommand.llm.pchost

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.nio.charset.CharacterCodingException

/** Non-streaming chat payload only; this object never picks a server, connects, authenticates, or retries. */
internal object PcVoiceChatJson {
    const val MAX_REPLY_BYTES = 64 * 1024

    fun encode(model: String, reviewedText: String): ByteArray? {
        val text = reviewedText.trim()
        if (model.isBlank() || text.isEmpty() || text.startsWith('/') || text.length > 4_000) return null
        val message = buildJsonObject {
            put("role", "user")
            put("content", text)
        }
        return buildJsonObject {
            put("model", model)
            put("stream", false)
            put("max_tokens", 512)
            put("messages", buildJsonArray { add(message) })
        }.toString().encodeToByteArray()
    }

    /** The future socket adapter must bound its read before providing the body. */
    fun decode(status: Int, body: ByteArray): String? {
        if (status != 200 || body.isEmpty() || body.size > MAX_REPLY_BYTES) return null
        val data = try {
            Json.parseToJsonElement(body.decodeToString(throwOnInvalidSequence = true)) as? JsonObject
        } catch (_: IllegalArgumentException) {
            return null
        } catch (_: CharacterCodingException) {
            return null
        } ?: return null
        if (data.hasValue("error")) return null
        val choice = (data["choices"] as? JsonArray)?.singleOrNull() as? JsonObject ?: return null
        if (choice.text("finish_reason") != "stop") return null
        val message = choice["message"] as? JsonObject ?: return null
        val calls = message["tool_calls"]
        if (calls != null && calls != JsonNull && (calls !is JsonArray || calls.isNotEmpty())) return null
        if (message.text("role") != "assistant" || message.hasValue("refusal")) return null
        if (message.hasValue("function_call")) return null
        return message.text("content")?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.hasValue(key: String): Boolean = this[key]?.let { it != JsonNull } ?: false
}

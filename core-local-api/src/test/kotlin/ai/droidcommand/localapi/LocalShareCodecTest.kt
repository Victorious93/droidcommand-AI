package ai.droidcommand.localapi

import ai.droidcommand.agent.Role
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LocalShareCodecTest {
    @Test
    fun `parses OpenAI chat JSON and ignores unknown safe keys`() {
        val body = """
            {
              "model": "phone-gguf",
              "messages": [
                {"role": "system", "content": "Be brief."},
                {"role": "user", "content": "hi"}
              ],
              "max_tokens": 64,
              "temperature": 0.2,
              "stream": false,
              "n": 1
            }
        """.trimIndent()
        val parsed = LocalShareCodec.parseChatRequest(body, 512)
        val ok = assertIs<LocalShareParse.Ok>(parsed)
        assertEquals("phone-gguf", ok.request.model)
        assertEquals("Be brief.", ok.request.systemPrompt)
        assertEquals(1, ok.request.messages.size)
        assertEquals(Role.USER, ok.request.messages.single().role)
        assertEquals("hi", ok.request.messages.single().content)
        assertEquals(64, ok.request.maxTokens)
        assertEquals(0.2, ok.request.temperature)
        assertFalse(ok.request.stream)
    }

    @Test
    fun `caps max_tokens and refuses tools`() {
        val capped = LocalShareCodec.parseChatRequest(
            """{"messages":[{"role":"user","content":"x"}],"max_tokens":9999}""",
            512,
        )
        assertEquals(512, assertIs<LocalShareParse.Ok>(capped).request.maxTokens)
        for (key in listOf("tools", "tool_choice", "functions", "function_call", "parallel_tool_calls")) {
            val refused = LocalShareCodec.parseChatRequest(
                """{"messages":[{"role":"user","content":"x"}],"$key":[]}""",
                512,
            )
            assertIs<LocalShareParse.ToolsRefused>(refused, key)
        }
        assertIs<LocalShareParse.ToolsRefused>(
            LocalShareCodec.parseChatRequest(
                """{"messages":[{"role":"user","content":"x","tool_calls":[]}]}""",
                512,
            ),
        )
        assertIs<LocalShareParse.ToolsRefused>(
            LocalShareCodec.parseChatRequest(
                """{"messages":[{"role":"tool","content":"x"}]}""",
                512,
            ),
        )
        assertIs<LocalShareParse.Invalid>(LocalShareCodec.parseChatRequest("[]", 512))
        assertIs<LocalShareParse.Invalid>(LocalShareCodec.parseChatRequest("not json", 512))
    }

    @Test
    fun `completion and stream JSON match OpenAI shapes`() {
        val json = Json.parseToJsonElement(
            LocalShareCodec.completionJson("chatcmpl-1", "phone-gguf", 1L, "hello", "stop", 3, 2),
        ).jsonObject
        assertEquals("chat.completion", json["object"]?.jsonPrimitive?.contentOrNull)
        val message = json["choices"]!!.jsonArray.single().jsonObject["message"]!!.jsonObject
        assertEquals("assistant", message["role"]?.jsonPrimitive?.contentOrNull)
        assertEquals("hello", message["content"]?.jsonPrimitive?.contentOrNull)
        assertNull(message["tool_calls"])
        val usage = json["usage"]!!.jsonObject
        assertEquals("3", usage["prompt_tokens"]?.jsonPrimitive?.content)
        val chunk = Json.parseToJsonElement(
            LocalShareCodec.streamChunk("chatcmpl-1", "phone-gguf", 1L, "hel", null),
        ).jsonObject
        assertEquals("chat.completion.chunk", chunk["object"]?.jsonPrimitive?.contentOrNull)
        assertEquals("hel", chunk["choices"]!!.jsonArray.single().jsonObject["delta"]!!.jsonObject["content"]?.jsonPrimitive?.contentOrNull)
        val models = Json.parseToJsonElement(LocalShareCodec.modelsJson("phone-gguf")).jsonObject
        assertEquals("phone-gguf", models["data"]!!.jsonArray.single().jsonObject["id"]?.jsonPrimitive?.contentOrNull)
        assertEquals(0, Json.parseToJsonElement(LocalShareCodec.modelsJson(null)).jsonObject["data"]!!.jsonArray.size)
        assertTrue(LocalShareCodec.sseData("{}").startsWith("data: "))
        assertTrue(LocalShareCodec.SSE_DONE.contains("[DONE]"))
        assertTrue(Json.parseToJsonElement(LocalShareCodec.errorJson("nope")).jsonObject.containsKey("error"))
        assertTrue(LocalSharePolicy.noCloudFallback())
    }

    @Test
    fun `plain text only — array content is refused`() {
        val refused = LocalShareCodec.parseChatRequest(
            """{"messages":[{"role":"user","content":[{"type":"text","text":"hi"}]}]}""",
            512,
        )
        assertIs<LocalShareParse.Invalid>(refused)
    }
}

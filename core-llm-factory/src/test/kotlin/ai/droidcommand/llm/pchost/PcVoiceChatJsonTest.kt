package ai.droidcommand.llm.pchost

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class PcVoiceChatJsonTest {
    private val reply = """{"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":" answer "}}]}"""

    @Test
    fun sendsOnlyOneReviewedTextTurnWithFixedLimits() {
        val text = "Line one\n\"quote\""
        val encoded = assertNotNull(PcVoiceChatJson.encode("fixed-model", text))
        val obj = Json.parseToJsonElement(encoded.decodeToString()).jsonObject
        assertEquals(setOf("model", "messages", "stream", "max_tokens"), obj.keys)
        assertEquals("fixed-model", obj.getValue("model").jsonPrimitive.content)
        assertEquals("512", obj.getValue("max_tokens").jsonPrimitive.content)
        assertEquals("false", obj.getValue("stream").jsonPrimitive.content)
        val message = obj.getValue("messages").jsonArray.single().jsonObject
        assertEquals(setOf("role", "content"), message.keys)
        assertEquals("user", message.getValue("role").jsonPrimitive.content)
        assertEquals(text, message.getValue("content").jsonPrimitive.content)
    }

    @Test
    fun refusesEmptyAndCommandInputs() {
        assertNull(PcVoiceChatJson.encode("fixed-model", " /run"))
        assertNull(PcVoiceChatJson.encode("fixed-model", " "))
        assertNull(PcVoiceChatJson.encode("fixed-model", "a".repeat(4_001)))
        assertNull(PcVoiceChatJson.encode("", "hello"))
    }

    @Test
    fun acceptsOnlyCompleteAssistantText() {
        assertEquals("answer", PcVoiceChatJson.decode(200, reply.encodeToByteArray()))
        assertNull(PcVoiceChatJson.decode(200, reply.replace("stop", "length").encodeToByteArray()))
        assertNull(PcVoiceChatJson.decode(200, reply.replace("assistant", "tool").encodeToByteArray()))
        assertNull(PcVoiceChatJson.decode(200, reply.replace("\" answer \"", "42").encodeToByteArray()))
    }

    @Test
    fun refusesToolsAndErrorResponsesEvenIfTheyContainText() {
        val tool = reply.replace("\"content\":", "\"tool_calls\":[{}],\"content\":")
        val refusal = reply.replace("\"content\":", "\"refusal\":\"not accepted\",\"content\":")
        val remoteError = reply.replaceFirst("{", "{\"error\":{},")
        for (body in listOf(tool, refusal, remoteError)) {
            assertNull(PcVoiceChatJson.decode(200, body.encodeToByteArray()))
        }
        for (status in listOf(302, 401, 408, 421, 429, 503)) {
            assertNull(PcVoiceChatJson.decode(status, reply.encodeToByteArray()))
        }
    }

    @Test
    fun refusesMalformedOversizedOrNonUtf8Bodies() {
        assertNull(PcVoiceChatJson.decode(200, "not-json".encodeToByteArray()))
        assertNull(PcVoiceChatJson.decode(200, (reply + " ".repeat(65_536)).encodeToByteArray()))
        assertNull(PcVoiceChatJson.decode(200, byteArrayOf(0xC0.toByte(), 0x80.toByte())))
    }
}

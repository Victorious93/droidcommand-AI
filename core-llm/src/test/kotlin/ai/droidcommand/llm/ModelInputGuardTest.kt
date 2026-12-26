package ai.droidcommand.llm

import ai.droidcommand.agent.Message
import ai.droidcommand.agent.Role
import ai.droidcommand.agent.ToolCallRequest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ModelInputGuardTest {
    private val password = "SuperSecretPassw0rd!"
    private val bearer = "abcdefghijklmnopqrstuv"
    private val apiKey = "sk-abcdefghijklmnopqrstuvwx"
    private val otp = "482193"
    private val pan = "4111111111111111"
    private val cvv = "123"
    private val routing = "021000021"
    private val account = "987654321"

    private fun dirty(): String =
        "password=$password\n" +
            "Authorization: Bearer $bearer\n" +
            "$apiKey\n" +
            "verification code $otp\n" +
            "card $pan\n" +
            "cvv $cvv\n" +
            "routing $routing\n" +
            "account=$account"

    private fun assertNoSecrets(text: String, label: String) {
        for (secret in listOf(password, bearer, apiKey, otp, pan, "cvv $cvv", routing, "account=$account")) {
            assertFalse(secret in text, "leaked $secret in $label: $text")
        }
        assertTrue("[redacted]" in text, "$label should contain the mask: $text")
    }

    @Test
    fun `protectText strips password token otp and financial shapes`() {
        assertNoSecrets(ModelInputGuard.protectText(dirty()), "protectText")
    }

    @Test
    fun `protectPayload masks secret keys entirely and scrubs other values`() {
        val safe = ModelInputGuard.protectPayload(
            mapOf(
                "password" to password,
                "token" to apiKey,
                "note" to "Bearer $bearer cvv $cvv",
                "place" to "coffee shop",
            ),
        )
        assertEquals("[redacted]", safe["password"])
        assertEquals("[redacted]", safe["token"])
        assertEquals("coffee shop", safe["place"])
        assertNoSecrets(safe["note"]!!, "payload note")
        assertFalse(password in safe.values.joinToString())
        assertFalse(apiKey in safe.values.joinToString())
    }

    @Test
    fun `protect rewrites system prompt messages and tool-call JSON`() {
        val request = LlmRequest(
            systemPrompt = "Never log password=$password",
            messages = listOf(
                Message(Role.USER, dirty()),
                Message(
                    Role.ASSISTANT,
                    "calling",
                    toolCalls = listOf(ToolCallRequest("c1", "echo", """{"token":"$apiKey"}""")),
                ),
            ),
        )
        val safe = ModelInputGuard.protect(request)
        assertNoSecrets(safe.systemPrompt!!, "system")
        assertNoSecrets(safe.messages[0].content, "user")
        assertNoSecrets(safe.messages[1].toolCalls.single().argumentsJson, "tool args")
        assertTrue(password in request.messages[0].content)
        assertTrue(apiKey in request.messages[1].toolCalls.single().argumentsJson)
    }

    @Test
    fun `ordinary chat text is left alone`() {
        assertEquals("open maps and search coffee", ModelInputGuard.protectText("open maps and search coffee"))
    }
}

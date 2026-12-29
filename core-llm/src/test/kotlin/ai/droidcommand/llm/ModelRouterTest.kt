package ai.droidcommand.llm

import ai.droidcommand.agent.Message
import ai.droidcommand.agent.Role
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

private class RoutedLlmProvider(private val response: LlmResponse, name: String = "scripted") : LlmProvider {
    override val config = LlmConfig(provider = name, model = "$name-1")
    var calls = 0
        private set

    override fun complete(request: LlmRequest): LlmResponse {
        calls++
        return response
    }
}

private val request = LlmRequest(systemPrompt = null, messages = emptyList())

class ModelRouterTest {
    @Test
    fun `requires at least one provider`() {
        assertFailsWith<IllegalArgumentException> { ModelRouter(emptyList()) }
    }

    @Test
    fun `a successful first provider is used, and the second is never called`() {
        val first = RoutedLlmProvider(LlmResponse.Text("first answer"), "first")
        val second = RoutedLlmProvider(LlmResponse.Text("second answer"), "second")
        val router = ModelRouter(listOf(first, second))

        val result = router.complete(request)

        assertEquals(LlmResponse.Text("first answer"), result)
        assertEquals(1, first.calls)
        assertEquals(0, second.calls)
    }

    @Test
    fun `falls back to the next provider on a transient failure`() {
        val first = RoutedLlmProvider(LlmResponse.Error(LlmError.ModelUnavailable("overloaded")), "first")
        val second = RoutedLlmProvider(LlmResponse.Text("fallback answer"), "second")
        val router = ModelRouter(listOf(first, second))

        val result = router.complete(request)

        assertEquals(LlmResponse.Text("fallback answer"), result)
        assertEquals(1, first.calls)
        assertEquals(1, second.calls)
    }

    @Test
    fun `does not fall back on an authentication failure`() {
        val first = RoutedLlmProvider(LlmResponse.Error(LlmError.Authentication("bad key")), "first")
        val second = RoutedLlmProvider(LlmResponse.Text("should never be seen"), "second")
        val router = ModelRouter(listOf(first, second))

        val result = router.complete(request)

        val error = assertIs<LlmResponse.Error>(result)
        assertIs<LlmError.Authentication>(error.error)
        assertEquals(0, second.calls)
    }

    @Test
    fun `does not fall back on an invalid-response failure`() {
        val first = RoutedLlmProvider(LlmResponse.Error(LlmError.InvalidResponse("malformed json")), "first")
        val second = RoutedLlmProvider(LlmResponse.Text("should never be seen"), "second")
        val router = ModelRouter(listOf(first, second))

        router.complete(request)

        assertEquals(0, second.calls)
    }

    @Test
    fun `returns the last provider's error once every provider has failed transiently`() {
        val first = RoutedLlmProvider(LlmResponse.Error(LlmError.Network("dns failure")), "first")
        val second = RoutedLlmProvider(LlmResponse.Error(LlmError.Timeout("deadline exceeded")), "second")
        val router = ModelRouter(listOf(first, second))

        val result = router.complete(request)

        val error = assertIs<LlmResponse.Error>(result)
        assertIs<LlmError.Timeout>(error.error)
        assertEquals(1, first.calls)
        assertEquals(1, second.calls)
    }

    @Test
    fun `exposes the first provider's config as its own`() {
        val first = RoutedLlmProvider(LlmResponse.Text("x"), "primary")
        val second = RoutedLlmProvider(LlmResponse.Text("y"), "secondary")
        val router = ModelRouter(listOf(first, second))

        assertEquals("primary", router.config.provider)
    }
}

private class RecordingRoutedProvider(private val response: LlmResponse, name: String) : LlmProvider {
    override val config = LlmConfig(provider = name, model = "$name-1")
    val requests = mutableListOf<LlmRequest>()

    override fun complete(request: LlmRequest): LlmResponse {
        requests += request
        return response
    }
}

class ModelRouterSecretTest {
    private val password = "SuperSecretPassw0rd!"
    private val bearer = "abcdefghijklmnopqrstuv"
    private val apiKey = "sk-abcdefghijklmnopqrstuvwx"
    private val otp = "482193"
    private val pan = "4111111111111111"

    private fun dirtyRequest() = LlmRequest(
        systemPrompt = "password=$password",
        messages = listOf(
            Message(
                Role.USER,
                "Authorization: Bearer $bearer $apiKey verification code $otp $pan cvv 123 routing 021000021 account=987654321",
            ),
        ),
    )

    private fun assertNoSecrets(request: LlmRequest, label: String) {
        val blob = listOfNotNull(request.systemPrompt) + request.messages.map { it.content }
        val joined = blob.joinToString("\n")
        for (secret in listOf(password, bearer, apiKey, otp, pan, "cvv 123", "021000021", "987654321")) {
            assertFalse(secret in joined, "leaked $secret on $label: $joined")
        }
    }

    @Test
    fun `primary and fallback both receive a redacted copy, never the synthetic secrets`() {
        val first = RecordingRoutedProvider(LlmResponse.Error(LlmError.Network("down")), "primary")
        val second = RecordingRoutedProvider(LlmResponse.Text("ok"), "fallback")
        val router = ModelRouter(listOf(first, second))

        val result = router.complete(dirtyRequest())

        assertEquals(LlmResponse.Text("ok"), result)
        assertEquals(1, first.requests.size)
        assertEquals(1, second.requests.size)
        assertNoSecrets(first.requests.single(), "primary")
        assertNoSecrets(second.requests.single(), "fallback")
        assertTrue("[redacted]" in first.requests.single().messages.single().content)
    }
}

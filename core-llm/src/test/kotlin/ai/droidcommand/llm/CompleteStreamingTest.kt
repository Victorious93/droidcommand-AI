package ai.droidcommand.llm

import ai.droidcommand.agent.Message
import ai.droidcommand.agent.Role
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CompleteStreamingTest {
    private val request = LlmRequest(systemPrompt = null, messages = listOf(Message(Role.USER, "hi")))

    private class PlainProvider(private val response: LlmResponse) : LlmProvider {
        override val config = LlmConfig(provider = "fake", model = "fake-1")

        override fun complete(request: LlmRequest): LlmResponse = response
    }

    private class FakeStreamingProvider : StreamingLlmProvider {
        override val config = LlmConfig(provider = "fake", model = "fake-1")
        var streamed = false

        override fun complete(request: LlmRequest): LlmResponse = error("stream should be preferred")

        override fun stream(
            request: LlmRequest,
            onTextDelta: (String) -> Unit,
            onReasoningDelta: (String) -> Unit,
        ): LlmResponse {
            streamed = true
            listOf("a", "b").forEach(onTextDelta)
            return LlmResponse.Text("ab")
        }
    }

    @Test
    fun `a streaming provider streams`() {
        val provider = FakeStreamingProvider()
        val deltas = mutableListOf<String>()

        val response = provider.completeStreaming(request) { deltas += it }

        assertTrue(provider.streamed)
        assertEquals(listOf("a", "b"), deltas)
        assertEquals(LlmResponse.Text("ab"), response)
    }

    @Test
    fun `a non-streaming provider's text arrives as one delta`() {
        val deltas = mutableListOf<String>()

        val response = PlainProvider(LlmResponse.Text("whole")).completeStreaming(request) { deltas += it }

        assertEquals(listOf("whole"), deltas)
        assertEquals(LlmResponse.Text("whole"), response)
    }

    @Test
    fun `a non-streaming tool call sends no delta`() {
        val deltas = mutableListOf<String>()

        PlainProvider(LlmResponse.ToolCall("shell", emptyMap())).completeStreaming(request) { deltas += it }

        assertTrue(deltas.isEmpty())
    }

    @Test
    fun `non-streaming reasoning is forwarded once and not as text`() {
        val text = mutableListOf<String>()
        val reason = mutableListOf<String>()

        val response = PlainProvider(LlmResponse.Text("answer", reasoning = "plan")).completeStreaming(
            request,
            onTextDelta = { text += it },
            onReasoningDelta = { reason += it },
        )

        assertEquals(listOf("answer"), text)
        assertEquals(listOf("plan"), reason)
        assertEquals(LlmResponse.Text("answer", reasoning = "plan"), response)
    }

    @Test
    fun `completeStreaming redacts synthetic secrets before the provider sees them`() {
        val seen = mutableListOf<LlmRequest>()
        val provider = object : StreamingLlmProvider {
            override val config = LlmConfig(provider = "fake", model = "fake-1")
            override fun complete(request: LlmRequest): LlmResponse = error("stream should be preferred")
            override fun stream(
                request: LlmRequest,
                onTextDelta: (String) -> Unit,
                onReasoningDelta: (String) -> Unit,
            ): LlmResponse {
                seen += request
                onTextDelta("ok")
                return LlmResponse.Text("ok")
            }
        }
        val dirty = LlmRequest(
            systemPrompt = "password=SuperSecretPassw0rd!",
            messages = listOf(Message(Role.USER, "Bearer abcdefghijklmnopqrstuv 4111111111111111 cvv 123")),
        )

        provider.completeStreaming(dirty) { }

        val blob = seen.single().systemPrompt.orEmpty() + seen.single().messages.single().content
        for (secret in listOf("SuperSecretPassw0rd!", "abcdefghijklmnopqrstuv", "4111111111111111", "cvv 123")) {
            assertFalse(secret in blob, "leaked $secret in: $blob")
        }
        assertTrue("password=SuperSecretPassw0rd!" in dirty.systemPrompt!!)
    }
}

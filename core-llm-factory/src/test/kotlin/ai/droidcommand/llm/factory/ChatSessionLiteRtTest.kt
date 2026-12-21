package ai.droidcommand.llm.factory

import ai.droidcommand.agent.InMemoryConversationStore
import ai.droidcommand.agent.Message
import ai.droidcommand.config.InMemorySecretsVault
import ai.droidcommand.llm.LlmConfig
import ai.droidcommand.llm.LlmProvider
import ai.droidcommand.llm.LlmRequest
import ai.droidcommand.llm.LlmResponse
import ai.droidcommand.llm.litert.LiteRtBackendKind
import ai.droidcommand.llm.litert.LiteRtDeviceCapabilities
import ai.droidcommand.llm.litert.LiteRtEngine
import ai.droidcommand.llm.litert.LiteRtModelRecord
import ai.droidcommand.llm.litert.LiteRtProviderResources
import ai.droidcommand.llm.litert.OnDeviceEngineSelection
import ai.droidcommand.remote.JdkHttpTransport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ChatSessionLiteRtTest {
    private val groq = CloudProviderCatalog.byId("groq")!!
    private val sha = "ab".repeat(32)
    private val record = LiteRtModelRecord(
        id = "litert-0123456789abcdef",
        displayName = "Gemma",
        fileName = "gemma.litertlm",
        sha256 = sha,
        sizeBytes = 8L,
        importedAtMillis = 1L,
        path = "/tmp/gemma.litertlm",
    )

    private class FakeEngine(private val tokens: List<String> = listOf("faster")) : LiteRtEngine {
        override val backend = LiteRtBackendKind.CPU
        val seen = mutableListOf<List<Message>>()

        override fun load() = Unit

        override fun generate(
            systemPrompt: String?,
            messages: List<Message>,
            maxTokens: Int,
            temperature: Double?,
            cancelled: () -> Boolean,
            onToken: (String) -> Boolean,
        ) {
            seen += messages
            for (token in tokens) if (!onToken(token)) return
        }

        override fun close() = Unit
    }

    private class FakeCloud : LlmProvider {
        override val config = LlmConfig("groq", "m")
        val requests = mutableListOf<LlmRequest>()

        override fun complete(request: LlmRequest): LlmResponse {
            requests += request
            return LlmResponse.Text("cloud")
        }
    }

    private fun resources(enabled: Boolean) = LiteRtProviderResources(
        enabled = { enabled },
        model = { if (it == record.id) record else null },
        preferredBackend = { LiteRtBackendKind.CPU },
        capabilities = { LiteRtDeviceCapabilities() },
        engineFor = { _, _ -> FakeEngine() },
    )

    private fun session(enabled: Boolean): Pair<ChatSession, FakeCloud> {
        val cloud = FakeCloud()
        val vault = InMemorySecretsVault().also { it.putSecret(groq.secretId, "gsk-test-key-1234567890") }
        val chat = ChatSession(
            vault,
            InMemoryConversationStore(),
            transport = JdkHttpTransport(),
            providerFor = { _, _ -> cloud },
            liteRt = resources(enabled),
        )
        return chat to cloud
    }

    @Test
    fun `a LiteRT turn answers on device and does not call the cloud provider`() {
        val (chat, cloud) = session(enabled = true)
        val reply = assertIs<ChatResult.Reply>(chat.sendLiteRt(record.id, "hello"))
        assertEquals("faster", reply.text)
        assertTrue(cloud.requests.isEmpty())
    }

    @Test
    fun `LiteRT think tags are stripped from the answer and not replayed as history`() {
        val engine = FakeEngine(tokens = listOf("<think>plan</think>", "ok"))
        val cloud = FakeCloud()
        val vault = InMemorySecretsVault().also { it.putSecret(groq.secretId, "gsk-test-key-1234567890") }
        val chat = ChatSession(
            vault,
            InMemoryConversationStore(),
            transport = JdkHttpTransport(),
            providerFor = { _, _ -> cloud },
            liteRt = LiteRtProviderResources(
                enabled = { true },
                model = { if (it == record.id) record else null },
                preferredBackend = { LiteRtBackendKind.CPU },
                capabilities = { LiteRtDeviceCapabilities() },
                engineFor = { _, _ -> engine },
            ),
        )
        val first = assertIs<ChatResult.Reply>(chat.sendLiteRt(record.id, "hi"))
        assertEquals("ok", first.text)
        assertEquals("plan", first.reasoning)
        assertIs<ChatResult.Reply>(chat.sendLiteRt(record.id, "again"))
        val replayed = engine.seen.last()
        assertTrue(replayed.any { it.content == "ok" && it.reasoning == null })
        assertTrue(replayed.none { "plan" in it.content || it.reasoning != null })
        assertTrue(cloud.requests.isEmpty())
    }

    @Test
    fun `a LiteRT turn with the switch off does not send and does not fall back to the cloud`() {
        val (chat, cloud) = session(enabled = false)
        val failure = assertIs<ChatResult.Failure>(chat.sendLiteRt(record.id, "hello"))
        assertEquals(OnDeviceEngineSelection.GATE_OFF_MESSAGE, failure.message)
        assertTrue(cloud.requests.isEmpty())
        val viaOnDevice = assertIs<ChatResult.Failure>(chat.sendOnDevice(record.id, "hello"))
        assertEquals(OnDeviceEngineSelection.GATE_OFF_MESSAGE, viaOnDevice.message)
    }
}

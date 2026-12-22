package ai.droidcommand.llm.factory

import ai.droidcommand.agent.AgentMode
import ai.droidcommand.agent.InMemoryConversationStore
import ai.droidcommand.agent.Initiator
import ai.droidcommand.agent.Message
import ai.droidcommand.agent.RetryPolicy
import ai.droidcommand.agent.ToolResult
import ai.droidcommand.agent.ToolRunner
import ai.droidcommand.agent.ToolSpec
import ai.droidcommand.config.InMemorySecretsVault
import ai.droidcommand.llm.LlmConfig
import ai.droidcommand.llm.LlmProvider
import ai.droidcommand.llm.LlmRequest
import ai.droidcommand.llm.LlmResponse
import ai.droidcommand.llm.litert.LiteRtBackendKind
import ai.droidcommand.llm.litert.LiteRtDeviceCapabilities
import ai.droidcommand.llm.litert.LiteRtEngine
import ai.droidcommand.llm.litert.LiteRtLlmProvider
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

    /** Replies with the next script in [replies] on each call. */
    private class Turns(private val replies: List<List<String>>) : LiteRtEngine {
        override val backend = LiteRtBackendKind.CPU
        var calls = 0
        override fun load() = Unit
        override fun generate(
            systemPrompt: String?,
            messages: List<Message>,
            maxTokens: Int,
            temperature: Double?,
            cancelled: () -> Boolean,
            onToken: (String) -> Boolean,
        ) {
            val tokens = replies.getOrElse(calls) { listOf("done") }
            calls++
            for (token in tokens) if (!onToken(token)) return
        }
        override fun close() = Unit
    }

    private class CountingRunner : ToolRunner {
        val ran = mutableListOf<String>()
        override fun run(
            toolName: String,
            input: Map<String, String>,
            retryPolicy: RetryPolicy,
            isCancelled: () -> Boolean,
            mode: AgentMode?,
            initiator: Initiator?,
            grantId: String?,
        ): ToolResult {
            ran += toolName
            return ToolResult.Success("12:00")
        }
    }

    private fun toolSession(engine: LiteRtEngine, toolsOn: Boolean): Pair<ChatSession, CountingRunner> {
        val vault = InMemorySecretsVault().also { it.putSecret(groq.secretId, "gsk-test-key-1234567890") }
        val chat = ChatSession(
            vault,
            InMemoryConversationStore(),
            transport = JdkHttpTransport(),
            providerFor = { _, _ -> FakeCloud() },
            liteRt = LiteRtProviderResources(
                enabled = { true },
                model = { if (it == record.id) record else null },
                preferredBackend = { LiteRtBackendKind.CPU },
                capabilities = { LiteRtDeviceCapabilities() },
                engineFor = { _, _ -> engine },
                toolsEnabled = { toolsOn },
            ),
        )
        val runner = CountingRunner()
        chat.setToolAccess(runner, listOf(ToolSpec("clock_now", "The time now")))
        return chat to runner
    }

    @Test
    fun `with faster engine tools on, a call runs through the session's runner and the model answers after it`() {
        val engine = Turns(listOf(listOf("<tool_call>{\"name\": \"clock_now\", \"arguments\": {}}</tool_call>"), listOf("It is noon.")))
        val (chat, runner) = toolSession(engine, toolsOn = true)
        val reply = assertIs<ChatResult.Reply>(chat.sendLiteRt(record.id, "what time is it?"))
        assertEquals("It is noon.", reply.text)
        assertEquals(listOf("clock_now"), runner.ran)
        assertEquals(2, engine.calls)
    }

    @Test
    fun `with faster engine tools off, nothing runs and the reply says why`() {
        val engine = Turns(listOf(listOf("Noon, I think.")))
        val (chat, runner) = toolSession(engine, toolsOn = false)
        val reply = assertIs<ChatResult.Reply>(chat.sendLiteRt(record.id, "what time is it?"))
        assertTrue(runner.ran.isEmpty())
        assertTrue(reply.notice.orEmpty().contains(LiteRtLlmProvider.TOOLS_NOTICE), reply.notice)
    }
}

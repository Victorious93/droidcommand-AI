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
import ai.droidcommand.llm.local.BackendKind
import ai.droidcommand.llm.local.GenerationRequest
import ai.droidcommand.llm.local.InferenceBackend
import ai.droidcommand.llm.local.ModelMetadata
import ai.droidcommand.llm.local.ModelRepository
import ai.droidcommand.remote.JdkHttpTransport
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Supervised phone control (and record-and-replay's AI planning, which reuses that ask) must use
 * [ChatSession.sendOnDevice], not [ChatSession.sendLocal]. [sendLocal] only sees the GGUF
 * [ModelRepository], so a Chat-selected `.litertlm` file used to fail with "Unknown on-device model".
 *
 * These tests build the same ChatSession wiring SupervisedAsk uses: GGUF resources plus LiteRT-LM
 * resources, then [ChatSession.sendOnDevice]. Fake backends only; no network.
 */
class SupervisedOnDeviceAskTest {
    private val groq = CloudProviderCatalog.byId("groq")!!
    private val dir: File = Files.createTempDirectory("supervised-on-device").toFile().also { it.deleteOnExit() }
    private val ggufBytes = "weights".toByteArray()
    private val litertRecord = LiteRtModelRecord(
        id = "litert-0123456789abcdef",
        displayName = "Gemma",
        fileName = "gemma.litertlm",
        sha256 = "ab".repeat(32),
        sizeBytes = 8L,
        importedAtMillis = 1L,
        path = "/tmp/gemma.litertlm",
    )

    private class FakeGguf : InferenceBackend {
        override val kind = BackendKind.CPU
        val seen = mutableListOf<GenerationRequest>()

        override fun load(modelPath: String, contextTokens: Int) = Unit

        override fun generate(request: GenerationRequest, onToken: (String) -> Boolean) {
            seen += request
            onToken("gguf-reply")
        }

        override fun unload() = Unit
    }

    private class FakeLiteRt : LiteRtEngine {
        override val backend = LiteRtBackendKind.CPU
        var generated = false

        override fun load() = Unit

        override fun generate(
            systemPrompt: String?,
            messages: List<Message>,
            maxTokens: Int,
            temperature: Double?,
            cancelled: () -> Boolean,
            onToken: (String) -> Boolean,
        ) {
            generated = true
            onToken("litert-reply")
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

    private fun repository() = ModelRepository(dir).also {
        File(dir, "m.gguf").writeBytes(ggufBytes)
        it.register(
            ModelMetadata("tiny", "Tiny", "m.gguf", ModelRepository.sha256Hex(ggufBytes.inputStream()), 2048),
        )
    }

    private fun liteRtResources(enabled: Boolean, engine: FakeLiteRt) = LiteRtProviderResources(
        enabled = { enabled },
        model = { if (it == litertRecord.id) litertRecord else null },
        preferredBackend = { LiteRtBackendKind.CPU },
        capabilities = { LiteRtDeviceCapabilities() },
        engineFor = { _, _ -> engine },
    )

    /**
     * Same shape as SupervisedAsk after the fix: GGUF list plus LiteRT-LM list, then sendOnDevice.
     * A cloud provider is injected only so a silent fallback would be visible.
     */
    private fun session(fasterEngineEnabled: Boolean): Fixture {
        val gguf = FakeGguf()
        val litert = FakeLiteRt()
        val cloud = FakeCloud()
        val vault = InMemorySecretsVault().also { it.putSecret(groq.secretId, "gsk-test-key-1234567890") }
        val chat = ChatSession(
            vault,
            InMemoryConversationStore(),
            transport = JdkHttpTransport(),
            providerFor = { _, _ -> cloud },
            local = LocalProviderResources(repository()) { gguf },
            liteRt = liteRtResources(fasterEngineEnabled, litert),
        )
        return Fixture(chat, cloud, gguf, litert)
    }

    private data class Fixture(
        val chat: ChatSession,
        val cloud: FakeCloud,
        val gguf: FakeGguf,
        val litert: FakeLiteRt,
    )

    @Test
    fun `sendLocal cannot see a LiteRT-LM id even when Faster engine knows that file`() {
        val fixture = session(fasterEngineEnabled = true)
        val unknown = assertIs<ChatResult.Failure>(fixture.chat.sendLocal(litertRecord.id, "propose a tap"))
        assertTrue(unknown.message.contains("Unknown on-device model"))
        assertTrue(fixture.cloud.requests.isEmpty())
        assertTrue(fixture.gguf.seen.isEmpty())
        assertFalse(fixture.litert.generated)
    }

    @Test
    fun `a selected GGUF model answers on llama cpp and does not use LiteRT-LM or the cloud`() {
        val fixture = session(fasterEngineEnabled = true)
        val reply = assertIs<ChatResult.Reply>(fixture.chat.sendOnDevice("tiny", "propose a tap"))
        assertEquals("gguf-reply", reply.text)
        assertTrue(fixture.cloud.requests.isEmpty())
        assertFalse(fixture.litert.generated)
        assertEquals(1, fixture.gguf.seen.size)
    }

    @Test
    fun `a selected LiteRT-LM model answers on the faster engine when that switch is on`() {
        val fixture = session(fasterEngineEnabled = true)
        val reply = assertIs<ChatResult.Reply>(fixture.chat.sendOnDevice(litertRecord.id, "propose a tap"))
        assertEquals("litert-reply", reply.text)
        assertTrue(fixture.cloud.requests.isEmpty())
        assertTrue(fixture.gguf.seen.isEmpty())
        assertTrue(fixture.litert.generated)
    }

    @Test
    fun `a selected LiteRT-LM model with Faster engine off fails clearly and does not fall back`() {
        val fixture = session(fasterEngineEnabled = false)
        val failure = assertIs<ChatResult.Failure>(fixture.chat.sendOnDevice(litertRecord.id, "propose a tap"))
        assertEquals(OnDeviceEngineSelection.GATE_OFF_MESSAGE, failure.message)
        assertTrue(failure.message.contains("Faster engine (LiteRT-LM) is off"))
        assertTrue(failure.message.contains("Turn it on"))
        assertTrue(fixture.cloud.requests.isEmpty())
        assertTrue(fixture.gguf.seen.isEmpty())
        assertFalse(fixture.litert.generated)
    }
}

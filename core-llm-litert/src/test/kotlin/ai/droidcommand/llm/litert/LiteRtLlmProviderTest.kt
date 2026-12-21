package ai.droidcommand.llm.litert

import ai.droidcommand.agent.Message
import ai.droidcommand.agent.Role
import ai.droidcommand.agent.ToolSpec
import ai.droidcommand.llm.LlmRequest
import ai.droidcommand.llm.LlmResponse
import ai.droidcommand.llm.OnDeviceStage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiteRtLlmProviderTest {
    private val sha = "cd".repeat(32)
    private val record = LiteRtModelRecord(
        id = "litert-0123456789abcdef",
        displayName = "Gemma",
        fileName = "gemma.litertlm",
        sha256 = sha,
        sizeBytes = 8L,
        importedAtMillis = 1L,
        path = "/tmp/gemma.litertlm",
    )

    private class FakeEngine(
        override val backend: LiteRtBackendKind,
        private val failLoad: Boolean = false,
        private val tokens: List<String> = listOf("hello", " world"),
    ) : LiteRtEngine {
        var loads = 0
        var closed = false

        override fun load() {
            loads++
            if (failLoad) throw LiteRtException("could not start ${backend.chatLabel}")
        }

        override fun generate(
            systemPrompt: String?,
            messages: List<Message>,
            maxTokens: Int,
            temperature: Double?,
            cancelled: () -> Boolean,
            onToken: (String) -> Boolean,
        ) {
            for (token in tokens) {
                if (cancelled() || !onToken(token)) return
            }
        }

        override fun close() {
            closed = true
        }
    }

    private fun request(tools: List<ToolSpec> = emptyList()) =
        LlmRequest(systemPrompt = null, messages = listOf(Message(Role.USER, "hi")), tools = tools)

    @Test
    fun `reports loading only on a cold start, then reading and writing`() {
        val provider = LiteRtLlmProvider(record, LiteRtBackendKind.CPU, LiteRtDeviceCapabilities(), engineFor = { _, b -> FakeEngine(b) })
        val stages = mutableListOf<OnDeviceStage>()
        provider.stream(request(), { false }, { stages += it }) {}
        assertEquals(listOf(OnDeviceStage.Loading, OnDeviceStage.Reading(null), OnDeviceStage.Writing), stages)
        stages.clear()
        provider.stream(request(), { false }, { stages += it }) {}
        assertEquals(2, stages.size)
        assertIs<OnDeviceStage.Reading>(stages[0])
        assertEquals(OnDeviceStage.Writing, stages[1])
    }

    @Test
    fun `GPU request on a phone without GPU uses CPU and records a fallback message`() {
        val engines = mutableListOf<LiteRtBackendKind>()
        val provider = LiteRtLlmProvider(
            record,
            LiteRtBackendKind.GPU,
            LiteRtDeviceCapabilities(),
            engineFor = { _, backend ->
                engines += backend
                FakeEngine(backend)
            },
        )
        val reply = assertIs<LlmResponse.Text>(provider.complete(request()))
        assertEquals("hello world", reply.content)
        assertEquals(listOf(LiteRtBackendKind.CPU), engines)
        assertEquals("GPU is not available on this phone, so this reply used CPU.", provider.fallbackNotice)
    }

    @Test
    fun `GPU load failure falls back to CPU with a load-failed message`() {
        val engines = mutableListOf<LiteRtBackendKind>()
        val provider = LiteRtLlmProvider(
            record,
            LiteRtBackendKind.GPU,
            LiteRtDeviceCapabilities.unknown(),
            engineFor = { _, backend ->
                engines += backend
                FakeEngine(backend, failLoad = backend == LiteRtBackendKind.GPU)
            },
        )
        val reply = assertIs<LlmResponse.Text>(provider.complete(request()))
        assertEquals("hello world", reply.content)
        assertEquals(listOf(LiteRtBackendKind.GPU, LiteRtBackendKind.CPU), engines)
        assertEquals("GPU could not start on this phone, so this reply used CPU.", provider.fallbackNotice)
    }

    @Test
    fun `think tags are stripped from the stream and collected as reasoning`() {
        val provider = LiteRtLlmProvider(
            record,
            LiteRtBackendKind.CPU,
            LiteRtDeviceCapabilities(),
            engineFor = { _, backend -> FakeEngine(backend, tokens = listOf("<think>hid", "den</think>", "ok")) },
        )
        val text = mutableListOf<String>()
        val reason = mutableListOf<String>()
        val reply = assertIs<LlmResponse.Text>(
            provider.stream(request(), onTextDelta = { text += it }, onReasoningDelta = { reason += it }),
        )
        assertEquals("ok", reply.content)
        assertEquals("hidden", reply.reasoning)
        assertEquals("ok", text.joinToString(""))
        assertEquals("hidden", reason.joinToString(""))
    }

    @Test
    fun `helper-bot tools are refused rather than silently ignored`() {
        val provider = LiteRtLlmProvider(
            record,
            LiteRtBackendKind.CPU,
            LiteRtDeviceCapabilities(),
            engineFor = { _, backend -> FakeEngine(backend) },
        )
        val error = assertIs<LlmResponse.Error>(
            provider.complete(request(tools = listOf(ToolSpec("clock", "now")))),
        )
        assertEquals(LiteRtLlmProvider.TOOLS_NOTICE, error.error.message)
    }

    @Test
    fun `resources hide the provider when the switch is off`() {
        var enabled = false
        val resources = LiteRtProviderResources(
            enabled = { enabled },
            model = { if (it == record.id) record else null },
            preferredBackend = { LiteRtBackendKind.CPU },
            capabilities = { LiteRtDeviceCapabilities() },
            engineFor = { _, backend -> FakeEngine(backend) },
        )
        assertTrue(resources.known(record.id))
        assertNull(resources.providerOrNull(record.id))
        enabled = true
        assertIs<LiteRtLlmProvider>(resources.providerOrNull(record.id))
    }
}

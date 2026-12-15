package ai.droidcommand.localapi

import ai.droidcommand.agent.Message
import ai.droidcommand.agent.Role
import ai.droidcommand.agent.ToolSpec
import ai.droidcommand.llm.LlmRequest
import ai.droidcommand.llm.LlmResponse
import ai.droidcommand.llm.litert.LiteRtBackendKind
import ai.droidcommand.llm.litert.LiteRtDeviceCapabilities
import ai.droidcommand.llm.litert.LiteRtEngine
import ai.droidcommand.llm.litert.LiteRtModelRecord
import ai.droidcommand.llm.litert.LiteRtProviderResources
import ai.droidcommand.llm.litert.OnDeviceEnginePick
import ai.droidcommand.llm.litert.OnDeviceEngineSelection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LocalShareOnDeviceTest {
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

    private class FakeEngine : LiteRtEngine {
        override val backend = LiteRtBackendKind.CPU
        var lastSystem: String? = null
        var lastMessages: List<Message> = emptyList()

        override fun load() = Unit

        override fun generate(
            systemPrompt: String?,
            messages: List<Message>,
            maxTokens: Int,
            temperature: Double?,
            cancelled: () -> Boolean,
            onToken: (String) -> Boolean,
        ) {
            lastSystem = systemPrompt
            lastMessages = messages
            onToken("faster")
        }

        override fun close() = Unit
    }

    private class RecordingGguf(
        private val model: LocalShareModel? = LocalShareModel("gguf-1", "Tiny"),
        private val reply: String = "gguf",
        private val asTool: Boolean = false,
    ) : LocalShareCompleter {
        var calls = 0
        var lastTurn: LocalShareTurn? = null

        override fun loadedModel(): LocalShareModel? = model

        override fun complete(
            turn: LocalShareTurn,
            cancelled: () -> Boolean,
            onDelta: (String) -> Unit,
        ): LocalShareCompletion {
            calls++
            lastTurn = turn
            if (asTool) return LocalShareCompletion.Failed(LocalSharePolicy.TOOLS_REFUSED)
            onDelta(reply)
            return LocalShareCompletion.Text(reply, 1, 1)
        }
    }

    private fun resources(enabled: Boolean, engine: FakeEngine = FakeEngine()) = LiteRtProviderResources(
        enabled = { enabled },
        model = { if (it == record.id) record else null },
        preferredBackend = { LiteRtBackendKind.CPU },
        capabilities = { LiteRtDeviceCapabilities() },
        engineFor = { _, _ -> engine },
    )

    private fun turn() = LocalShareTurn(null, listOf(Message(Role.USER, "hi")), 16, null)

    @Test
    fun `LiteRT path answers text with empty tools and never a cloud fallback`() {
        val engine = FakeEngine()
        val completer = LiteRtShareCompleter(resources(enabled = true, engine)) { record.id }
        val model = completer.loadedModel()!!
        assertEquals(record.id, model.id)
        val text = assertIs<LocalShareCompletion.Text>(completer.complete(turn()))
        assertEquals("faster", text.content)
        assertEquals(listOf(Message(Role.USER, "hi")), engine.lastMessages)
        val provider = resources(enabled = true).providerOrNull(record.id)!!
        val refused = provider.complete(
            LlmRequest(
                systemPrompt = null,
                messages = listOf(Message(Role.USER, "hi")),
                tools = listOf(ToolSpec("shell", "run a command")),
            ),
        )
        assertIs<LlmResponse.Error>(refused)
    }

    @Test
    fun `LiteRT with the switch off does not fall through to GGUF or the cloud`() {
        val gguf = RecordingGguf()
        val liteRt = LiteRtShareCompleter(resources(enabled = false)) { record.id }
        val pick = OnDeviceEngineSelection.decide(
            selectedId = record.id,
            ggufIds = setOf("gguf-1"),
            liteRtIds = setOf(record.id),
            fasterEngineEnabled = false,
        )
        assertIs<OnDeviceEnginePick.LiteRtOff>(pick)
        val completer = OnDeviceShareCompleter(gguf, liteRt) { pick }
        val failed = assertIs<LocalShareCompletion.Failed>(completer.complete(turn()))
        assertEquals(OnDeviceEngineSelection.GATE_OFF_MESSAGE, failed.message)
        assertEquals(0, gguf.calls)
    }

    @Test
    fun `a GGUF selection still serves GGUF`() {
        val gguf = RecordingGguf()
        val liteRt = LiteRtShareCompleter(resources(enabled = true)) { record.id }
        val completer = OnDeviceShareCompleter(gguf, liteRt) {
            OnDeviceEnginePick.Gguf("gguf-1")
        }
        val text = assertIs<LocalShareCompletion.Text>(completer.complete(turn()))
        assertEquals("gguf", text.content)
        assertEquals(1, gguf.calls)
    }

    @Test
    fun `a missing cloud selection with no resident GGUF is not a cloud reply`() {
        val gguf = RecordingGguf(model = null)
        val liteRt = LiteRtShareCompleter(resources(enabled = true)) { null }
        val completer = OnDeviceShareCompleter(gguf, liteRt) {
            OnDeviceEnginePick.Missing(OnDeviceEngineSelection.MISSING_MESSAGE)
        }
        val failed = assertIs<LocalShareCompletion.Failed>(completer.complete(turn()))
        assertTrue(failed.message.contains("Nothing was sent"))
        assertEquals(0, gguf.calls)
        assertNull(completer.loadedModel())
    }

    @Test
    fun `custom assistant tools are never offered on either engine`() {
        val gguf = RecordingGguf()
        val liteRt = LiteRtShareCompleter(resources(enabled = true)) { record.id }
        val completer = OnDeviceShareCompleter(gguf, liteRt) { OnDeviceEnginePick.LiteRt(record.id) }
        completer.complete(
            LocalShareTurn(
                systemPrompt = "assistant personality and shell tool",
                messages = listOf(Message(Role.USER, "hi")),
                maxTokens = 16,
                temperature = null,
            ),
        )
        val provider = resources(enabled = true).providerOrNull(record.id)!!
        val reply = provider.complete(
            LlmRequest(
                systemPrompt = "assistant personality",
                messages = listOf(Message(Role.USER, "hi")),
                tools = emptyList(),
            ),
        )
        assertIs<LlmResponse.Text>(reply)
        val asTool = RecordingGguf(asTool = true)
        val refused = OnDeviceShareCompleter(asTool, liteRt) { OnDeviceEnginePick.Gguf("gguf-1") }
            .complete(turn())
        val failed = assertIs<LocalShareCompletion.Failed>(refused)
        assertTrue(failed.message.contains("does not run tools"))
    }
}

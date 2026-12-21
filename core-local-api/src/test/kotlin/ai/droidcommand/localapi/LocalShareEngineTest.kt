package ai.droidcommand.localapi

import ai.droidcommand.agent.Message
import ai.droidcommand.agent.Role
import ai.droidcommand.llm.LlmRequest
import ai.droidcommand.llm.LlmResponse
import ai.droidcommand.llm.local.BackendKind
import ai.droidcommand.llm.local.GenerationRequest
import ai.droidcommand.llm.local.InferenceBackend
import ai.droidcommand.llm.local.LocalProviderPool
import ai.droidcommand.llm.local.ModelMetadata
import ai.droidcommand.llm.local.ModelRepository
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LocalShareEngineTest {
    private val dir: File = Files.createTempDirectory("local-share-models").toFile().also { it.deleteOnExit() }
    private val content = "tiny-model-bytes".toByteArray()
    private val sha = ModelRepository.sha256Hex(content.inputStream())

    private fun repo(): ModelRepository {
        File(dir, "m.gguf").writeBytes(content)
        return ModelRepository(dir).also {
            it.register(ModelMetadata("m", "M", "m.gguf", sha, 2048))
        }
    }

    @Test
    fun `serves the resident GGUF with empty tools and no cloud path`() {
        val repository = repo()
        val backend = RecordingBackend()
        val pool = LocalProviderPool(repository, null) { backend }
        assertNull(pool.residentId())
        pool.provider("m")
        assertEquals("m", pool.residentId())
        val completer = LocalModelShareCompleter(pool, repository) { "m" }
        val model = completer.loadedModel()!!
        assertEquals("m", model.id)
        val result = completer.complete(
            LocalShareTurn(
                systemPrompt = "sys",
                messages = listOf(Message(Role.USER, "hi")),
                maxTokens = 32,
                temperature = 0.0,
            ),
        )
        val text = assertIs<LocalShareCompletion.Text>(result)
        assertEquals("Hello", text.content)
        assertNull(backend.lastRequest!!.grammar)
        assertTrue(backend.lastRequest!!.messages.isNotEmpty())
        pool.closeAll()
        assertNull(pool.residentId())
    }

    @Test
    fun `no loaded model is NoModel never a cloud reply`() {
        val repository = repo()
        val pool = LocalProviderPool(repository, null) { RecordingBackend() }
        val completer = LocalModelShareCompleter(pool, repository) { null }
        assertNull(completer.loadedModel())
        val result = completer.complete(
            LocalShareTurn(null, listOf(Message(Role.USER, "hi")), 16, null),
        )
        assertIs<LocalShareCompletion.NoModel>(result)
    }

    @Test
    fun `a tool-shaped local reply is refused as text-only`() {
        val repository = repo()
        val provider = object : ai.droidcommand.llm.StreamingLlmProvider {
            override val config = ai.droidcommand.llm.LlmConfig(provider = "local", model = "m")
            override fun complete(request: LlmRequest): LlmResponse =
                stream(request, onTextDelta = {}, onReasoningDelta = {})
            override fun stream(
                request: LlmRequest,
                onTextDelta: (String) -> Unit,
                onReasoningDelta: (String) -> Unit,
            ): LlmResponse {
                assertTrue(request.tools.isEmpty())
                return LlmResponse.ToolCall("shell", emptyMap(), "1")
            }
        }
        val completer = object : LocalShareCompleter {
            override fun loadedModel() = LocalShareModel("m", "M")
            override fun complete(
                turn: LocalShareTurn,
                cancelled: () -> Boolean,
                onDelta: (String) -> Unit,
            ): LocalShareCompletion {
                val response = provider.stream(
                    LlmRequest(turn.systemPrompt, turn.messages, tools = emptyList()),
                ) {}
                return when (response) {
                    is LlmResponse.ToolCall -> LocalShareCompletion.Failed(LocalSharePolicy.TOOLS_REFUSED)
                    is LlmResponse.Text -> LocalShareCompletion.Text(response.content, 1, 1)
                    is LlmResponse.Error -> LocalShareCompletion.Failed(response.error.message)
                }
            }
        }
        val failed = assertIs<LocalShareCompletion.Failed>(
            completer.complete(LocalShareTurn(null, listOf(Message(Role.USER, "x")), 8, null)),
        )
        assertTrue(failed.message.contains("does not run tools"))
        assertFalse(LocalSharePolicy.TOOL_KEYS.isEmpty())
    }
}

private class RecordingBackend : InferenceBackend {
    override val kind: BackendKind = BackendKind.CPU
    var lastRequest: GenerationRequest? = null
    override fun load(modelPath: String, contextTokens: Int) = Unit
    override fun generate(request: GenerationRequest, onToken: (String) -> Boolean) {
        lastRequest = request
        if (!onToken("Hel")) return
        onToken("lo")
    }
    override fun unload() = Unit
}

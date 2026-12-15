package ai.droidcommand.localapi

import ai.droidcommand.agent.Message
import ai.droidcommand.agent.estimateTokens
import ai.droidcommand.llm.LlmRequest
import ai.droidcommand.llm.LlmResponse
import ai.droidcommand.llm.local.LocalProviderPool
import ai.droidcommand.llm.local.ModelRepository

data class LocalShareModel(val id: String, val displayName: String)

data class LocalShareTurn(
    val systemPrompt: String?,
    val messages: List<Message>,
    val maxTokens: Int,
    val temperature: Double?,
)

sealed class LocalShareCompletion {
    data class Text(val content: String, val promptTokens: Int, val completionTokens: Int) : LocalShareCompletion()
    data class Failed(val message: String) : LocalShareCompletion()
    data object NoModel : LocalShareCompletion()
}

/**
 * The only way the HTTP server asks a model for text. Implementations must not offer tools and
 * must not call a cloud or PC-hosted provider.
 */
interface LocalShareCompleter {
    fun loadedModel(): LocalShareModel?

    fun complete(
        turn: LocalShareTurn,
        cancelled: () -> Boolean = { false },
        onDelta: (String) -> Unit = {},
    ): LocalShareCompletion
}

/**
 * Serves the GGUF already loaded (or selected) on this phone through [LocalProviderPool]. Tools are
 * never offered. There is no cloud or PC-hosted parameter, so there is no fallback path.
 */
class LocalModelShareCompleter(
    private val pool: LocalProviderPool,
    private val repository: ModelRepository,
    private val selectedId: () -> String?,
) : LocalShareCompleter {
    override fun loadedModel(): LocalShareModel? {
        val id = pool.residentId() ?: selectedId()?.takeIf { it.isNotBlank() } ?: return null
        val meta = repository.get(id) ?: return null
        return LocalShareModel(id, meta.displayName)
    }

    override fun complete(
        turn: LocalShareTurn,
        cancelled: () -> Boolean,
        onDelta: (String) -> Unit,
    ): LocalShareCompletion {
        val model = loadedModel() ?: return LocalShareCompletion.NoModel
        val provider = try {
            pool.provider(model.id)
        } catch (e: Exception) {
            return LocalShareCompletion.Failed(e.message ?: "The on-phone model could not be loaded.")
        }
        val request = LlmRequest(
            systemPrompt = turn.systemPrompt,
            messages = turn.messages,
            tools = emptyList(),
            temperature = turn.temperature,
            maxOutputTokens = turn.maxTokens,
        )
        val response = try {
            provider.stream(request, cancelled, onDelta)
        } catch (e: Exception) {
            return LocalShareCompletion.Failed(e.message ?: "The on-phone model failed.")
        }
        return shareCompletion(response, turn)
    }
}

internal fun shareCompletion(response: LlmResponse, turn: LocalShareTurn): LocalShareCompletion =
    when (response) {
        is LlmResponse.Text -> {
            val promptTokens = estimateTokens((turn.systemPrompt ?: "") + turn.messages.joinToString("") { it.content })
            val completionTokens = estimateTokens(response.content)
            LocalShareCompletion.Text(response.content, promptTokens, completionTokens)
        }
        is LlmResponse.ToolCall -> LocalShareCompletion.Failed(LocalSharePolicy.TOOLS_REFUSED)
        is LlmResponse.Error -> LocalShareCompletion.Failed(response.error.message)
    }

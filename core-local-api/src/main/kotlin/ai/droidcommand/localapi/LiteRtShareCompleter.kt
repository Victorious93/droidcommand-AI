package ai.droidcommand.localapi

import ai.droidcommand.llm.LlmRequest
import ai.droidcommand.llm.litert.LiteRtProviderResources
import ai.droidcommand.llm.litert.OnDeviceEngineSelection

/**
 * Serves a `.litertlm` file already imported on this phone. Tools are never offered. The Faster
 * engine switch staying off is a spoken failure, not a silent GGUF or cloud fallback.
 */
class LiteRtShareCompleter(
    private val resources: LiteRtProviderResources,
    private val selectedId: () -> String?,
) : LocalShareCompleter {
    override fun loadedModel(): LocalShareModel? {
        val id = selectedId()?.takeIf { it.isNotBlank() } ?: return null
        val record = resources.model(id) ?: return null
        return LocalShareModel(id, record.displayName)
    }

    override fun complete(
        turn: LocalShareTurn,
        cancelled: () -> Boolean,
        onDelta: (String) -> Unit,
    ): LocalShareCompletion {
        val id = selectedId()?.takeIf { it.isNotBlank() } ?: return LocalShareCompletion.NoModel
        if (resources.model(id) == null) return LocalShareCompletion.NoModel
        if (!resources.enabled()) {
            return LocalShareCompletion.Failed(OnDeviceEngineSelection.GATE_OFF_MESSAGE)
        }
        val provider = resources.providerOrNull(id)
            ?: return LocalShareCompletion.Failed(OnDeviceEngineSelection.GATE_OFF_MESSAGE)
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
            return LocalShareCompletion.Failed(e.message ?: "The faster engine failed.")
        }
        return shareCompletion(response, turn)
    }
}

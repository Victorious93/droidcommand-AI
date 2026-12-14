package ai.droidcommand.llm.litert

import ai.droidcommand.llm.LlmConfig
import ai.droidcommand.llm.LlmError
import ai.droidcommand.llm.LlmRequest
import ai.droidcommand.llm.LlmResponse
import ai.droidcommand.llm.StreamingLlmProvider

/**
 * [StreamingLlmProvider] for a `.litertlm` file. Loads lazily. Helper-bot tools and structured output are refused
 * rather than silently ignored. Web search is the caller's job (ChatSession skips it on the on-device path).
 */
class LiteRtLlmProvider(
    private val record: LiteRtModelRecord,
    private val requestedBackend: LiteRtBackendKind,
    private val caps: LiteRtDeviceCapabilities,
    private val engineFor: (LiteRtModelRecord, LiteRtBackendKind) -> LiteRtEngine,
    override val config: LlmConfig = LlmConfig(provider = "litertlm", model = record.id),
) : StreamingLlmProvider {
    @Volatile
    var fallbackNotice: String? = null
        private set

    private var engine: LiteRtEngine? = null

    override fun complete(request: LlmRequest): LlmResponse {
        val sb = StringBuilder()
        val r = stream(request) { sb.append(it) }
        return if (r is LlmResponse.Text) LlmResponse.Text(sb.toString()) else r
    }

    override fun stream(request: LlmRequest, onTextDelta: (String) -> Unit): LlmResponse =
        stream(request, { false }, onTextDelta)

    @Synchronized
    fun stream(request: LlmRequest, cancelled: () -> Boolean, onTextDelta: (String) -> Unit): LlmResponse {
        if (request.responseFormat != null) {
            return LlmResponse.Error(LlmError.ModelUnavailable("The faster engine does not support structured output."))
        }
        if (request.tools.isNotEmpty()) {
            return LlmResponse.Error(LlmError.ModelUnavailable(TOOLS_NOTICE))
        }
        if (cancelled()) return LlmResponse.Text("")
        val loaded = try {
            ensureLoaded()
        } catch (e: LiteRtException) {
            return LlmResponse.Error(LlmError.ModelUnavailable(e.message ?: LiteRtModelFile.UNAVAILABLE))
        } catch (e: UnsatisfiedLinkError) {
            return LlmResponse.Error(LlmError.ModelUnavailable(LiteRtModelFile.UNAVAILABLE))
        } catch (e: Exception) {
            return LlmResponse.Error(LlmError.ModelUnavailable(e.message ?: e.javaClass.simpleName))
        }
        val sb = StringBuilder()
        return try {
            loaded.generate(
                systemPrompt = request.systemPrompt,
                messages = request.messages,
                maxTokens = request.maxOutputTokens ?: config.maxOutputTokens ?: DEFAULT_MAX_TOKENS,
                temperature = request.temperature ?: config.temperature,
                cancelled = cancelled,
            ) { delta ->
                if (cancelled()) {
                    false
                } else {
                    sb.append(delta)
                    onTextDelta(delta)
                    true
                }
            }
            LlmResponse.Text(sb.toString())
        } catch (e: LiteRtException) {
            LlmResponse.Error(LlmError.ModelUnavailable(e.message ?: LiteRtModelFile.UNAVAILABLE))
        }
    }

    fun requestStop() {
        engine?.requestStop()
    }

    @Synchronized
    fun close() {
        engine?.close()
        engine = null
    }

    private fun ensureLoaded(): LiteRtEngine {
        engine?.let { return it }
        val choice = LiteRtBackendSelector.resolve(requestedBackend, caps)
        fallbackNotice = choice.message
        return try {
            start(choice.backend).also { engine = it }
        } catch (first: Exception) {
            if (choice.backend == LiteRtBackendKind.CPU) throw wrap(first)
            fallbackNotice = LiteRtBackendSelector.loadFailedFallbackMessage(choice.backend)
            try {
                start(LiteRtBackendKind.CPU).also { engine = it }
            } catch (second: Exception) {
                throw wrap(second)
            }
        }
    }

    private fun start(backend: LiteRtBackendKind): LiteRtEngine {
        val created = engineFor(record, backend)
        created.load()
        return created
    }

    private fun wrap(e: Exception): LiteRtException =
        e as? LiteRtException ?: LiteRtException(e.message ?: e.javaClass.simpleName, e)

    companion object {
        const val TOOLS_NOTICE = "The faster engine does not offer helper-bot tools yet, so this reply was written without them."
        const val DEFAULT_MAX_TOKENS = 512
    }
}

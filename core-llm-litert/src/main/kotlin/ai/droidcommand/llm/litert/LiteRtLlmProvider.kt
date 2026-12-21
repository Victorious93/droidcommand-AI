package ai.droidcommand.llm.litert

import ai.droidcommand.llm.LlmConfig
import ai.droidcommand.llm.LlmError
import ai.droidcommand.llm.LlmRequest
import ai.droidcommand.llm.LlmResponse
import ai.droidcommand.llm.OnDeviceStage
import ai.droidcommand.llm.ReadingSpeed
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

    /** This model's prompt-reading speed, measured on each reply, for the "time left" estimate. */
    private val readingSpeed = ReadingSpeed()

    override fun complete(request: LlmRequest): LlmResponse {
        val sb = StringBuilder()
        val r = stream(request) { sb.append(it) }
        return if (r is LlmResponse.Text) LlmResponse.Text(sb.toString()) else r
    }

    override fun stream(request: LlmRequest, onTextDelta: (String) -> Unit): LlmResponse =
        stream(request, { false }, onTextDelta)

    fun stream(request: LlmRequest, cancelled: () -> Boolean, onTextDelta: (String) -> Unit): LlmResponse =
        stream(request, cancelled, {}, onTextDelta)

    /** As the cancellable [stream], and also reports Loading (cold start only), Reading and Writing to [onStage]. */
    @Synchronized
    fun stream(
        request: LlmRequest,
        cancelled: () -> Boolean,
        onStage: (OnDeviceStage) -> Unit,
        onTextDelta: (String) -> Unit,
    ): LlmResponse {
        val stage: (OnDeviceStage) -> Unit = { runCatching { onStage(it) } }
        if (request.responseFormat != null) {
            return LlmResponse.Error(LlmError.ModelUnavailable("The faster engine does not support structured output."))
        }
        if (request.tools.isNotEmpty()) {
            return LlmResponse.Error(LlmError.ModelUnavailable(TOOLS_NOTICE))
        }
        if (cancelled()) return LlmResponse.Text("")
        if (engine == null) stage(OnDeviceStage.Loading)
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
        // A rough size (about four characters a token); it only has to be consistent from one reply to the next.
        val promptTokens = ((request.systemPrompt?.length ?: 0) + request.messages.sumOf { it.content.length }) / CHARS_PER_TOKEN
        val readingStarted = System.currentTimeMillis()
        var wrote = false
        stage(OnDeviceStage.Reading(readingSpeed.secondsLeft(promptTokens)))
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
                    if (!wrote) {
                        wrote = true
                        readingSpeed.record(promptTokens, System.currentTimeMillis() - readingStarted)
                        stage(OnDeviceStage.Writing)
                    }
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
        private const val CHARS_PER_TOKEN = 4
    }
}

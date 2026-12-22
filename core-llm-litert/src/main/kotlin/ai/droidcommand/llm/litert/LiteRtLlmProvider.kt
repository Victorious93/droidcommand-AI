package ai.droidcommand.llm.litert

import ai.droidcommand.llm.LlmConfig
import ai.droidcommand.llm.LlmError
import ai.droidcommand.llm.LlmRequest
import ai.droidcommand.llm.LlmResponse
import ai.droidcommand.llm.OnDeviceStage
import ai.droidcommand.llm.ReadingSpeed
import ai.droidcommand.llm.StreamingLlmProvider
import ai.droidcommand.llm.ThinkTagSplitter
import ai.droidcommand.llm.local.LocalToolProtocol
import ai.droidcommand.llm.local.LocalToolSupport

/**
 * [StreamingLlmProvider] for a `.litertlm` file. Loads lazily. Structured output is refused rather than silently
 * ignored. Web search is the caller's job (ChatSession skips it on the on-device path).
 *
 * Helper-bot tools (plan R1 step 2, 2026-12-22) are offered only when [toolsAllowed] says the owner switched them on
 * (Advanced → Faster engine tools, off by default). The model is then told about the tools in the same
 * `<tool_call>` format as the GGUF engine ([LocalToolProtocol]) and its finished reply is parsed strictly before
 * anything can run. Unlike llama.cpp, LiteRT-LM is not held to a grammar here, so a malformed call is refused
 * (nothing runs) rather than prevented. Every call still goes through the caller's runner, allow-list and approvals.
 */
class LiteRtLlmProvider(
    private val record: LiteRtModelRecord,
    private val requestedBackend: LiteRtBackendKind,
    private val caps: LiteRtDeviceCapabilities,
    private val engineFor: (LiteRtModelRecord, LiteRtBackendKind) -> LiteRtEngine,
    override val config: LlmConfig = LlmConfig(provider = "litertlm", model = record.id),
    private val toolsAllowed: () -> Boolean = { false },
) : StreamingLlmProvider {
    @Volatile
    var fallbackNotice: String? = null
        private set

    private var engine: LiteRtEngine? = null

    /** This model's prompt-reading speed, measured on each reply, for the "time left" estimate. */
    private val readingSpeed = ReadingSpeed()

    /** Whether helper-bot tools may be offered to this model now, with the sentence to show when not. Does not load it. */
    fun toolSupport(): LocalToolSupport =
        if (runCatching(toolsAllowed).getOrDefault(false)) LocalToolSupport(true, TOOLS_ON) else LocalToolSupport(false, TOOLS_NOTICE)

    override fun complete(request: LlmRequest): LlmResponse =
        stream(request, onTextDelta = {}, onReasoningDelta = {})

    override fun stream(
        request: LlmRequest,
        onTextDelta: (String) -> Unit,
        onReasoningDelta: (String) -> Unit,
    ): LlmResponse = stream(request, { false }, {}, onReasoningDelta, onTextDelta)

    fun stream(request: LlmRequest, cancelled: () -> Boolean, onTextDelta: (String) -> Unit): LlmResponse =
        stream(request, cancelled, onStage = {}, onTextDelta = onTextDelta)

    /** As the cancellable [stream], and also reports Loading (cold start only), Reading and Writing to [onStage]. */
    @Synchronized
    fun stream(
        request: LlmRequest,
        cancelled: () -> Boolean,
        onStage: (OnDeviceStage) -> Unit,
        onReasoningDelta: (String) -> Unit = {},
        onTextDelta: (String) -> Unit,
    ): LlmResponse {
        val stage: (OnDeviceStage) -> Unit = { runCatching { onStage(it) } }
        if (request.responseFormat != null) {
            return LlmResponse.Error(LlmError.ModelUnavailable("The faster engine does not support structured output."))
        }
        val tools = request.tools
        if (tools.isNotEmpty()) {
            if (!toolSupport().supported) return LlmResponse.Error(LlmError.ModelUnavailable(TOOLS_NOTICE))
            LocalToolProtocol.unusableNames(tools).takeIf { it.isNotEmpty() }?.let {
                return LlmResponse.Error(LlmError.ModelUnavailable("The faster engine cannot offer tools with these names: ${it.joinToString(", ")}"))
            }
        }
        // With tools offered, the model is told about them in the system text and sees earlier calls and results as plain turns.
        val systemPrompt = if (tools.isEmpty()) request.systemPrompt else listOfNotNull(request.systemPrompt, LocalToolProtocol.systemBlock(tools)).joinToString("\n\n")
        val messages = if (tools.isEmpty()) request.messages else LocalToolProtocol.render(request.messages)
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
        // A rough size (about four characters a token); it only has to be consistent from one reply to the next.
        val promptTokens = ((systemPrompt?.length ?: 0) + messages.sumOf { it.content.length }) / CHARS_PER_TOKEN
        val readingStarted = System.currentTimeMillis()
        var wrote = false
        stage(OnDeviceStage.Reading(readingSpeed.secondsLeft(promptTokens)))
        val splitter = ThinkTagSplitter()
        fun forward(delta: String) {
            val piece = splitter.feed(delta)
            if (piece.text.isNotEmpty()) onTextDelta(piece.text)
            if (piece.reasoning.isNotEmpty()) onReasoningDelta(piece.reasoning)
        }
        fun finishText(): LlmResponse.Text {
            val rest = splitter.finish()
            if (rest.text.isNotEmpty()) onTextDelta(rest.text)
            if (rest.reasoning.isNotEmpty()) onReasoningDelta(rest.reasoning)
            return LlmResponse.Text(splitter.answer(), reasoning = splitter.reasoning())
        }
        // With tools offered, text is held back until the reply can no longer be a tool call, so a call is never shown as text.
        val raw = StringBuilder()
        var forwarded = tools.isEmpty()
        return try {
            loaded.generate(
                systemPrompt = systemPrompt,
                messages = messages,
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
                    raw.append(delta)
                    if (forwarded) {
                        forward(delta)
                    } else if (!LocalToolProtocol.mayBeCall(raw.toString())) {
                        forwarded = true
                        forward(raw.toString())
                    }
                    true
                }
            }
            if (tools.isEmpty() || cancelled()) return finishText()
            val parsed = LocalToolProtocol.parse(raw.toString(), tools)
            // A reply so short it never stopped looking like the start of a call (e.g. "<") is still text.
            if (parsed is LlmResponse.Text) {
                if (!forwarded && raw.isNotEmpty()) forward(raw.toString())
                return finishText()
            }
            parsed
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
        const val TOOLS_NOTICE =
            "The faster engine offers helper-bot tools only when Advanced → Faster engine tools is on, so this reply was written without them."
        const val TOOLS_ON = "Faster engine tools are on: this model is told about the tools, and a call it writes is checked before anything runs."
        const val DEFAULT_MAX_TOKENS = 512
        private const val CHARS_PER_TOKEN = 4
    }
}

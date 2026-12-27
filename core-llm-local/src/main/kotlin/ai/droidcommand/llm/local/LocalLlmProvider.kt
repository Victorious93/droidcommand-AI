package ai.droidcommand.llm.local

import ai.droidcommand.llm.LlmConfig
import ai.droidcommand.llm.LlmError
import ai.droidcommand.llm.LlmRequest
import ai.droidcommand.llm.LlmResponse
import ai.droidcommand.llm.OnDeviceStage
import ai.droidcommand.llm.ReadingSpeed
import ai.droidcommand.llm.StreamingLlmProvider
import ai.droidcommand.llm.ThinkTagSplitter
import java.io.IOException

/**
 * [StreamingLlmProvider] for [ai.droidcommand.llm.ProviderType.LOCAL] models.
 * Loads lazily on first use, and only from a path [ModelRepository.verify]
 * has just reported [ModelCheck.Verified]; a missing or tampered model
 * yields [LlmError.ModelUnavailable] and never reaches the backend.
 *
 * Tool calls are supported for one combination only ([toolSupport], [LocalToolProtocol]): a backend that samples
 * under a grammar, and a model whose own chat template defines `<tool_call>` blocks. The reply is then held to
 * "ordinary text, or up to [LocalToolProtocol.MAX_CALLS] well-formed calls to an offered tool" while it is generated
 * and checked again before it is returned as [LlmResponse.ToolCall]. Any other combination, and structured output,
 * is refused rather than silently ignored, with [LlmError.ModelUnavailable] — NOT
 * [LlmError.InvalidResponse]. The distinction matters to
 * [ai.droidcommand.llm.ModelRouter]: it falls back to the next provider on
 * `ModelUnavailable` but never on `InvalidResponse`, and the agent planner
 * always sends tools, so a local-first router would otherwise fail every
 * planning request instead of using its cloud provider. Calls are
 * serialized, since a loaded native context is not safe to share.
 *
 * The conversation is fitted to the model's context window before it reaches the backend ([ContextFit]): a chat sends its
 * whole history each turn, and a small window would otherwise refuse every turn once the history grew past it. The oldest
 * turns are left out; a newest message that cannot fit on its own is refused with a message that says why.
 *
 * Before the first load the file's own GGUF metadata is read ([GgufMetadataReader]): a file [GgufCompatibility] can name
 * as not a chat model is refused with what to do instead, the window is never larger than the one the model was trained
 * with, and the RAM estimate uses the model's real cache cost. A file whose metadata cannot be read is left to
 * [ModelRepository.verify] and llama.cpp to judge. A load failure reports llama.cpp's own reason with the file's
 * architecture and GGUF version.
 */
class LocalLlmProvider(
    private val modelId: String,
    private val repository: ModelRepository,
    private val backend: InferenceBackend,
    override val config: LlmConfig = LlmConfig(provider = "local", model = modelId),
    private val memory: DeviceMemory? = null,
    private val admission: ModelLoadAdmission? = null,
    private val peakProbe: ProcessMemoryProbe? = null,
) : StreamingLlmProvider {
    private var loaded = false
    private var reportedAdmission = false

    /** The file's own metadata, read once per load cycle. `null` inside means unreadable or not parseable. */
    private var inspected: Inspection? = null

    private class Inspection(val metadata: GgufMetadata?)

    /** This model's prompt-reading speed, measured on each reply, for the "time left" estimate. */
    private val readingSpeed = ReadingSpeed()

    override fun complete(request: LlmRequest): LlmResponse =
        stream(request, onTextDelta = {}, onReasoningDelta = {})

    override fun stream(
        request: LlmRequest,
        onTextDelta: (String) -> Unit,
        onReasoningDelta: (String) -> Unit,
    ): LlmResponse = stream(request, { false }, {}, onReasoningDelta, onTextDelta)

    /**
     * As [stream], but stops when [cancelled] turns true: before the model is loaded, and after any token. What was
     * generated up to then is returned as [LlmResponse.Text] (possibly empty); the caller, which owns [cancelled],
     * decides what a stopped reply means. [requestStop] makes a stop take effect while the prompt is still being read.
     */
    fun stream(request: LlmRequest, cancelled: () -> Boolean, onTextDelta: (String) -> Unit): LlmResponse =
        stream(request, cancelled, onStage = {}, onTextDelta = onTextDelta)

    /**
     * As the cancellable [stream], and also reports [OnDeviceStage]s to [onStage]: Loading before a cold load, Reading
     * before the prompt is read, Writing at the first generated piece (also while text is held back for a possible
     * tool call). A failing [onStage] changes nothing about the reply.
     */
    @Synchronized
    fun stream(
        request: LlmRequest,
        cancelled: () -> Boolean,
        onStage: (OnDeviceStage) -> Unit,
        onReasoningDelta: (String) -> Unit = {},
        onTextDelta: (String) -> Unit,
    ): LlmResponse {
        val stage: (OnDeviceStage) -> Unit = { runCatching { onStage(it) } }
        if (request.responseFormat != null) return unsupported("structured output")
        val meta = repository.get(modelId) ?: return LlmResponse.Error(LlmError.ModelUnavailable("Unknown model '$modelId'"))
        val gguf = inspect()
        val tools = request.tools
        if (tools.isNotEmpty()) {
            if (!LocalToolProtocol.support(gguf, backend).supported) return unsupported("tool calling")
            LocalToolProtocol.unusableNames(tools).takeIf { it.isNotEmpty() }?.let {
                return LlmResponse.Error(LlmError.ModelUnavailable("Local provider cannot offer tools with these names: ${it.joinToString(", ")}"))
            }
        }
        // With tools offered, the model is told about them in the system text and sees earlier calls and results as plain turns.
        val systemPrompt = if (tools.isEmpty()) request.systemPrompt else listOfNotNull(request.systemPrompt, LocalToolProtocol.systemBlock(tools)).joinToString("\n\n")
        val history = if (tools.isEmpty()) request.messages else LocalToolProtocol.render(request.messages)
        if (gguf != null) GgufCompatibility.problem(gguf)?.let { return LlmResponse.Error(LlmError.ModelUnavailable(it)) }
        val contextTokens = GgufCompatibility.contextTokens(meta.contextTokens, gguf)
        // Decided before the model is loaded: loading a multi-gigabyte file only to refuse the message would be wasted work.
        var maxTokens = ContextFit.replyBudget(contextTokens, request.maxOutputTokens ?: config.maxOutputTokens ?: DEFAULT_MAX_TOKENS)
        var prompt = ContextFit.fit(systemPrompt, history, ContextFit.promptBudget(contextTokens, maxTokens))
        if (!prompt.fits) {
            return LlmResponse.Error(
                LlmError.ModelUnavailable(
                    "This message is too long for the on-device model: its context window is $contextTokens tokens. " +
                        "Shorten the message, or use a cloud provider.",
                ),
            )
        }
        if (cancelled()) return LlmResponse.Text("")
        try {
            if (!loaded) {
                val size = meta.sizeBytes
                // Preserve the pre-existing stock-Android RAM rejection order. With an
                // active OS governor, let it propose a smaller context first; RamFit
                // still checks the final approved context before native allocation.
                if (admission == null && memory != null && size != null) {
                    val snap = memory.snapshot()
                    val fit = RamFit.assess(size, contextTokens, snap.totalBytes, snap.availableBytes, gguf?.kvBytesPerToken())
                    if (fit.verdict == RamFitVerdict.TOO_BIG) {
                        return LlmResponse.Error(LlmError.ModelUnavailable(fit.reason))
                    }
                }
                when (val check = repository.verify(modelId)) {
                    is ModelCheck.Missing -> return LlmResponse.Error(
                        LlmError.ModelUnavailable(
                            "The model file is no longer there (${check.path}). Add the model again.",
                        ),
                    )
                    is ModelCheck.Mismatch -> return LlmResponse.Error(
                        LlmError.ModelUnavailable(
                            "The file for '${meta.displayName}' changed after it was added (SHA-256 mismatch, got ${check.actual}); " +
                                "refusing to load it. Remove the model and add it again.",
                        ),
                    )
                    is ModelCheck.Rejected -> return LlmResponse.Error(
                        LlmError.ModelUnavailable("Model '$modelId' failed its integrity check (${check.detail}); refusing to load"),
                    )
                    is ModelCheck.Verified -> {
                        if (cancelled()) return LlmResponse.Text("")
                        val actualBytes = java.io.File(check.path).length().coerceAtLeast(0)
                        val decision = admission?.let { policy ->
                            runCatching {
                                policy.decide(modelId, size ?: actualBytes, GgufQuant.fromFileName(meta.fileName), gguf, contextTokens)
                            }.getOrElse { ModelLoadDecision.Refused("Memory admission failed: ${it.message ?: "unknown error"}") }
                        } ?: ModelLoadDecision.Unavailable

                        var approved = false
                        var contextForLoad = contextTokens
                        when (decision) {
                            is ModelLoadDecision.Refused -> return LlmResponse.Error(LlmError.ModelUnavailable(decision.reason))
                            is ModelLoadDecision.Accepted -> {
                                approved = true
                                if (decision.contextTokens !in 1..contextTokens) {
                                    reportFailed("CANCELLED", "Memory governor returned an invalid context window")
                                    return LlmResponse.Error(LlmError.ModelUnavailable("Invalid memory-governor context decision"))
                                }
                                contextForLoad = decision.contextTokens
                                if (contextForLoad != contextTokens) {
                                    val smallerReply = ContextFit.replyBudget(
                                        contextForLoad,
                                        request.maxOutputTokens ?: config.maxOutputTokens ?: DEFAULT_MAX_TOKENS,
                                    )
                                    val smallerPrompt = ContextFit.fit(
                                        systemPrompt,
                                        history,
                                        ContextFit.promptBudget(contextForLoad, smallerReply),
                                    )
                                    if (!smallerPrompt.fits) {
                                        reportFailed("CANCELLED", "Latest message will not fit the granted context window")
                                        return LlmResponse.Error(
                                            LlmError.ModelUnavailable(
                                                "The model's safe context was reduced to $contextForLoad tokens; shorten the message.",
                                            ),
                                        )
                                    }
                                    maxTokens = smallerReply
                                    prompt = smallerPrompt
                                }
                            }
                            ModelLoadDecision.Unavailable -> Unit
                        }

                        if (memory != null && size != null) {
                            val snap = memory.snapshot()
                            val fit = RamFit.assess(size, contextForLoad, snap.totalBytes, snap.availableBytes, gguf?.kvBytesPerToken())
                            if (fit.verdict == RamFitVerdict.TOO_BIG) {
                                if (approved) reportFailed("CANCELLED", "Stock memory safety check refused the load")
                                return LlmResponse.Error(LlmError.ModelUnavailable(fit.reason))
                            }
                        }
                        if (cancelled()) {
                            if (approved) reportFailed("CANCELLED", "Owner cancelled before model load")
                            return LlmResponse.Text("")
                        }
                        val loadStarted = System.currentTimeMillis()
                        // Only measured when an OS governor approved the load; the stock path does not touch /proc.
                        val peakSession = if (approved) runCatching { peakProbe?.let { LoadPeakSession(it) } }.getOrNull() else null
                        stage(OnDeviceStage.Loading)
                        try {
                            backend.load(check.path, contextForLoad)
                        } catch (e: InferenceException) {
                            // Only learn an OOM/alloc failure from a recognizable native message.
                            // Unsupported architectures and corrupt files must not inflate RAM calibration.
                            val message = e.message ?: "model load failed"
                            val isMemoryFailure = listOf("out of memory", "allocation failed", "cannot allocate memory")
                                .any { message.contains(it, ignoreCase = true) }
                            if (approved) reportFailed(if (isMemoryFailure) "ALLOC_FAILED" else "RUNTIME_ERROR", message)
                            return LlmResponse.Error(LlmError.ModelUnavailable(loadFailure(meta, gguf, e)))
                        }
                        loaded = true
                        reportedAdmission = approved
                        if (approved) {
                            runCatching {
                                admission?.onLoadedMeasured(
                                    modelId,
                                    size ?: actualBytes,
                                    System.currentTimeMillis() - loadStarted,
                                    runCatching { peakSession?.finish() }.getOrNull(),
                                )
                            }
                        }
                    }
                }
            }
            val sb = StringBuilder()
            val promptTokens = (systemPrompt?.let { ContextFit.estimateTokens(it) } ?: 0) +
                prompt.messages.sumOf { ContextFit.estimateTokens(it.content) }
            val readingStarted = System.currentTimeMillis()
            var wrote = false
            stage(OnDeviceStage.Reading(readingSpeed.secondsLeft(promptTokens)))
            val splitter = ThinkTagSplitter()
            fun forward(chunk: String) {
                val piece = splitter.feed(chunk)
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
            var forwarded = if (tools.isEmpty()) 0 else -1
            backend.generate(
                GenerationRequest(
                    systemPrompt = systemPrompt,
                    messages = prompt.messages,
                    maxTokens = maxTokens,
                    temperature = request.temperature ?: config.temperature,
                    grammar = if (tools.isEmpty()) null else LocalToolProtocol.grammar(tools),
                ),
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
                    if (forwarded >= 0) {
                        forward(delta)
                    } else if (!LocalToolProtocol.mayBeCall(sb.toString())) {
                        forwarded = 0
                        forward(sb.toString())
                    }
                    true
                }
            }
            if (tools.isEmpty() || cancelled()) return finishText()
            val parsed = LocalToolProtocol.parse(sb.toString(), tools)
            // A reply so short it never stopped looking like the start of a call (e.g. "<") is still text.
            if (parsed is LlmResponse.Text) {
                if (forwarded < 0 && sb.isNotEmpty()) forward(sb.toString())
                return finishText()
            }
            return parsed
        } catch (e: InferenceException) {
            return LlmResponse.Error(LlmError.ModelUnavailable(e.message ?: "inference failed"))
        }
    }

    /**
     * Whether this model, on this backend, can be offered tools. Reads the file's GGUF metadata (cached per load
     * cycle); it does not load the model. A caller offers tools only when this says so, and shows [LocalToolSupport.reason]
     * otherwise.
     */
    @Synchronized
    fun toolSupport(): LocalToolSupport = LocalToolProtocol.support(inspect(), backend)

    /**
     * Asks a [stream] running on another thread to stop as soon as the backend can, even before its first token.
     * Not synchronized on purpose: [stream] holds the lock for the whole reply. The caller's `cancelled` must also be
     * true, or the stopped call is reported as an ordinary (short or empty) reply.
     */
    fun requestStop() = backend.requestStop()

    /** True only after a successful load. Looking this up does not load, unload, or create a backend. */
    @Synchronized
    fun isLoaded(): Boolean = loaded

    /** Measures only a context already loaded through ordinary admission. Never loads or switches a model. */
    @Synchronized
    internal fun benchmarkWarm(cancelled: () -> Boolean, nanoTime: () -> Long, task: LabTask? = null): WarmBenchmarkSample? =
        if (loaded) measureWarmBenchmark(backend, cancelled, peakProbe, task, nanoTime) else null

    /** Releases the native context; the next call reloads (and re-verifies) the model. */
    @Synchronized
    fun close() {
        if (loaded) {
            backend.unload()
            if (reportedAdmission) runCatching { admission?.onUnloaded(modelId) }
        }
        loaded = false
        reportedAdmission = false
        inspected = null
    }

    private fun reportFailed(outcome: String, detail: String) {
        runCatching { admission?.onLoadFailed(modelId, outcome, detail.take(256)) }
    }

    private fun inspect(): GgufMetadata? {
        inspected?.let { return it.metadata }
        val file = repository.fileFor(modelId)
        val metadata = if (file != null && file.isFile) {
            try {
                (GgufMetadataReader.read(file) as? GgufMetadataResult.Valid)?.metadata
            } catch (_: IOException) {
                null
            }
        } else {
            null
        }
        inspected = Inspection(metadata)
        return metadata
    }

    private fun loadFailure(meta: ModelMetadata, gguf: GgufMetadata?, e: InferenceException): String {
        val what = gguf?.let { " (architecture '${it.architecture ?: "unknown"}', GGUF v${it.version})" }.orEmpty()
        val native = e.message?.takeIf { it.isNotBlank() } ?: "no reason given"
        return "Could not load '${meta.displayName}'$what: $native. " +
            "If the file was copied from a PC, copy it again in case it is incomplete; if it is a very new model, it may need " +
            "a newer llama.cpp than this app includes. A smaller quantization helps when memory is the limit."
    }

    private fun unsupported(what: String) =
        LlmResponse.Error(LlmError.ModelUnavailable("Local provider cannot serve requests that need $what"))

    companion object {
        const val DEFAULT_MAX_TOKENS = 512
    }
}

/**
 * The loaded on-device models of one process: at most one at a time, shared by every chat that uses it.
 *
 * Without this each `ChatSession` loaded its own copy of the model (the chat screen, an assist request and a recreated
 * screen would each hold several gigabytes), and nothing freed a copy whose owner simply went away. [provider] closes
 * any other loaded model first, so switching models frees the previous one before the next loads. Closing waits for a
 * reply that is being generated on that model.
 */
class LocalProviderPool(
    private val repository: ModelRepository,
    private val memory: DeviceMemory? = null,
    private val admission: ModelLoadAdmission? = null,
    private val peakProbe: ProcessMemoryProbe? = null,
    private val backendFactory: () -> InferenceBackend,
) {
    // Legacy positional call sites (repository, memory, factory) predate
    // the optional OS-governor parameter. Keep their exact constructor valid.
    constructor(repository: ModelRepository, memory: DeviceMemory?, backendFactory: () -> InferenceBackend) :
        this(repository, memory, null, null, backendFactory)

    private val providers = LinkedHashMap<String, LocalLlmProvider>()
    private var resident: String? = null

    /**
     * The model id last handed out by [provider], or null if nothing is resident. Other apps that share this pool
     * (the on-phone model server) use this so they serve the same copy Chat already loaded, not a second one.
     */
    @Synchronized
    fun residentId(): String? = resident

    /** The provider for [modelId], created on first use. Throws what [backendFactory] throws (e.g. no native library). */
    @Synchronized
    fun provider(modelId: String): LocalLlmProvider {
        providers.filterKeys { it != modelId }.values.forEach { it.close() }
        resident = modelId
        return providers.getOrPut(modelId) { LocalLlmProvider(modelId, repository, backendFactory(), memory = memory, admission = admission, peakProbe = peakProbe) }
    }

    /**
     * Whether [modelId] currently has a native context. Looks up an existing provider only — it does not create one,
     * load, or unload.
     */
    @Synchronized
    fun isLoaded(modelId: String): Boolean = providers[modelId]?.isLoaded() == true

    /** Call off the UI thread. Serialized with model switches and with chat on the resident provider. */
    @Synchronized
    fun benchmarkWarm(
        modelId: String,
        cancelled: () -> Boolean = { false },
        nanoTime: () -> Long = System::nanoTime,
    ): WarmBenchmarkSample? = providers[modelId]?.benchmarkWarm(cancelled, nanoTime)

    /** Same resident-only path as the standard speed test. */
    @Synchronized
    fun runLabTask(modelId: String, task: LabTask, cancelled: () -> Boolean): WarmBenchmarkSample? =
        providers[modelId]?.benchmarkWarm(cancelled, System::nanoTime, task)

    /** Unloads [modelId] if it is loaded, e.g. before its file is deleted. */
    @Synchronized
    fun close(modelId: String) {
        providers.remove(modelId)?.close()
        if (resident == modelId) resident = null
    }

    @Synchronized
    fun closeAll() {
        providers.values.forEach { it.close() }
        providers.clear()
        resident = null
    }
}

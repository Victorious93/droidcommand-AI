package ai.droidcommand.llm.local.android

import ai.droidcommand.agent.Message
import ai.droidcommand.agent.Role
import ai.droidcommand.llm.local.BackendKind
import ai.droidcommand.llm.local.BackendSelector
import ai.droidcommand.llm.local.DeviceCapabilities
import ai.droidcommand.llm.local.GenerationRequest
import ai.droidcommand.llm.local.InferenceBackend
import ai.droidcommand.llm.local.InferenceException
import ai.droidcommand.llm.local.Utf8StreamDecoder

/**
 * [InferenceBackend] backed by the llama.cpp JNI shim ([llama_jni.cpp]). CPU and Vulkan are built
 * (the backend is chosen at model-load time, so [kind] is fixed per instance); OpenCL is not built
 * and is rejected. Requesting [BackendKind.VULKAN] where no Vulkan device exists fails in [load]
 * with [InferenceException] instead of falling back to the CPU, so a GPU benchmark can never
 * silently measure the CPU. [create] picks from what the device actually reports. The Vulkan path
 * is compiled only: it has never run on a GPU.
 *
 * `load`/`generate`/`unload` are not internally synchronized: [ai.droidcommand.llm.local.LocalLlmProvider]
 * already serializes them (a loaded native context is not safe to share), and this class has no other
 * caller. [requestStop] is the exception: it is meant to be called from another thread while `generate`
 * runs, and shares a small lock with `unload` so the native context cannot be freed under it.
 */
class LlamaCppBackend
    @JvmOverloads
    constructor(
        override val kind: BackendKind = BackendKind.CPU,
    ) : InferenceBackend {
        init {
            require(kind == BackendKind.CPU || kind == BackendKind.VULKAN) { "$kind backend is not built" }
        }

        /** The shim adds llama.cpp's grammar sampler ahead of the others when a request carries a grammar. */
        override val supportsGrammar: Boolean get() = true

        @Volatile
        private var handle: Long = 0L

        // Held while requestStop touches the native context and while unload takes the handle away.
        private val handleLock = Any()

        override fun load(modelPath: String, contextTokens: Int) {
            check(handle == 0L) { "load() called on an already-loaded backend; call unload() first" }
            handle = nativeLoad(modelPath, contextTokens, if (kind == BackendKind.VULKAN) BACKEND_VULKAN else BACKEND_CPU)
            if (handle == 0L) {
                // nativeLoad throws InferenceException on failure before returning 0, so reaching
                // here with a zero handle and no pending exception would itself be a native bug.
                throw InferenceException("llama.cpp returned no context and raised no exception")
            }
        }

        override fun generate(request: GenerationRequest, onToken: (String) -> Boolean) {
            generateWithTokenCount(request, onToken)
        }

        override fun generateWithTokenCount(request: GenerationRequest, onToken: (String) -> Boolean): Int? {
            val h = handle
            check(h != 0L) { "generate() called before load()" }
            val turns = request.messages.filter { it.role != Role.SYSTEM }
            val roles = turns.map { roleName(it.role) }.toTypedArray()
            val contents = turns.map(Message::content).toTypedArray()
            val emit = onToken
            val decoder = Utf8StreamDecoder()
            var stopped = false
            val generated = nativeGenerateCounted(
                h,
                request.systemPrompt,
                roles,
                contents,
                request.maxTokens,
                request.temperature ?: DEFAULT_TEMPERATURE,
                request.grammar,
                object : TokenSink {
                    override fun onToken(bytes: ByteArray): Boolean {
                        // A token may end mid-character; only complete characters are forwarded.
                        val text = decoder.push(bytes)
                        if (text.isEmpty()) return true
                        val keepGoing = emit(text)
                        if (!keepGoing) stopped = true
                        return keepGoing
                    }
                },
            )
            if (!stopped) {
                val tail = decoder.flush()
                if (tail.isNotEmpty() && !emit(tail)) stopped = true
            }
            return generated.takeIf { it >= 0 && !stopped }
        }

        /**
         * Ends a [generate] that is running on another thread: between tokens, and also inside the prompt
         * evaluation that precedes the first token (llama.cpp's abort callback). The stopped call returns
         * normally with whatever text it had produced.
         */
        override fun requestStop() {
            synchronized(handleLock) {
                val h = handle
                if (h != 0L) nativeRequestStop(h)
            }
        }

        override fun unload() {
            val h = synchronized(handleLock) {
                val current = handle
                handle = 0L
                current
            }
            if (h == 0L) return
            nativeUnload(h)
        }

        /**
         * llama.cpp's built-in chat templates render "system"/"user"/"assistant" turns; [Role.TOOL]
         * (a past tool result without a call id — [ai.droidcommand.llm.local.LocalLlmProvider] rewrites
         * the ones that have an id into user turns before they get here) has no standard chat-template
         * role, so it is passed through as "tool" best-effort: templates that define a tool role
         * render it, templates that don't will render it however they render an unrecognized role.
         * Not verified against a real template — revisit once Phase E can test this on a device.
         */
        private fun roleName(role: Role): String =
            when (role) {
                Role.SYSTEM -> "system"
                Role.USER -> "user"
                Role.ASSISTANT -> "assistant"
                Role.TOOL -> "tool"
            }

        private external fun nativeLoad(modelPath: String, contextTokens: Int, backend: Int): Long

        private external fun nativeGenerateCounted(
            handle: Long,
            systemPrompt: String?,
            roles: Array<String>,
            contents: Array<String>,
            maxTokens: Int,
            temperature: Double,
            grammar: String?,
            sink: TokenSink,
        ): Int

        private external fun nativeRequestStop(handle: Long)

        private external fun nativeUnload(handle: Long)

        companion object {
            private const val DEFAULT_TEMPERATURE = 0.0
            private const val BACKEND_CPU = 0
            private const val BACKEND_VULKAN = 1

            /** What this build and device can actually run, from ggml's device registry (not declared). */
            fun probeCapabilities(): DeviceCapabilities = capabilitiesFromMask(LlamaProbe.nativeProbe())

            /** Picks a backend via [BackendSelector] from the probed capabilities; [override] wins only if supported. */
            fun create(override: BackendKind? = null): LlamaCppBackend =
                LlamaCppBackend(BackendSelector.select(probeCapabilities(), override))

            init {
                System.loadLibrary("dca_llama_jni")
            }
        }
    }

/**
 * Called from native code (`llama_jni.cpp`'s `CallBooleanMethod(sink, onToken, ...)`) only for
 * generated tokens with nonempty raw bytes. A dedicated interface rather than `(String) -> Boolean` directly: Kotlin
 * function types compile to `kotlin.jvm.functions.Function1` with a boxed `Object invoke(Object)`,
 * which would need JNI-side unboxing; this keeps the native call signature primitive.
 */
interface TokenSink {
    /** One token's raw UTF-8 bytes, which may end in the middle of a character. Return `false` to stop. */
    fun onToken(bytes: ByteArray): Boolean
}

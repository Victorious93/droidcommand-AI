package ai.droidcommand.llm.litert

import ai.droidcommand.agent.Message

/** Thrown when LiteRT-LM cannot load or run. [message] is safe to show to the owner. */
class LiteRtException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/**
 * The seam the Android LiteRT-LM SDK implements. JVM tests use a fake. Nothing here links native code.
 */
interface LiteRtEngine : AutoCloseable {
    val backend: LiteRtBackendKind

    /** Loads the `.litertlm` at the path this engine was built for. Throws [LiteRtException] on failure. */
    fun load()

    /**
     * Streams generated text to [onToken]; stops forwarding when [onToken] returns false or [cancelled] is true.
     * History is the full chat so far (the caller owns it). A long-lived native conversation is not required.
     */
    fun generate(
        systemPrompt: String?,
        messages: List<Message>,
        maxTokens: Int,
        temperature: Double?,
        cancelled: () -> Boolean,
        onToken: (String) -> Boolean,
    )

    /** Asks a running [generate] to return soon. Safe from any thread. The default does nothing. */
    fun requestStop() {}

    override fun close()
}

/** Used when the native library is missing (emulator, x86, load error). Always fails with a plain sentence. */
class UnavailableLiteRtEngine(
    override val backend: LiteRtBackendKind = LiteRtBackendKind.CPU,
    private val reason: String = LiteRtModelFile.UNAVAILABLE,
) : LiteRtEngine {
    override fun load(): Unit = throw LiteRtException(reason)

    override fun generate(
        systemPrompt: String?,
        messages: List<Message>,
        maxTokens: Int,
        temperature: Double?,
        cancelled: () -> Boolean,
        onToken: (String) -> Boolean,
    ): Unit = throw LiteRtException(reason)

    override fun close() = Unit
}

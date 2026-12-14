package ai.droidcommand.llm.litert.android

import ai.droidcommand.agent.Message
import ai.droidcommand.agent.Role
import ai.droidcommand.llm.litert.LiteRtBackendKind
import ai.droidcommand.llm.litert.LiteRtEngine
import ai.droidcommand.llm.litert.LiteRtException
import ai.droidcommand.llm.litert.LiteRtModelFile
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.MessageCallback
import com.google.ai.edge.litertlm.SamplerConfig
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import com.google.ai.edge.litertlm.Message as LiteRtMessage

/**
 * LiteRT-LM SDK wrapper. Construction does not load native code; [load] does. A missing `.so`
 * (x86 emulator, non-arm64 phone) becomes [LiteRtException] with [LiteRtModelFile.UNAVAILABLE].
 */
class LiteRtAndroidEngine(
    private val modelPath: String,
    override val backend: LiteRtBackendKind,
    private val nativeLibraryDir: String = "",
    private val cacheDir: String? = null,
) : LiteRtEngine {
    private val lock = Any()
    private var engine: Engine? = null
    private var conversation: Conversation? = null
    private val stop = AtomicBoolean(false)

    override fun load() {
        synchronized(lock) {
            if (engine != null) return
            val created = try {
                Engine(
                    EngineConfig(
                        modelPath = modelPath,
                        backend = sdkBackend(),
                        cacheDir = cacheDir,
                    ),
                )
            } catch (e: LinkageError) {
                throw LiteRtException(LiteRtModelFile.UNAVAILABLE, e)
            } catch (e: Exception) {
                throw LiteRtException(e.message ?: e.javaClass.simpleName, e)
            }
            try {
                created.initialize()
            } catch (e: LinkageError) {
                runCatching { created.close() }
                throw LiteRtException(LiteRtModelFile.UNAVAILABLE, e)
            } catch (e: Exception) {
                runCatching { created.close() }
                throw LiteRtException(e.message ?: e.javaClass.simpleName, e)
            }
            engine = created
        }
    }

    override fun generate(
        systemPrompt: String?,
        messages: List<Message>,
        maxTokens: Int,
        temperature: Double?,
        cancelled: () -> Boolean,
        onToken: (String) -> Boolean,
    ) {
        stop.set(false)
        val engine = synchronized(lock) { engine } ?: throw LiteRtException("The faster engine is not loaded.")
        val lastUser = messages.lastOrNull { it.role == Role.USER }
            ?: throw LiteRtException("There is no user message to send.")
        val prior = messages.dropLastWhile { it !== lastUser }
            .dropLast(1)
            .mapNotNull(::toLiteRt)
        val conversation = try {
            engine.createConversation(
                ConversationConfig(
                    systemInstruction = systemPrompt?.takeIf { it.isNotBlank() }?.let { Contents.of(it) },
                    initialMessages = prior,
                    automaticToolCalling = false,
                    samplerConfig = temperature?.let { SamplerConfig(topK = 40, topP = 0.95, temperature = it) },
                    maxOutputToken = maxTokens.takeIf { it > 0 },
                ),
            )
        } catch (e: Exception) {
            throw LiteRtException(e.message ?: e.javaClass.simpleName, e)
        }
        synchronized(lock) {
            this.conversation?.close()
            this.conversation = conversation
        }
        val done = CountDownLatch(1)
        val error = arrayOfNulls<Throwable>(1)
        try {
            conversation.sendMessageAsync(
                LiteRtMessage.user(lastUser.content),
                object : MessageCallback {
                    override fun onMessage(message: LiteRtMessage) {
                        val chunk = message.toString()
                        if (chunk.isEmpty()) return
                        if (cancelled() || stop.get() || !onToken(chunk)) {
                            runCatching { conversation.cancelProcess() }
                        }
                    }

                    override fun onDone() {
                        done.countDown()
                    }

                    override fun onError(throwable: Throwable) {
                        error[0] = throwable
                        done.countDown()
                    }
                },
            )
            if (!done.await(GENERATE_TIMEOUT_MINUTES, TimeUnit.MINUTES)) {
                runCatching { conversation.cancelProcess() }
                throw LiteRtException("The faster engine did not finish in time.")
            }
            error[0]?.let { throw LiteRtException(it.message ?: it.javaClass.simpleName, it) }
        } catch (e: LiteRtException) {
            throw e
        } catch (e: LinkageError) {
            throw LiteRtException(LiteRtModelFile.UNAVAILABLE, e)
        } catch (e: Exception) {
            throw LiteRtException(e.message ?: e.javaClass.simpleName, e)
        } finally {
            synchronized(lock) {
                if (this.conversation === conversation) this.conversation = null
            }
            runCatching { conversation.close() }
        }
    }

    override fun requestStop() {
        stop.set(true)
        synchronized(lock) { conversation }?.let { runCatching { it.cancelProcess() } }
    }

    override fun close() {
        synchronized(lock) {
            runCatching { conversation?.close() }
            conversation = null
            runCatching { engine?.close() }
            engine = null
        }
    }

    private fun sdkBackend(): Backend = when (backend) {
        LiteRtBackendKind.CPU -> Backend.CPU()
        LiteRtBackendKind.GPU -> Backend.GPU()
        LiteRtBackendKind.NPU -> Backend.NPU(nativeLibraryDir)
    }

    private fun toLiteRt(message: Message): LiteRtMessage? {
        val text = message.content
        if (text.isBlank()) return null
        return when (message.role) {
            Role.USER -> LiteRtMessage.user(text)
            Role.ASSISTANT -> LiteRtMessage.model(text)
            Role.SYSTEM -> LiteRtMessage.system(text)
            Role.TOOL -> null
        }
    }

    companion object {
        private const val GENERATE_TIMEOUT_MINUTES = 10L
    }
}

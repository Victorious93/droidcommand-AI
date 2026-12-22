package ai.droidcommand.llm.litert

/**
 * What ChatSession needs to run a LiteRT-LM turn: the owner's toggle, the imported `.litertlm` files,
 * the backend they picked, and a factory that builds an [LiteRtEngine] (real SDK on Android, fake in tests).
 */
class LiteRtProviderResources(
    val enabled: () -> Boolean,
    val model: (String) -> LiteRtModelRecord?,
    val preferredBackend: () -> LiteRtBackendKind,
    val capabilities: () -> LiteRtDeviceCapabilities,
    val engineFor: (LiteRtModelRecord, LiteRtBackendKind) -> LiteRtEngine,
    /** The owner's "Faster engine tools" switch (off by default): whether helper-bot tools may be offered. */
    val toolsEnabled: () -> Boolean = { false },
) {
    private val lock = Any()
    private val providers = HashMap<String, LiteRtLlmProvider>()

    fun known(modelId: String): Boolean = model(modelId) != null

    fun providerOrNull(modelId: String): LiteRtLlmProvider? {
        if (!enabled()) return null
        val record = model(modelId) ?: return null
        return synchronized(lock) {
            providers.getOrPut(modelId) {
                LiteRtLlmProvider(record, preferredBackend(), capabilities(), engineFor, toolsAllowed = toolsEnabled)
            }
        }
    }

    fun close() {
        synchronized(lock) {
            providers.values.forEach { it.close() }
            providers.clear()
        }
    }
}

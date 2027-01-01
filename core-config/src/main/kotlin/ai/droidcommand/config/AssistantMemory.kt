package ai.droidcommand.config

/** Stable, model-independent slots. No caller can provide an arbitrary vault key. */
enum class MemoryTopic(val title: String, internal val key: String) {
    ABOUT("About me", "victor.memory.v1.about"),
    STYLE("Response preferences", "victor.memory.v1.style"),
    PROJECT("Current project", "victor.memory.v1.project"),
    LESSON("Lessons learned", "victor.memory.v1.lesson"),
}

/**
 * One owner-reviewed note per topic, separate from automatic retrieval and training.
 * All operations run on the caller's IO dispatcher. Compare against the last reviewed
 * value under the same singleton vault lock to prevent stale edits or stale sends.
 */
class AssistantMemory(private val vault: EncryptedSecretsVault) {
    companion object {
        const val LIMIT = 480

        fun valid(text: String): Boolean =
            text.isNotBlank() && text.length <= LIMIT && text.none { it.isISOControl() && it != '\n' && it != '\r' && it != '\t' }
    }

    fun read(topic: MemoryTopic): String? = synchronized(vault) {
        val value = vault.getSecret(topic.key)
        if (value == null) {
            check(vault.inspect(topic.key) == SecretState.Absent) { "Memory unavailable" }
        } else {
            check(valid(value)) { "Invalid saved note" }
        }
        value
    }

    fun save(topic: MemoryTopic, previous: String?, draft: String): String = synchronized(vault) {
        require(valid(draft)) { "Invalid note" }
        check(read(topic) == previous) { "Memory changed" }
        val value = draft.trim()
        vault.putSecret(topic.key, value)
        value
    }

    fun forget(topic: MemoryTopic, previous: String) = synchronized(vault) {
        check(read(topic) == previous) { "Memory changed" }
        vault.revokeSecret(topic.key)
    }

    /** The UI must first show exactly this note and receive a fresh one-question confirmation. */
    fun reviewedNote(topic: MemoryTopic, shown: String): String = synchronized(vault) {
        check(read(topic) == shown) { "Memory changed" }
        shown
    }
}

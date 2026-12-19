package ai.droidcommand.triggers

import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.readText
import kotlin.io.path.writeText

interface TriggerStore {
    fun list(): List<TriggerRule>
    fun get(id: String): TriggerRule?
    fun save(rule: TriggerRule)
    fun delete(id: String): Boolean
}

class InMemoryTriggerStore : TriggerStore {
    private val items = LinkedHashMap<String, TriggerRule>()

    @Synchronized override fun list(): List<TriggerRule> = items.values.toList()

    @Synchronized override fun get(id: String): TriggerRule? = items[id]

    @Synchronized override fun save(rule: TriggerRule) {
        items[rule.id] = rule
    }

    @Synchronized override fun delete(id: String): Boolean = items.remove(id) != null
}

/** Line-based file like check-ins. Rules that fail validation on load are dropped. */
class FileTriggerStore(private val file: Path) : TriggerStore {
    private val lock = Any()

    override fun list(): List<TriggerRule> = synchronized(lock) { load() }

    override fun get(id: String): TriggerRule? = synchronized(lock) { load().firstOrNull { it.id == id } }

    override fun save(rule: TriggerRule) {
        synchronized(lock) {
            val current = load()
            val index = current.indexOfFirst { it.id == rule.id }
            val next = if (index < 0) current + rule else current.toMutableList().also { it[index] = rule }
            persist(next)
        }
    }

    override fun delete(id: String): Boolean = synchronized(lock) {
        val current = load()
        val next = current.filterNot { it.id == id }
        if (next.size == current.size) return false
        persist(next)
        true
    }

    private fun load(): List<TriggerRule> {
        if (!Files.isRegularFile(file)) return emptyList()
        val text = runCatching { file.readText() }.getOrElse { return emptyList() }
        return TriggerCodec.decode(text)
    }

    private fun persist(items: List<TriggerRule>) {
        file.parent?.let { Files.createDirectories(it) }
        val tmp = file.resolveSibling("${file.fileName}.tmp")
        tmp.writeText("# droidcommand event triggers v1\n" + TriggerCodec.encode(items))
        try {
            Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING)
        }
    }
}

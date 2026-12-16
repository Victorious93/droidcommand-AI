package ai.droidcommand.quickcommands

import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.readText
import kotlin.io.path.writeText

/**
 * Per-action "don't ask again" for harmless actions only. Turning the master
 * switch off should [clear]. A settings restore must not revive these skips.
 */
interface QuickSkipStore {
    fun skips(actionId: String): Boolean
    fun remember(actionId: String)
    fun clear()
    fun remembered(): Set<String>
}

class InMemoryQuickSkipStore : QuickSkipStore {
    private val ids = mutableSetOf<String>()

    @Synchronized
    override fun skips(actionId: String): Boolean = actionId in ids && actionId in QuickActions.harmlessIds()

    @Synchronized
    override fun remember(actionId: String) {
        if (actionId in QuickActions.harmlessIds()) ids += actionId
    }

    @Synchronized
    override fun clear() {
        ids.clear()
    }

    @Synchronized
    override fun remembered(): Set<String> = ids.toSet()
}

class FileQuickSkipStore(private val file: Path) : QuickSkipStore {
    private val memory = InMemoryQuickSkipStore()

    init {
        if (Files.isRegularFile(file)) {
            runCatching { file.readText() }.getOrNull()?.lineSequence()?.forEach { line ->
                val id = line.trim()
                if (id in QuickActions.harmlessIds()) memory.remember(id)
            }
        }
    }

    override fun skips(actionId: String): Boolean = memory.skips(actionId)

    override fun remember(actionId: String) {
        memory.remember(actionId)
        persist()
    }

    override fun clear() {
        memory.clear()
        persist()
    }

    override fun remembered(): Set<String> = memory.remembered()

    private fun persist() {
        val parent = file.parent
        if (parent != null) Files.createDirectories(parent)
        val tmp = file.resolveSibling("${file.fileName}.tmp")
        tmp.writeText(memory.remembered().sorted().joinToString("\n"))
        try {
            Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING)
        }
    }
}

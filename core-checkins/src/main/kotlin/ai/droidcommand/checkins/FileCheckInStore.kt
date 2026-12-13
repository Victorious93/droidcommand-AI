package ai.droidcommand.checkins

import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.readText
import kotlin.io.path.writeText

class FileCheckInStore(private val file: Path) : CheckInStore {
    private val lock = Any()

    override fun list(): List<CheckIn> = synchronized(lock) { load() }

    override fun get(id: String): CheckIn? = synchronized(lock) { load().firstOrNull { it.id == id } }

    override fun save(checkIn: CheckIn) {
        synchronized(lock) {
            val next = load().filterNot { it.id == checkIn.id } + checkIn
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

    private fun load(): List<CheckIn> {
        if (!Files.isRegularFile(file)) return emptyList()
        val text = runCatching { file.readText() }.getOrElse { return emptyList() }
        return CheckInCodec.decodeCheckIns(text)
    }

    private fun persist(items: List<CheckIn>) {
        val parent = file.parent
        if (parent != null) Files.createDirectories(parent)
        val tmp = file.resolveSibling("${file.fileName}.tmp")
        tmp.writeText("# droidcommand check-ins v1\n" + CheckInCodec.encodeCheckIns(items))
        try {
            Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING)
        }
    }
}

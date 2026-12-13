package ai.droidcommand.checkins

import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.readText
import kotlin.io.path.writeText

class FileCheckInHistoryStore(private val file: Path) : CheckInHistoryStore {
    private val lock = Any()

    override fun list(): List<CheckInNote> = synchronized(lock) { load() }

    override fun get(id: String): CheckInNote? = synchronized(lock) { load().firstOrNull { it.id == id } }

    override fun add(note: CheckInNote) {
        synchronized(lock) {
            val next = (listOf(note) + load()).take(CheckInLimits.MAX_HISTORY)
            persist(next)
        }
    }

    private fun load(): List<CheckInNote> {
        if (!Files.isRegularFile(file)) return emptyList()
        val text = runCatching { file.readText() }.getOrElse { return emptyList() }
        return CheckInCodec.decodeNotes(text)
    }

    private fun persist(items: List<CheckInNote>) {
        val parent = file.parent
        if (parent != null) Files.createDirectories(parent)
        val tmp = file.resolveSibling("${file.fileName}.tmp")
        tmp.writeText("# droidcommand check-in history v1\n" + CheckInCodec.encodeNotes(items))
        try {
            Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING)
        }
    }
}

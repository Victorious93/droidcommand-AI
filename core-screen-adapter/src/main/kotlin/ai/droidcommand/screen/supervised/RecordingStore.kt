package ai.droidcommand.screen.supervised

import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

interface RecordingStore {
    fun all(): List<PhoneRecording>
    fun get(id: String): PhoneRecording?
    fun save(recording: PhoneRecording): Boolean
    fun rename(id: String, name: String): Boolean
    fun setEnabled(id: String, enabled: Boolean): Boolean
    fun delete(id: String): Boolean
    fun exportJson(id: String): String?
    fun importJson(json: String, newId: String): ImportResult
}

sealed class ImportResult {
    data class Ok(val recording: PhoneRecording) : ImportResult()
    data class Rejected(val reason: String) : ImportResult()
}

class InMemoryRecordingStore : RecordingStore {
    private val items = linkedMapOf<String, PhoneRecording>()

    @Synchronized
    override fun all(): List<PhoneRecording> = items.values.toList()

    @Synchronized
    override fun get(id: String): PhoneRecording? = items[id]

    @Synchronized
    override fun save(recording: PhoneRecording): Boolean {
        items[recording.id] = recording
        return true
    }

    @Synchronized
    override fun rename(id: String, name: String): Boolean {
        val current = items[id] ?: return false
        val trimmed = name.trim()
        if (trimmed.isEmpty() || trimmed.length > RecordingCodec.MAX_NAME_CHARS) return false
        items[id] = current.copy(name = trimmed)
        return true
    }

    @Synchronized
    override fun setEnabled(id: String, enabled: Boolean): Boolean {
        val current = items[id] ?: return false
        items[id] = current.copy(enabled = enabled)
        return true
    }

    @Synchronized
    override fun delete(id: String): Boolean = items.remove(id) != null

    @Synchronized
    override fun exportJson(id: String): String? = items[id]?.let(RecordingCodec::encode)

    @Synchronized
    override fun importJson(json: String, newId: String): ImportResult {
        return when (val parsed = RecordingCodec.parseForImport(json, newId)) {
            is RecordingCodec.ParseResult.Rejected -> ImportResult.Rejected(parsed.reason)
            is RecordingCodec.ParseResult.Ok -> {
                items[parsed.recording.id] = parsed.recording
                ImportResult.Ok(parsed.recording)
            }
        }
    }
}

/** One JSON file per recording under [dir]. Never uploaded. */
class FileRecordingStore(private val dir: Path) : RecordingStore {
    init {
        Files.createDirectories(dir)
    }

    @Synchronized
    override fun all(): List<PhoneRecording> =
        Files.list(dir).use { stream ->
            stream.filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".json") }
                .map { path ->
                    runCatching { RecordingCodec.parse(Files.readString(path)) }
                        .getOrNull()
                }
                .toList()
                .mapNotNull { (it as? RecordingCodec.ParseResult.Ok)?.recording }
                .sortedByDescending { it.createdAtMs }
        }

    @Synchronized
    override fun get(id: String): PhoneRecording? {
        val file = fileFor(id)
        if (!Files.isRegularFile(file)) return null
        return (RecordingCodec.parse(Files.readString(file)) as? RecordingCodec.ParseResult.Ok)?.recording
    }

    @Synchronized
    override fun save(recording: PhoneRecording): Boolean {
        Files.createDirectories(dir)
        val file = fileFor(recording.id)
        val tmp = file.resolveSibling("${file.fileName}.tmp")
        Files.write(tmp, RecordingCodec.encode(recording).toByteArray())
        try {
            Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING)
        }
        return true
    }

    @Synchronized
    override fun rename(id: String, name: String): Boolean {
        val current = get(id) ?: return false
        val trimmed = name.trim()
        if (trimmed.isEmpty() || trimmed.length > RecordingCodec.MAX_NAME_CHARS) return false
        return save(current.copy(name = trimmed))
    }

    @Synchronized
    override fun setEnabled(id: String, enabled: Boolean): Boolean {
        val current = get(id) ?: return false
        return save(current.copy(enabled = enabled))
    }

    @Synchronized
    override fun delete(id: String): Boolean {
        val file = fileFor(id)
        if (!Files.exists(file)) return false
        Files.deleteIfExists(file)
        Files.deleteIfExists(file.resolveSibling("${file.fileName}.tmp"))
        return true
    }

    @Synchronized
    override fun exportJson(id: String): String? = get(id)?.let(RecordingCodec::encode)

    @Synchronized
    override fun importJson(json: String, newId: String): ImportResult {
        return when (val parsed = RecordingCodec.parseForImport(json, newId)) {
            is RecordingCodec.ParseResult.Rejected -> ImportResult.Rejected(parsed.reason)
            is RecordingCodec.ParseResult.Ok -> {
                save(parsed.recording)
                ImportResult.Ok(parsed.recording)
            }
        }
    }

    private fun fileFor(id: String): Path {
        val safe = id.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return dir.resolve("$safe.json")
    }
}

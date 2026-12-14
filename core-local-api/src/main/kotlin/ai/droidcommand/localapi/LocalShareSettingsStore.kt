package ai.droidcommand.localapi

import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.readText
import kotlin.io.path.writeText

interface LocalShareSettingsStore {
    fun load(): LocalShareSettings

    fun save(settings: LocalShareSettings)
}

class InMemoryLocalShareSettingsStore(
    initial: LocalShareSettings = LocalShareSettings.DISABLED,
) : LocalShareSettingsStore {
    private val lock = Any()
    private var settings = initial

    override fun load(): LocalShareSettings = synchronized(lock) { settings }

    override fun save(settings: LocalShareSettings) {
        synchronized(lock) { this.settings = settings }
    }
}

/**
 * One properties-style file. Missing or unreadable content fails closed to all-off. Keys other than
 * [enabled] and [port] — including `externalControlEnabled`, `allowUiActions`, and anything that
 * looks like a token or secret — are ignored. Tokens are never written here.
 */
class FileLocalShareSettingsStore(private val file: Path) : LocalShareSettingsStore {
    override fun load(): LocalShareSettings {
        if (!Files.isRegularFile(file)) return LocalShareSettings.DISABLED
        val text = runCatching { file.readText() }.getOrElse { return LocalShareSettings.DISABLED }
        return decode(text)
    }

    override fun save(settings: LocalShareSettings) {
        val parent = file.parent
        if (parent != null) Files.createDirectories(parent)
        val tmp = file.resolveSibling("${file.fileName}.tmp")
        tmp.writeText(encode(settings))
        try {
            Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        const val VERSION = "1"

        fun encode(settings: LocalShareSettings): String = buildString {
            appendLine("# droidcommand share on-phone model v$VERSION")
            appendLine("version=$VERSION")
            appendLine("enabled=${settings.enabled}")
            appendLine("port=${settings.port}")
        }

        fun decode(text: String): LocalShareSettings {
            val map = linkedMapOf<String, String>()
            for (raw in text.lineSequence()) {
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val eq = line.indexOf('=')
                if (eq <= 0) continue
                map[line.substring(0, eq).trim()] = line.substring(eq + 1).trim()
            }
            val port = map["port"]?.toIntOrNull()?.takeIf { it == 0 || it in LocalShareBind.MIN_PORT..LocalShareBind.MAX_PORT } ?: 0
            return LocalShareSettings(
                enabled = map["enabled"].equals("true", ignoreCase = true),
                port = port,
            )
        }

        /**
         * Backup/restore decode. Always leaves sharing off: restoring a file must not silently turn
         * the server on. Tokens are not in this encoding and are never restored.
         */
        fun decodeForRestore(text: String): LocalShareSettings = decode(text).copy(enabled = false)
    }

    /** Writes a restored snapshot. Sharing is forced off; tokens are not in [text] and stay unrestored. */
    fun restoreFromBackup(text: String) {
        save(decodeForRestore(text))
    }
}

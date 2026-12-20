package ai.droidcommand.config

import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.readText
import kotlin.io.path.writeText

interface AssistantCapabilitySettingsStore {
    fun load(): AssistantCapabilitySettings

    fun save(settings: AssistantCapabilitySettings)
}

class InMemoryAssistantCapabilitySettingsStore(
    initial: AssistantCapabilitySettings = AssistantCapabilitySettings.DISABLED,
) : AssistantCapabilitySettingsStore {
    private val lock = Any()
    private var settings = initial

    override fun load(): AssistantCapabilitySettings = synchronized(lock) { settings }

    override fun save(settings: AssistantCapabilitySettings) {
        synchronized(lock) { this.settings = settings }
    }
}

/**
 * One properties-style file. Missing, unreadable, or unrecognized content
 * fails closed to [AssistantCapabilitySettings.DISABLED] (every capability
 * off) rather than throwing — a corrupt file must not enable Linux, MCP
 * client, mailbox, or cloud transfer. Keys other than the capability
 * flags — including `externalControlEnabled` — are ignored. Every flag
 * still defaults off.
 */
class FileAssistantCapabilitySettingsStore(private val file: Path) : AssistantCapabilitySettingsStore {
    override fun load(): AssistantCapabilitySettings {
        if (!Files.isRegularFile(file)) return AssistantCapabilitySettings.DISABLED
        val text = runCatching { file.readText() }.getOrElse { return AssistantCapabilitySettings.DISABLED }
        return decode(text)
    }

    override fun save(settings: AssistantCapabilitySettings) {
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

        fun encode(settings: AssistantCapabilitySettings): String = buildString {
            appendLine("# droidcommand assistant capability settings v$VERSION")
            appendLine("version=$VERSION")
            for (capability in AssistantCapability.entries) {
                appendLine("${capability.wireName}=${settings.isEnabled(capability)}")
            }
        }

        /**
         * Live-file decode: honors saved flags including generated UI and scheduled
         * check-ins so those Settings toggles survive a restart. This is not a backup import.
         */
        fun decode(text: String): AssistantCapabilitySettings {
            val map = linkedMapOf<String, String>()
            for (raw in text.lineSequence()) {
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val eq = line.indexOf('=')
                if (eq <= 0) continue
                val key = line.substring(0, eq).trim()
                val value = line.substring(eq + 1).trim()
                map[key] = value
            }
            fun flag(name: String): Boolean = map[name].equals("true", ignoreCase = true)
            return AssistantCapability.entries.fold(AssistantCapabilitySettings.DISABLED) { acc, capability ->
                acc.withEnabled(capability, flag(capability.wireName))
            }
        }

        /**
         * Backup/restore decode. Every [AssistantCapability] is off-by-default and
         * must stay off after restore: a backup file must not silently turn any
         * feature switch on, including Brain notes, Helper bots, Skill files, and
         * the older gates. [AssistantCapabilitySettings.forcedOffForRestore] walks
         * the enum so a newly added switch cannot be missed. The owner still has
         * to flip them in Settings. A Hugging Face token is never in this file.
         * Used by [SettingsBackup.parse].
         */
        fun decodeForRestore(text: String): AssistantCapabilitySettings =
            decode(text).forcedOffForRestore()
    }

    /** Writes a restored snapshot. Every feature switch is forced off; secrets are not in [text]. */
    fun restoreFromBackup(text: String) {
        save(decodeForRestore(text))
    }
}

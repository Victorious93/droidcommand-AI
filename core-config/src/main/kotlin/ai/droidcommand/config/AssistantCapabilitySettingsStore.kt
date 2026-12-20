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
            appendLine("${AssistantCapability.MCP_CLIENT.wireName}=${settings.mcpClientEnabled}")
            appendLine("${AssistantCapability.LINUX_ENVIRONMENT.wireName}=${settings.linuxEnvironmentEnabled}")
            appendLine("${AssistantCapability.BACKGROUND_AUTOMATION.wireName}=${settings.backgroundAutomationEnabled}")
            appendLine("${AssistantCapability.MAILBOX_ACCESS.wireName}=${settings.mailboxAccessEnabled}")
            appendLine("${AssistantCapability.SMS_ACCESS.wireName}=${settings.smsAccessEnabled}")
            appendLine("${AssistantCapability.CLOUD_TRANSFER.wireName}=${settings.cloudTransferEnabled}")
            appendLine("${AssistantCapability.GENERATED_UI.wireName}=${settings.generatedUiEnabled}")
            appendLine("${AssistantCapability.SCHEDULED_CHECKINS.wireName}=${settings.scheduledCheckInsEnabled}")
            appendLine("${AssistantCapability.SKILL_SCRIPTS.wireName}=${settings.skillScriptsEnabled}")
            appendLine("${AssistantCapability.SKILL_FILE_IMPORT.wireName}=${settings.skillFileImportEnabled}")
            appendLine("${AssistantCapability.SUPERVISED_PHONE_CONTROL.wireName}=${settings.supervisedPhoneControlEnabled}")
            appendLine("${AssistantCapability.RECORD_AND_REPLAY.wireName}=${settings.recordAndReplayEnabled}")
            appendLine("${AssistantCapability.AGENT_PHONE_CONTROL.wireName}=${settings.agentPhoneControlEnabled}")
            appendLine("${AssistantCapability.KAI_BUILD.wireName}=${settings.kaiBuildEnabled}")
            appendLine("${AssistantCapability.BRAIN.wireName}=${settings.brainEnabled}")
            appendLine("${AssistantCapability.BOT_MAKER.wireName}=${settings.botMakerEnabled}")
            appendLine("${AssistantCapability.MODEL_SHELF.wireName}=${settings.modelShelfEnabled}")
            appendLine("${AssistantCapability.QUICK_OFFLINE_COMMANDS.wireName}=${settings.quickOfflineCommandsEnabled}")
            appendLine("${AssistantCapability.FASTER_ENGINE.wireName}=${settings.fasterEngineEnabled}")
            appendLine("${AssistantCapability.CUSTOM_ASSISTANTS.wireName}=${settings.customAssistantsEnabled}")
            appendLine("${AssistantCapability.TRUSTED_AUTONOMY.wireName}=${settings.trustedAutonomyEnabled}")
            appendLine("${AssistantCapability.VOICE_FAST_PATH.wireName}=${settings.voiceFastPathEnabled}")
            appendLine("${AssistantCapability.EVENT_TRIGGERS.wireName}=${settings.eventTriggersEnabled}")
            appendLine("${AssistantCapability.CLOUD_BACKUP_PROVIDER.wireName}=${settings.cloudBackupProviderEnabled}")
            appendLine("${AssistantCapability.TALK_TO_PC.wireName}=${settings.talkToPcEnabled}")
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
            return AssistantCapabilitySettings(
                mcpClientEnabled = flag(AssistantCapability.MCP_CLIENT.wireName),
                linuxEnvironmentEnabled = flag(AssistantCapability.LINUX_ENVIRONMENT.wireName),
                backgroundAutomationEnabled = flag(AssistantCapability.BACKGROUND_AUTOMATION.wireName),
                mailboxAccessEnabled = flag(AssistantCapability.MAILBOX_ACCESS.wireName),
                smsAccessEnabled = flag(AssistantCapability.SMS_ACCESS.wireName),
                cloudTransferEnabled = flag(AssistantCapability.CLOUD_TRANSFER.wireName),
                generatedUiEnabled = flag(AssistantCapability.GENERATED_UI.wireName),
                scheduledCheckInsEnabled = flag(AssistantCapability.SCHEDULED_CHECKINS.wireName),
                skillScriptsEnabled = flag(AssistantCapability.SKILL_SCRIPTS.wireName),
                skillFileImportEnabled = flag(AssistantCapability.SKILL_FILE_IMPORT.wireName),
                supervisedPhoneControlEnabled = flag(AssistantCapability.SUPERVISED_PHONE_CONTROL.wireName),
                recordAndReplayEnabled = flag(AssistantCapability.RECORD_AND_REPLAY.wireName),
                agentPhoneControlEnabled = flag(AssistantCapability.AGENT_PHONE_CONTROL.wireName),
                kaiBuildEnabled = flag(AssistantCapability.KAI_BUILD.wireName),
                brainEnabled = flag(AssistantCapability.BRAIN.wireName),
                botMakerEnabled = flag(AssistantCapability.BOT_MAKER.wireName),
                modelShelfEnabled = flag(AssistantCapability.MODEL_SHELF.wireName),
                quickOfflineCommandsEnabled = flag(AssistantCapability.QUICK_OFFLINE_COMMANDS.wireName),
                fasterEngineEnabled = flag(AssistantCapability.FASTER_ENGINE.wireName),
                customAssistantsEnabled = flag(AssistantCapability.CUSTOM_ASSISTANTS.wireName),
                trustedAutonomyEnabled = flag(AssistantCapability.TRUSTED_AUTONOMY.wireName),
                voiceFastPathEnabled = flag(AssistantCapability.VOICE_FAST_PATH.wireName),
                eventTriggersEnabled = flag(AssistantCapability.EVENT_TRIGGERS.wireName),
                cloudBackupProviderEnabled = flag(AssistantCapability.CLOUD_BACKUP_PROVIDER.wireName),
                talkToPcEnabled = flag(AssistantCapability.TALK_TO_PC.wireName),
            )
        }

        /**
         * Backup/restore decode. Always leaves answer cards, scheduled check-ins,
         * skill file import, supervised phone control, record-and-replay, the
         * Model shelf, the faster engine, quick offline commands, custom
         * assistants, and Talk to PC off: restoring a file must not silently turn
         * those switches on. The owner still has to flip them in Settings. A
         * Hugging Face token is never in this file. Used by [SettingsBackup.parse].
         */
        fun decodeForRestore(text: String): AssistantCapabilitySettings =
            decode(text).copy(
                generatedUiEnabled = false,
                scheduledCheckInsEnabled = false,
                skillFileImportEnabled = false,
                supervisedPhoneControlEnabled = false,
                recordAndReplayEnabled = false,
                agentPhoneControlEnabled = false,
                modelShelfEnabled = false,
                fasterEngineEnabled = false,
                quickOfflineCommandsEnabled = false,
                customAssistantsEnabled = false,
                trustedAutonomyEnabled = false,
                voiceFastPathEnabled = false,
                eventTriggersEnabled = false,
                cloudBackupProviderEnabled = false,
                talkToPcEnabled = false,
            )
    }

    /** Writes a restored snapshot. Built-in feature switches are forced off; secrets are not in [text]. */
    fun restoreFromBackup(text: String) {
        save(decodeForRestore(text))
    }
}

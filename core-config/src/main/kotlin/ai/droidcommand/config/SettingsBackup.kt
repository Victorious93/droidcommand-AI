package ai.droidcommand.config

/**
 * On-phone settings backup: the existing assistant-capability properties file
 * plus the share-on-phone-model properties file, wrapped so both can travel in
 * one document. Secrets, API keys, passwords, Hugging Face tokens, and
 * share-server `dca_` keys are refused on save and on restore. Restoring uses
 * [FileAssistantCapabilitySettingsStore.decodeForRestore] (every
 * [AssistantCapability] forced off) and never writes
 * `externalControlEnabled` or `allowUiActions`.
 *
 * The file is untrusted input: oversized, binary, or malformed content is
 * rejected with a plain reason rather than applied.
 */
object SettingsBackup {
    const val KIND = "droidcommand-settings-backup"
    const val VERSION = "1"
    const val MAX_BYTES = 16 * 1024
    const val SUGGESTED_FILE_NAME = "droidcommand-settings-backup.txt"

    const val BEGIN_CAPABILITIES = "----- assistant-capabilities -----"
    const val END_CAPABILITIES = "----- end-assistant-capabilities -----"
    const val BEGIN_LOCAL_SHARE = "----- local-share -----"
    const val END_LOCAL_SHARE = "----- end-local-share -----"

    private val FORBIDDEN_KEY_FRAGMENTS = listOf(
        "password",
        "passwd",
        "apikey",
        "apitoken",
        "token",
        "secret",
        "authorization",
        "bearer",
        "cookie",
        "privatekey",
        "signingkey",
        "keystore",
        "huggingfacehub",
        "accessibilityservice",
        "enabledaccessibilityservices",
        "anthropicapikey",
        "openaikey",
    )

    private val FORBIDDEN_VALUE_PREFIXES = listOf(
        "sk-",
    )

    fun encode(
        capabilities: AssistantCapabilitySettings,
        localShareEncoded: String? = null,
    ): Export {
        val capabilitiesText = FileAssistantCapabilitySettingsStore.encode(capabilities)
        val secretReason = secretsReason(capabilitiesText, saved = true)
            ?: localShareEncoded?.let { secretsReason(it, saved = true) }
        if (secretReason != null) {
            return Export.Rejected(secretReason)
        }
        val text = buildString {
            appendLine("# droidcommand settings backup v$VERSION")
            appendLine("kind=$KIND")
            appendLine("version=$VERSION")
            appendLine()
            appendLine(BEGIN_CAPABILITIES)
            appendSection(capabilitiesText)
            appendLine(END_CAPABILITIES)
            if (!localShareEncoded.isNullOrBlank()) {
                appendLine()
                appendLine(BEGIN_LOCAL_SHARE)
                appendSection(localShareEncoded)
                appendLine(END_LOCAL_SHARE)
            }
        }
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_BYTES) {
            return Export.Rejected("The settings backup is larger than ${MAX_BYTES / 1024} KB, so it was not saved.")
        }
        val wrappedSecret = secretsReason(text, saved = true)
        if (wrappedSecret != null) {
            return Export.Rejected(wrappedSecret)
        }
        return Export.Ready(text)
    }

    /**
     * Parse an exported backup (or a legacy raw capability-settings file) for restore.
     * Every [AssistantCapability] in the capability section is forced off through
     * [FileAssistantCapabilitySettingsStore.decodeForRestore]. The optional
     * local-share blob is returned unchanged so the share store can force sharing
     * off; this parser never turns sharing on.
     */
    fun parse(text: String): Parse {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_BYTES) {
            return Parse.Rejected("That file is larger than ${MAX_BYTES / 1024} KB, so it was not restored.")
        }
        if (text.contains('\u0000')) {
            return Parse.Rejected("That file is not a settings backup (it contains binary data).")
        }
        val secretReason = secretsReason(text, saved = false)
        if (secretReason != null) {
            return Parse.Rejected(secretReason)
        }
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            return Parse.Rejected("That file is empty, so it was not restored.")
        }
        return if (hasKind(trimmed)) {
            parseEnvelope(trimmed)
        } else {
            parseLegacyCapabilities(trimmed)
        }
    }

    fun summarize(
        previous: AssistantCapabilitySettings,
        restored: AssistantCapabilitySettings,
        shareWasOn: Boolean,
    ): String {
        val keptOn = restored.enabledCapabilities().map { labelFor(it) }
        return buildString {
            append("Settings restored. Every feature switch is off, including sharing the on-phone model. ")
            append("Turn them back on in Settings if you want them.")
            append(" Keys, tokens and passwords were not restored. Remote control was not changed.")
            if (shareWasOn) {
                append(" Share on-phone model was on and is now off.")
            }
            if (keptOn.isNotEmpty()) {
                append(" Still on from the file: ${keptOn.joinToString()}. Turn them back on yourself if you want them.")
            }
            val turnedOff = capabilityDiff(previous, restored)
            if (turnedOff.isNotEmpty()) {
                append(" Switched off by this restore: ${turnedOff.joinToString()}.")
            }
        }
    }

    private fun parseEnvelope(text: String): Parse {
        val map = linkedMapOf<String, String>()
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("-----")) continue
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            map[line.substring(0, eq).trim()] = line.substring(eq + 1).trim()
        }
        if (map["kind"] != KIND) {
            return Parse.Rejected("That file is not a DroidCommand settings backup.")
        }
        if (map["version"] != VERSION) {
            return Parse.Rejected("That settings backup uses an unsupported version.")
        }
        val capabilitiesText = section(text, BEGIN_CAPABILITIES, END_CAPABILITIES)
            ?: return Parse.Rejected("That file is missing the settings section, so it was not restored.")
        val shareText = section(text, BEGIN_LOCAL_SHARE, END_LOCAL_SHARE)
        if (hasUnknownSection(text)) {
            return Parse.Rejected("That file has extra sections this app does not restore.")
        }
        if (secretsReason(capabilitiesText, saved = false) != null ||
            (shareText != null && secretsReason(shareText, saved = false) != null)
        ) {
            return Parse.Rejected("That file looks like it contains a secret, so it was not restored.")
        }
        val restored = FileAssistantCapabilitySettingsStore.decodeForRestore(capabilitiesText)
        return Parse.Ready(capabilities = restored, localShareEncoded = shareText?.takeIf { it.isNotBlank() })
    }

    private fun parseLegacyCapabilities(text: String): Parse {
        val looksLike =
            text.contains("# droidcommand assistant capability settings") ||
                AssistantCapability.entries.any { text.contains("${it.wireName}=") }
        if (!looksLike) {
            return Parse.Rejected("That file is not a DroidCommand settings backup.")
        }
        val restored = FileAssistantCapabilitySettingsStore.decodeForRestore(text)
        return Parse.Ready(capabilities = restored, localShareEncoded = null)
    }

    private fun hasKind(text: String): Boolean =
        text.lineSequence().any { it.trim() == "kind=$KIND" }

    private fun section(text: String, begin: String, end: String): String? {
        val start = text.indexOf(begin)
        val stop = text.indexOf(end)
        if (start < 0 && stop < 0) return null
        if (start < 0 || stop < 0 || stop <= start) return null
        return text.substring(start + begin.length, stop).trim('\n', '\r')
    }

    private fun hasUnknownSection(text: String): Boolean {
        val known = setOf(BEGIN_CAPABILITIES, END_CAPABILITIES, BEGIN_LOCAL_SHARE, END_LOCAL_SHARE)
        return text.lineSequence().any { line ->
            val trimmed = line.trim()
            trimmed.startsWith("-----") && trimmed.endsWith("-----") && trimmed !in known
        }
    }

    private fun secretsReason(text: String, saved: Boolean): String? {
        val outcome = if (saved) "so it was not saved." else "so it was not restored."
        val folded = text.lowercase()
        if (folded.contains("hf_")) {
            return "A Hugging Face token cannot be in a settings backup, $outcome"
        }
        if (folded.contains("dca_")) {
            return "Share-server keys cannot be in a settings backup, $outcome"
        }
        if (folded.contains("huggingface.hub")) {
            return "A Hugging Face token cannot be in a settings backup, $outcome"
        }
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("-----")) continue
            val eq = line.indexOf('=')
            val key = if (eq > 0) line.substring(0, eq).trim() else line
            val value = if (eq > 0) line.substring(eq + 1).trim() else ""
            val compactKey = compact(key)
            val compactValue = compact(value)
            val hit = FORBIDDEN_KEY_FRAGMENTS.firstOrNull { fragment ->
                compactKey.contains(fragment) || compactValue.contains(fragment)
            }
            if (hit != null) {
                return "A settings backup cannot include secrets, $outcome"
            }
            if (FORBIDDEN_VALUE_PREFIXES.any { prefix -> value.startsWith(prefix, ignoreCase = true) }) {
                return "A settings backup cannot include secrets, $outcome"
            }
        }
        return null
    }

    private fun compact(value: String): String =
        value.lowercase().replace("_", "").replace("-", "")

    private fun StringBuilder.appendSection(body: String) {
        append(body)
        if (!body.endsWith("\n")) appendLine()
    }

    private fun labelFor(capability: AssistantCapability): String = when (capability) {
        AssistantCapability.MCP_CLIENT -> "MCP client"
        AssistantCapability.LINUX_ENVIRONMENT -> "Linux environment"
        AssistantCapability.BACKGROUND_AUTOMATION -> "background automation"
        AssistantCapability.MAILBOX_ACCESS -> "mailbox"
        AssistantCapability.SMS_ACCESS -> "SMS access"
        AssistantCapability.CLOUD_TRANSFER -> "cloud transfer"
        AssistantCapability.GENERATED_UI -> "answer cards"
        AssistantCapability.SCHEDULED_CHECKINS -> "scheduled check-ins"
        AssistantCapability.SKILL_SCRIPTS -> "skill files"
        AssistantCapability.SKILL_FILE_IMPORT -> "skill file import"
        AssistantCapability.SUPERVISED_PHONE_CONTROL -> "supervised phone control"
        AssistantCapability.RECORD_AND_REPLAY -> "record and replay"
        AssistantCapability.AGENT_PHONE_CONTROL -> "phone control for coding agents"
        AssistantCapability.DOCK_MODE -> "dock mode"
        AssistantCapability.KAI_BUILD -> "Kai Build"
        AssistantCapability.BRAIN -> "Brain notes"
        AssistantCapability.BOT_MAKER -> "Helper bots"
        AssistantCapability.MODEL_SHELF -> "Model shelf"
        AssistantCapability.QUICK_OFFLINE_COMMANDS -> "quick offline commands"
        AssistantCapability.FASTER_ENGINE -> "Faster engine"
        AssistantCapability.CUSTOM_ASSISTANTS -> "custom assistants"
        AssistantCapability.TRUSTED_AUTONOMY -> "trusted autonomy"
        AssistantCapability.VOICE_FAST_PATH -> "voice fast path"
        AssistantCapability.EVENT_TRIGGERS -> "event triggers"
        AssistantCapability.CLOUD_BACKUP_PROVIDER -> "backup cloud provider"
        AssistantCapability.TALK_TO_PC -> "Talk to PC"
        AssistantCapability.FOLDED_THINKING -> "folded thinking in Chat"
        AssistantCapability.FASTER_ENGINE_TOOLS -> "Faster engine tools"
        AssistantCapability.EMERGENCY_STOP_GESTURE -> "Volume Down emergency stop"
    }

    private fun capabilityDiff(
        previous: AssistantCapabilitySettings,
        restored: AssistantCapabilitySettings,
    ): List<String> =
        AssistantCapability.entries
            .filter { previous.isEnabled(it) && !restored.isEnabled(it) }
            .map { labelFor(it) }

    sealed interface Export {
        data class Ready(val text: String) : Export
        data class Rejected(val reason: String) : Export
    }

    sealed interface Parse {
        data class Ready(
            val capabilities: AssistantCapabilitySettings,
            val localShareEncoded: String?,
        ) : Parse
        data class Rejected(val reason: String) : Parse
    }
}

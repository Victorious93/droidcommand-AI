package ai.droidcommand.config

/**
 * Persisted, fail-closed gates for Kai-integration capabilities that must
 * stay off until the user enables them (owner prompt § "Background work,
 * personal tools and storage").
 *
 * This object never includes, reads, or writes `externalControlEnabled`
 * (that flag lives only on `core-remotecontrol.RemoteControlConfig` and
 * stays **false** by default) and never waives `confirmation_required`
 * for destructive actions. Importing a file that happens to mention
 * those keys is ignored.
 *
 * Every flag defaults to false. [load] re-reads [ConfigSource] each call
 * and never caches, matching [ConfigReader].
 */
enum class AssistantCapability(val wireName: String) {
    MCP_CLIENT("mcpClientEnabled"),
    LINUX_ENVIRONMENT("linuxEnvironmentEnabled"),
    BACKGROUND_AUTOMATION("backgroundAutomationEnabled"),
    MAILBOX_ACCESS("mailboxAccessEnabled"),
    SMS_ACCESS("smsAccessEnabled"),
    CLOUD_TRANSFER("cloudTransferEnabled"),
    GENERATED_UI("generatedUiEnabled"),
    SCHEDULED_CHECKINS("scheduledCheckInsEnabled"),
    SKILL_SCRIPTS("skillScriptsEnabled"),
    SKILL_FILE_IMPORT("skillFileImportEnabled"),
    SUPERVISED_PHONE_CONTROL("supervisedPhoneControlEnabled"),
    RECORD_AND_REPLAY("recordAndReplayEnabled"),
    AGENT_PHONE_CONTROL("agentPhoneControlEnabled"),
    KAI_BUILD("kaiBuildEnabled"),
    BRAIN("brainEnabled"),
    BOT_MAKER("botMakerEnabled"),
    MODEL_SHELF("modelShelfEnabled"),
    QUICK_OFFLINE_COMMANDS("quickOfflineCommandsEnabled"),
    FASTER_ENGINE("fasterEngineEnabled"),
    CUSTOM_ASSISTANTS("customAssistantsEnabled"),
    TRUSTED_AUTONOMY("trustedAutonomyEnabled"),
    VOICE_FAST_PATH("voiceFastPathEnabled"),
    EVENT_TRIGGERS("eventTriggersEnabled"),
    CLOUD_BACKUP_PROVIDER("cloudBackupProviderEnabled"),
    TALK_TO_PC("talkToPcEnabled"),
}

data class AssistantCapabilitySettings(
    val mcpClientEnabled: Boolean = false,
    val linuxEnvironmentEnabled: Boolean = false,
    val backgroundAutomationEnabled: Boolean = false,
    val mailboxAccessEnabled: Boolean = false,
    val smsAccessEnabled: Boolean = false,
    val cloudTransferEnabled: Boolean = false,
    val generatedUiEnabled: Boolean = false,
    val scheduledCheckInsEnabled: Boolean = false,
    val skillScriptsEnabled: Boolean = false,
    val skillFileImportEnabled: Boolean = false,
    val supervisedPhoneControlEnabled: Boolean = false,
    val recordAndReplayEnabled: Boolean = false,
    val agentPhoneControlEnabled: Boolean = false,
    val kaiBuildEnabled: Boolean = false,
    val brainEnabled: Boolean = false,
    val botMakerEnabled: Boolean = false,
    val modelShelfEnabled: Boolean = false,
    val quickOfflineCommandsEnabled: Boolean = false,
    val fasterEngineEnabled: Boolean = false,
    val customAssistantsEnabled: Boolean = false,
    val trustedAutonomyEnabled: Boolean = false,
    val voiceFastPathEnabled: Boolean = false,
    val eventTriggersEnabled: Boolean = false,
    val cloudBackupProviderEnabled: Boolean = false,
    val talkToPcEnabled: Boolean = false,
) {
    fun isEnabled(capability: AssistantCapability): Boolean = when (capability) {
        AssistantCapability.MCP_CLIENT -> mcpClientEnabled
        AssistantCapability.LINUX_ENVIRONMENT -> linuxEnvironmentEnabled
        AssistantCapability.BACKGROUND_AUTOMATION -> backgroundAutomationEnabled
        AssistantCapability.MAILBOX_ACCESS -> mailboxAccessEnabled
        AssistantCapability.SMS_ACCESS -> smsAccessEnabled
        AssistantCapability.CLOUD_TRANSFER -> cloudTransferEnabled
        AssistantCapability.GENERATED_UI -> generatedUiEnabled
        AssistantCapability.SCHEDULED_CHECKINS -> scheduledCheckInsEnabled
        AssistantCapability.SKILL_SCRIPTS -> skillScriptsEnabled
        AssistantCapability.SKILL_FILE_IMPORT -> skillFileImportEnabled
        AssistantCapability.SUPERVISED_PHONE_CONTROL -> supervisedPhoneControlEnabled
        AssistantCapability.RECORD_AND_REPLAY -> recordAndReplayEnabled
        AssistantCapability.AGENT_PHONE_CONTROL -> agentPhoneControlEnabled
        AssistantCapability.KAI_BUILD -> kaiBuildEnabled
        AssistantCapability.BRAIN -> brainEnabled
        AssistantCapability.BOT_MAKER -> botMakerEnabled
        AssistantCapability.MODEL_SHELF -> modelShelfEnabled
        AssistantCapability.QUICK_OFFLINE_COMMANDS -> quickOfflineCommandsEnabled
        AssistantCapability.FASTER_ENGINE -> fasterEngineEnabled
        AssistantCapability.CUSTOM_ASSISTANTS -> customAssistantsEnabled
        AssistantCapability.TRUSTED_AUTONOMY -> trustedAutonomyEnabled
        AssistantCapability.VOICE_FAST_PATH -> voiceFastPathEnabled
        AssistantCapability.EVENT_TRIGGERS -> eventTriggersEnabled
        AssistantCapability.CLOUD_BACKUP_PROVIDER -> cloudBackupProviderEnabled
        AssistantCapability.TALK_TO_PC -> talkToPcEnabled
    }

    fun disabledReason(capability: AssistantCapability): String =
        "${capability.wireName} is disabled until enabled in Settings; new work will not start."

    fun enabledCapabilities(): List<AssistantCapability> =
        AssistantCapability.entries.filter { isEnabled(it) }

    companion object {
        val DISABLED = AssistantCapabilitySettings()

        fun load(source: ConfigSource): AssistantCapabilitySettings {
            val reader = ConfigReader(source)
            return AssistantCapabilitySettings(
                mcpClientEnabled = reader.optionalBoolean(ConfigKeys.MCP_CLIENT_ENABLED),
                linuxEnvironmentEnabled = reader.optionalBoolean(ConfigKeys.LINUX_ENVIRONMENT_ENABLED),
                backgroundAutomationEnabled = reader.optionalBoolean(ConfigKeys.BACKGROUND_AUTOMATION_ENABLED),
                mailboxAccessEnabled = reader.optionalBoolean(ConfigKeys.MAILBOX_ACCESS_ENABLED),
                smsAccessEnabled = reader.optionalBoolean(ConfigKeys.SMS_ACCESS_ENABLED),
                cloudTransferEnabled = reader.optionalBoolean(ConfigKeys.CLOUD_TRANSFER_ENABLED),
                generatedUiEnabled = reader.optionalBoolean(ConfigKeys.GENERATED_UI_ENABLED),
                scheduledCheckInsEnabled = reader.optionalBoolean(ConfigKeys.SCHEDULED_CHECKINS_ENABLED),
                skillScriptsEnabled = reader.optionalBoolean(ConfigKeys.SKILL_SCRIPTS_ENABLED),
                skillFileImportEnabled = reader.optionalBoolean(ConfigKeys.SKILL_FILE_IMPORT_ENABLED),
                supervisedPhoneControlEnabled = reader.optionalBoolean(ConfigKeys.SUPERVISED_PHONE_CONTROL_ENABLED),
                recordAndReplayEnabled = reader.optionalBoolean(ConfigKeys.RECORD_AND_REPLAY_ENABLED),
                agentPhoneControlEnabled = reader.optionalBoolean(ConfigKeys.AGENT_PHONE_CONTROL_ENABLED),
                kaiBuildEnabled = reader.optionalBoolean(ConfigKeys.KAI_BUILD_ENABLED),
                brainEnabled = reader.optionalBoolean(ConfigKeys.BRAIN_ENABLED),
                botMakerEnabled = reader.optionalBoolean(ConfigKeys.BOT_MAKER_ENABLED),
                modelShelfEnabled = reader.optionalBoolean(ConfigKeys.MODEL_SHELF_ENABLED),
                quickOfflineCommandsEnabled = reader.optionalBoolean(ConfigKeys.QUICK_OFFLINE_COMMANDS_ENABLED),
                fasterEngineEnabled = reader.optionalBoolean(ConfigKeys.FASTER_ENGINE_ENABLED),
                customAssistantsEnabled = reader.optionalBoolean(ConfigKeys.CUSTOM_ASSISTANTS_ENABLED),
                trustedAutonomyEnabled = reader.optionalBoolean(ConfigKeys.TRUSTED_AUTONOMY_ENABLED),
                voiceFastPathEnabled = reader.optionalBoolean(ConfigKeys.VOICE_FAST_PATH_ENABLED),
                eventTriggersEnabled = reader.optionalBoolean(ConfigKeys.EVENT_TRIGGERS_ENABLED),
                cloudBackupProviderEnabled = reader.optionalBoolean(ConfigKeys.CLOUD_BACKUP_PROVIDER_ENABLED),
                talkToPcEnabled = reader.optionalBoolean(ConfigKeys.TALK_TO_PC_ENABLED),
            )
        }
    }
}

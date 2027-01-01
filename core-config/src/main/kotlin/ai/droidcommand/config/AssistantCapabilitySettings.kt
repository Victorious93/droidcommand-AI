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
    DOCK_MODE("dockModeEnabled"),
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
    FOLDED_THINKING("showFoldedThinkingEnabled"),
    FASTER_ENGINE_TOOLS("fasterEngineToolsEnabled"),
    EMERGENCY_STOP_GESTURE("emergencyStopGestureEnabled"),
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
    /** A dock computer on the USB cable may run ordinary phone steps without per-step approval. Default off. */
    val dockModeEnabled: Boolean = false,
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
    val showFoldedThinkingEnabled: Boolean = false,
    /** Offer helper-bot tools to a faster-engine (LiteRT-LM) model, in the `<tool_call>` text format (plan R1 step 2). */
    val fasterEngineToolsEnabled: Boolean = false,
    /** Opt-in double Volume Down emergency stop during an active Pilot or phone-control run. Default off. */
    val emergencyStopGestureEnabled: Boolean = false,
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
        AssistantCapability.DOCK_MODE -> dockModeEnabled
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
        AssistantCapability.FOLDED_THINKING -> showFoldedThinkingEnabled
        AssistantCapability.FASTER_ENGINE_TOOLS -> fasterEngineToolsEnabled
        AssistantCapability.EMERGENCY_STOP_GESTURE -> emergencyStopGestureEnabled
    }

    /**
     * Exhaustive setter for one [AssistantCapability]. A new enum entry will not
     * compile until this `when` (and [isEnabled]) handle it, so backup restore
     * cannot miss a future switch.
     */
    fun withEnabled(capability: AssistantCapability, enabled: Boolean): AssistantCapabilitySettings =
        when (capability) {
            AssistantCapability.MCP_CLIENT -> copy(mcpClientEnabled = enabled)
            AssistantCapability.LINUX_ENVIRONMENT -> copy(linuxEnvironmentEnabled = enabled)
            AssistantCapability.BACKGROUND_AUTOMATION -> copy(backgroundAutomationEnabled = enabled)
            AssistantCapability.MAILBOX_ACCESS -> copy(mailboxAccessEnabled = enabled)
            AssistantCapability.SMS_ACCESS -> copy(smsAccessEnabled = enabled)
            AssistantCapability.CLOUD_TRANSFER -> copy(cloudTransferEnabled = enabled)
            AssistantCapability.GENERATED_UI -> copy(generatedUiEnabled = enabled)
            AssistantCapability.SCHEDULED_CHECKINS -> copy(scheduledCheckInsEnabled = enabled)
            AssistantCapability.SKILL_SCRIPTS -> copy(skillScriptsEnabled = enabled)
            AssistantCapability.SKILL_FILE_IMPORT -> copy(skillFileImportEnabled = enabled)
            AssistantCapability.SUPERVISED_PHONE_CONTROL -> copy(supervisedPhoneControlEnabled = enabled)
            AssistantCapability.RECORD_AND_REPLAY -> copy(recordAndReplayEnabled = enabled)
            AssistantCapability.AGENT_PHONE_CONTROL -> copy(agentPhoneControlEnabled = enabled)
            AssistantCapability.DOCK_MODE -> copy(dockModeEnabled = enabled)
            AssistantCapability.KAI_BUILD -> copy(kaiBuildEnabled = enabled)
            AssistantCapability.BRAIN -> copy(brainEnabled = enabled)
            AssistantCapability.BOT_MAKER -> copy(botMakerEnabled = enabled)
            AssistantCapability.MODEL_SHELF -> copy(modelShelfEnabled = enabled)
            AssistantCapability.QUICK_OFFLINE_COMMANDS -> copy(quickOfflineCommandsEnabled = enabled)
            AssistantCapability.FASTER_ENGINE -> copy(fasterEngineEnabled = enabled)
            AssistantCapability.CUSTOM_ASSISTANTS -> copy(customAssistantsEnabled = enabled)
            AssistantCapability.TRUSTED_AUTONOMY -> copy(trustedAutonomyEnabled = enabled)
            AssistantCapability.VOICE_FAST_PATH -> copy(voiceFastPathEnabled = enabled)
            AssistantCapability.EVENT_TRIGGERS -> copy(eventTriggersEnabled = enabled)
            AssistantCapability.CLOUD_BACKUP_PROVIDER -> copy(cloudBackupProviderEnabled = enabled)
            AssistantCapability.TALK_TO_PC -> copy(talkToPcEnabled = enabled)
            AssistantCapability.FOLDED_THINKING -> copy(showFoldedThinkingEnabled = enabled)
            AssistantCapability.FASTER_ENGINE_TOOLS -> copy(fasterEngineToolsEnabled = enabled)
            AssistantCapability.EMERGENCY_STOP_GESTURE -> copy(emergencyStopGestureEnabled = enabled)
        }

    /** Every [AssistantCapability] off. Used by settings-backup restore. */
    fun forcedOffForRestore(): AssistantCapabilitySettings =
        AssistantCapability.entries.fold(this) { acc, capability ->
            acc.withEnabled(capability, false)
        }

    fun disabledReason(capability: AssistantCapability): String =
        "${capability.wireName} is disabled until enabled in Settings; new work will not start."

    fun enabledCapabilities(): List<AssistantCapability> =
        AssistantCapability.entries.filter { isEnabled(it) }

    companion object {
        val DISABLED = AssistantCapabilitySettings()

        /** Every [AssistantCapability] on. Tests use this so a new switch cannot be omitted. */
        fun allEnabled(): AssistantCapabilitySettings =
            AssistantCapability.entries.fold(DISABLED) { acc, capability ->
                acc.withEnabled(capability, true)
            }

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
                dockModeEnabled = reader.optionalBoolean(ConfigKeys.DOCK_MODE_ENABLED),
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
                showFoldedThinkingEnabled = reader.optionalBoolean(ConfigKeys.FOLDED_THINKING_ENABLED),
                fasterEngineToolsEnabled = reader.optionalBoolean(ConfigKeys.FASTER_ENGINE_TOOLS_ENABLED),
                emergencyStopGestureEnabled = reader.optionalBoolean(ConfigKeys.EMERGENCY_STOP_GESTURE_ENABLED),
            )
        }
    }
}

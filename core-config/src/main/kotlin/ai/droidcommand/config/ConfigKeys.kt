package ai.droidcommand.config

/** Names of the configuration keys this module knows how to read. Values only — never hard-code a secret here. */
object ConfigKeys {
    const val LLM_PROVIDER = "DROIDCOMMAND_LLM_PROVIDER"
    const val LLM_MODEL = "DROIDCOMMAND_LLM_MODEL"
    const val LLM_ENDPOINT = "DROIDCOMMAND_LLM_ENDPOINT"
    const val LLM_TEMPERATURE = "DROIDCOMMAND_LLM_TEMPERATURE"
    const val LLM_MAX_OUTPUT_TOKENS = "DROIDCOMMAND_LLM_MAX_OUTPUT_TOKENS"
    const val LLM_API_KEY = "DROIDCOMMAND_LLM_API_KEY"

    /**
     * Comma-separated list of provider ids for [MultiLlmConfigLoader]
     * (e.g. `"anthropic-primary,openai-fallback"`) — deliberately separate
     * from [LLM_PROVIDER], which names a single-provider deployment's SDK
     * selector, not an id. Absent or blank means no additional providers are
     * configured; [LlmConfigLoader]'s single-provider keys above are
     * completely independent of this and need no change for either to work.
     */
    const val LLM_PROVIDER_IDS = "DROIDCOMMAND_LLM_PROVIDER_IDS"

    const val ROOT_ENABLED = "DROIDCOMMAND_ROOT_ENABLED"
    const val GRANTED_PERMISSIONS = "DROIDCOMMAND_GRANTED_PERMISSIONS"
    const val AUTO_APPROVE_LEVELS = "DROIDCOMMAND_AUTO_APPROVE_LEVELS"

    /** Kai-integration capability gates. Absent or anything other than `true` means OFF. */
    const val MCP_CLIENT_ENABLED = "DROIDCOMMAND_MCP_CLIENT_ENABLED"
    const val LINUX_ENVIRONMENT_ENABLED = "DROIDCOMMAND_LINUX_ENVIRONMENT_ENABLED"
    const val BACKGROUND_AUTOMATION_ENABLED = "DROIDCOMMAND_BACKGROUND_AUTOMATION_ENABLED"
    const val MAILBOX_ACCESS_ENABLED = "DROIDCOMMAND_MAILBOX_ACCESS_ENABLED"
    const val SMS_ACCESS_ENABLED = "DROIDCOMMAND_SMS_ACCESS_ENABLED"
    const val CLOUD_TRANSFER_ENABLED = "DROIDCOMMAND_CLOUD_TRANSFER_ENABLED"
    const val GENERATED_UI_ENABLED = "DROIDCOMMAND_GENERATED_UI_ENABLED"
    const val SCHEDULED_CHECKINS_ENABLED = "DROIDCOMMAND_SCHEDULED_CHECKINS_ENABLED"
    const val SKILL_SCRIPTS_ENABLED = "DROIDCOMMAND_SKILL_SCRIPTS_ENABLED"
    const val SKILL_FILE_IMPORT_ENABLED = "DROIDCOMMAND_SKILL_FILE_IMPORT_ENABLED"
    const val SUPERVISED_PHONE_CONTROL_ENABLED = "DROIDCOMMAND_SUPERVISED_PHONE_CONTROL_ENABLED"
    const val RECORD_AND_REPLAY_ENABLED = "DROIDCOMMAND_RECORD_AND_REPLAY_ENABLED"
    const val KAI_BUILD_ENABLED = "DROIDCOMMAND_KAI_BUILD_ENABLED"
    const val BRAIN_ENABLED = "DROIDCOMMAND_BRAIN_ENABLED"
    const val BOT_MAKER_ENABLED = "DROIDCOMMAND_BOT_MAKER_ENABLED"
    const val MODEL_SHELF_ENABLED = "DROIDCOMMAND_MODEL_SHELF_ENABLED"
    const val QUICK_OFFLINE_COMMANDS_ENABLED = "DROIDCOMMAND_QUICK_OFFLINE_COMMANDS_ENABLED"
    const val FASTER_ENGINE_ENABLED = "DROIDCOMMAND_FASTER_ENGINE_ENABLED"
    const val CUSTOM_ASSISTANTS_ENABLED = "DROIDCOMMAND_CUSTOM_ASSISTANTS_ENABLED"
}

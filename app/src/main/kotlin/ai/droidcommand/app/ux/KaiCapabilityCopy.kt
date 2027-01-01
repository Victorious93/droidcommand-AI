package ai.droidcommand.app.ux

import ai.droidcommand.config.AssistantCapability
import ai.droidcommand.config.AssistantCapabilitySettings

/**
 * Owner-facing labels for the Kai-integration gates.
 * The gates themselves stay default OFF. Brain, Bot Maker, Skill files, Skill file import,
 * Answer cards, Scheduled check-ins, Supervised phone control, Record and replay,
 * Quick offline commands, Faster engine, the Model shelf, Custom assistants, and Talk to PC can be turned on.
 */
data class KaiCapabilityRow(
    val capability: AssistantCapability,
    val label: String,
    val detail: String,
    val enabled: Boolean,
)

object KaiCapabilityCopy {
    fun rows(settings: AssistantCapabilitySettings = AssistantCapabilitySettings.DISABLED): List<KaiCapabilityRow> =
        AssistantCapability.entries.map { capability ->
            KaiCapabilityRow(
                capability = capability,
                label = label(capability),
                detail = when (capability) {
                    AssistantCapability.BRAIN -> "Markdown notes the AI can search. Off until you turn it on."
                    AssistantCapability.BOT_MAKER -> "Make small helper bots for one job. Off until you turn it on."
                    AssistantCapability.MCP_CLIENT -> "Tools from your own MCP server. Turn on under Extra AI tools (MCP) below."
                    AssistantCapability.SKILL_SCRIPTS -> "Instruction files (SKILL.md) the AI can follow. Off until you turn it on."
                    AssistantCapability.SKILL_FILE_IMPORT ->
                        "Pick a SKILL.md or a zip of one from this phone. Nothing is added until you tap Add skill. Off until you turn it on."
                    AssistantCapability.GENERATED_UI ->
                        "Tappable choices, yes/no, or a tiny form in Chat. A tap only sends your reply as a chat message. Off until you turn it on."
                    AssistantCapability.SCHEDULED_CHECKINS ->
                        "The AI runs a short prompt on a schedule and shows the result as a notification and a note. It cannot send messages, run tools, or change anything. Off until you turn it on."
                    AssistantCapability.CUSTOM_ASSISTANTS ->
                        "Named Chat assistants with their own instructions, model, and a shorter list of skills and tools. Off until you turn it on."
                    AssistantCapability.SUPERVISED_PHONE_CONTROL ->
                        "The AI looks at this phone's screen and proposes one tap, type, scroll, Back, Home, or open-app step. You approve each step. Off until you turn it on."
                    AssistantCapability.TRUSTED_AUTONOMY ->
                        "Allows up to eight vertical scrolls in a row with a floating Stop button. Taps, typing, navigation and opening apps still need your approval. Off until you turn it on."
                    AssistantCapability.RECORD_AND_REPLAY ->
                        "After a supervised run, save the steps and play them back later with no AI. You still approve each step. Off until you turn it on."
                    AssistantCapability.AGENT_PHONE_CONTROL ->
                        "Claude Code in VictorSuite can read this phone's screen and propose one step at a time. You allow the session and every step on the phone, and the screen's text goes to that agent's AI provider. Needs DroidCommand screen control in Accessibility. Off until you turn it on."
                    AssistantCapability.DOCK_MODE ->
                        "A computer on the USB cable (your Pi dock) can read this screen and run ordinary taps, typing and scrolling without asking you each time. The screen's text goes to it and to the AI it uses. With Shizuku the panel goes dark and the phone stays awake while plugged in. Passwords, sign-in codes, payments and buttons like Send or Publish stay yours. Press the power button or unplug to take the screen back. Needs Supervised phone control and DroidCommand screen control in Accessibility. Off until you turn it on."
                    AssistantCapability.QUICK_OFFLINE_COMMANDS ->
                        "Short phrases like turn on the flashlight run on this phone, offline, after you tap Do it. Off until you turn it on."
                    AssistantCapability.FASTER_ENGINE ->
                        "A second on-phone engine (LiteRT-LM) for .litertlm files you already have. GGUF stays the default. Off until you turn it on."
                    AssistantCapability.MODEL_SHELF ->
                        "Search Hugging Face for GGUF files, see a Will it run on my phone? estimate, and download through the existing catalog downloader. Off until you turn it on."
                    AssistantCapability.VOICE_FAST_PATH ->
                        "After the wake word, simple requests skip the AI: the time and date are answered on this phone, and quick commands like flashlight or volume go to the quick-command card. A command runs hands-free only if you ticked Don't ask again for it. Off until you turn it on."
                    AssistantCapability.EVENT_TRIGGERS ->
                        "When a chosen app posts a notification or the charger is plugged in, read it aloud, offer a quick command or a phone task, or run a harmless quick command you allowed. Never sends, calls, or pays. Needs notification access. Off until you turn it on."
                    AssistantCapability.CLOUD_BACKUP_PROVIDER ->
                        "Under the cloud fallback policy, pick a second cloud provider in Chat. It gets the conversation only when the first one is down, times out or is rate limited, never for a bad API key. Off until you turn it on."
                    AssistantCapability.TALK_TO_PC ->
                        "Check that your PC can be reached over https with an approved public-key fingerprint, whether the certificate is trusted, whether model listing succeeded, and what model location the server reported. A check never sends a chat, never runs a model, and never falls back to the cloud. Off until you turn it on."
                    AssistantCapability.FOLDED_THINKING ->
                        "Show the model's thinking in Chat, folded until you tap it. Raw thinking is still stripped from the answer even when this is off. Off until you turn it on."
                    AssistantCapability.FASTER_ENGINE_TOOLS ->
                        "Let a helper bot's tools be offered to a faster-engine model. The model is told about the tools in text and is not held to the format, so a call it gets wrong is refused and nothing runs. Every call still needs the bot's allowed tools and your approval where it always did. Works best with a model trained for tool calls. Off until you turn it on."
                    AssistantCapability.EMERGENCY_STOP_GESTURE ->
                        "During an active Pilot or phone-control run, press Volume Down twice to stop. Off until you turn it on. Needs DroidCommand screen control in Accessibility. The on-screen Stop button always works. Normal volume outside a run is unchanged; that still needs a physical-device check."
                    else -> "Off until a later phase turns this on."
                },
                enabled = settings.isEnabled(capability),
            )
        }

    fun label(capability: AssistantCapability): String = when (capability) {
        AssistantCapability.MCP_CLIENT -> "Extra AI tools"
        AssistantCapability.LINUX_ENVIRONMENT -> "Linux environment"
        AssistantCapability.BACKGROUND_AUTOMATION -> "Background automation"
        AssistantCapability.MAILBOX_ACCESS -> "Email access"
        AssistantCapability.SMS_ACCESS -> "Text-message access"
        AssistantCapability.CLOUD_TRANSFER -> "Cloud file transfer"
        AssistantCapability.GENERATED_UI -> "Answer cards"
        AssistantCapability.SCHEDULED_CHECKINS -> "Scheduled check-ins"
        AssistantCapability.SUPERVISED_PHONE_CONTROL -> "Supervised phone control"
        AssistantCapability.RECORD_AND_REPLAY -> "Record and replay"
        AssistantCapability.TRUSTED_AUTONOMY -> "Trusted autonomy"
        AssistantCapability.AGENT_PHONE_CONTROL -> "Phone control for coding agents"
        AssistantCapability.DOCK_MODE -> "Dock mode"
        AssistantCapability.SKILL_SCRIPTS -> "Skill scripts"
        AssistantCapability.SKILL_FILE_IMPORT -> "Skill file import"
        AssistantCapability.KAI_BUILD -> "Kai Build"
        AssistantCapability.BRAIN -> "Brain notes"
        AssistantCapability.BOT_MAKER -> "Bot Maker"
        AssistantCapability.MODEL_SHELF -> "Model shelf"
        AssistantCapability.QUICK_OFFLINE_COMMANDS -> "Quick offline commands"
        AssistantCapability.FASTER_ENGINE -> "Faster engine (LiteRT-LM)"
        AssistantCapability.CUSTOM_ASSISTANTS -> "Custom assistants"
        AssistantCapability.VOICE_FAST_PATH -> "Voice fast path"
        AssistantCapability.EVENT_TRIGGERS -> "Event triggers"
        AssistantCapability.CLOUD_BACKUP_PROVIDER -> "Backup cloud provider"
        AssistantCapability.TALK_TO_PC -> "Talk to PC"
        AssistantCapability.FOLDED_THINKING -> "Folded thinking"
        AssistantCapability.FASTER_ENGINE_TOOLS -> "Faster engine tools"
        AssistantCapability.EMERGENCY_STOP_GESTURE -> "Volume Down emergency stop"
    }
}

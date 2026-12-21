package ai.droidcommand.app.ux

/**
 * Short "What is this?" copy for each screen the owner can open.
 * Internal words (EXTERNAL_NODE, AIDL, envelope, pin) stay out.
 */
data class ScreenHelp(
    val title: String,
    val body: String,
)

object ScreenHelpCatalog {
    val FLEET = ScreenHelp(
        title = "What is Fleet?",
        body = "This list is your other Victorious apps on this phone. " +
            "Each card says whether that app is connected, installed and waiting to be paired, " +
            "not installed yet, or blocked — and what to do next. " +
            "Pairing only stores that you trust that install. It does not turn on remote control. " +
            "Anything that can change the phone still asks you first.",
    )

    val CHAT = ScreenHelp(
        title = "What is AI Chat?",
        body = "Ask a question here. The reply can come from a model on this phone or from a cloud " +
            "service you already have a key for. Nothing is sent to a cloud until you add a key " +
            "and send a message. Pick a model on the Models tab if you want it to work without a key.",
    )

    val MODELS = ScreenHelp(
        title = "What are Models?",
        body = "A model is the on-phone brain Chat uses when you do not want a cloud key. " +
            "Pick a .gguf file you already have, or download a free one from the catalog. " +
            "With Faster engine on you can also pick a .litertlm file already on this phone. " +
            "With Model shelf on (Advanced → Built-in features, off by default) you can search Hugging Face, " +
            "see a Will it run on my phone? estimate, and download through the same downloader. " +
            "The file stays on this device. Removing a copy in app storage deletes that copy only.",
    )

    val PC_HOSTS = ScreenHelp(
        title = "What are PC-hosted models?",
        body = "This phone sends each chat message to your PC server (Ollama or OpenAI-compatible); an unverified server may forward it. " +
            "Nothing is imported onto the phone. A local PC model works whenever the phone can reach the PC, " +
            "on the same Wi-Fi or over your VPN, even when the internet is down. A model marked cloud-backed is different: " +
            "the PC forwards it to an internet service. With Talk to PC on (Advanced, off until you turn it on), Save and test connection " +
            "needs https:// and an approved public-key pin, then shows reachability, certificate trust, model listing, and model location separately. Unchecked stays unknown. " +
            "A check never sends a chat and never runs a model. Last PC checks are local snapshots; looking never starts a job. " +
            "To run a model on the phone itself, import a .gguf file on the Models tab instead.",
    )

    val SETTINGS = ScreenHelp(
        title = "What is Settings?",
        body = "Everyday setup lives here: look (light, dark, or match the phone), cloud keys, voice, " +
            "and a shortcut to Models. Cloud keys are stored encrypted on this phone and are never " +
            "shown again after you save them. Power-user tools are on the Advanced tab.",
    )

    val ADVANCED = ScreenHelp(
        title = "What is Advanced?",
        body = "One-step commands, plans, memory, Brain notes, extra tools, the activity log, your own n8n server, " +
            "remote-control toggles, built-in Shizuku, and later Kai capabilities live here. " +
            "Those capabilities stay off until you turn them on (Brain, helper bots, skill files, " +
            "answer cards, scheduled check-ins, supervised phone control, record and replay, " +
            "quick offline commands, Faster engine, the Model shelf, custom assistants, and Talk to PC). " +
            "Remote control stays off until you turn it on and confirm. " +
            "Shizuku Start on boot stays off until you turn that on. " +
            "Sharing the on-phone model with other apps on this phone stays off until you turn that on and confirm. " +
            "You do not need this tab to chat or to pair an app.",
    )

    val APK_DOWNLOAD = ScreenHelp(
        title = "What is Get latest APK?",
        body = "Opens the GitHub Releases page for this app so you can download a newer debug build. " +
            "Long-press copies the same link. The version next to the icon is this install, not the file on that page.",
    )

    val N8N = ScreenHelp(
        title = "What is n8n?",
        body = "n8n is a workflow tool you run on a computer you own. This screen saves its address " +
            "and an API key (encrypted on this phone), tests the connection, lists workflows, and " +
            "can start a webhook workflow after you confirm. The AI cannot use n8n until you turn that on, " +
            "and this phone still asks before every run.",
    )

    val SYSTEM_TOOLBOX = ScreenHelp(
        title = "What is the System Toolbox?",
        body = "Power tools that run through built-in Shizuku or root: a shell, app manager, permissions, logcat, " +
            "APK backup, settings, a read-only root file browser, device info and reboot. Nothing runs on its own. " +
            "Anything that changes the phone shows the exact command and waits for you. The assistant cannot use it " +
            "unless you turn that on here, and it still asks every time.",
    )

    val SYSTEM_SETTINGS = ScreenHelp(
        title = "What is System Settings?",
        body = "A native editor for Android's System, Secure and Global settings, with plain-language explanations for the ones this app " +
            "understands. Nothing changes until you confirm a preview that shows the old and new value. Every change is read back and recorded " +
            "so you can restore it. It uses standard permissions first, then Shizuku, and root only if you turn that on. The assistant cannot " +
            "use it unless you allow that in Access, and it still asks every time.",
    )

    val SUPERVISED_PHONE = ScreenHelp(
        title = "What is supervised phone control?",
        body = "The AI looks at this phone's screen and proposes one step at a time (tap, type, scroll, Back, Home, or open an app). " +
            "It uses the same model Chat is set to, including a .litertlm file when Faster engine is on. " +
            "You tap Approve on a card before anything runs. A big Stop button ends the run. " +
            "Login, passwords, codes, captchas, payment, permission dialogs and system settings are handed back to you. " +
            "Turn it on under Advanced → Built-in features. To read and tap the screen it needs either DroidCommand screen control " +
            "turned on in Android's Settings → Accessibility, or Shizuku running. " +
            "After a run you can save the steps as a recording and play them back later with no AI, " +
            "if Record and replay is also on. You still approve every step. " +
            "Open a recording and tap Check current screen for a one-time look at whether the first step " +
            "matches; replay still checks again and still asks you each step. " +
            "Remote control and Chat UI taps stay off.",
    )

    val EVENT_TRIGGERS = ScreenHelp(
        title = "What are event triggers?",
        body = "A trigger watches for one thing (a notification from an app you pick, or the charger being plugged in " +
            "or unplugged) and then does one thing: read the notification aloud, offer a quick command with a Do it " +
            "button, or offer a Phone control task you still start and approve. Flashlight, volume, and battery " +
            "can run without asking if you tick that box. Triggers never send messages, call, or pay. " +
            "They need Notification access in Android settings. Each trigger waits a minute between runs and stops after 20 a day.",
    )
    val CHECK_INS = ScreenHelp(
        title = "What are scheduled check-ins?",
        body = "A check-in is a short prompt that runs on a schedule (daily, or every few hours). " +
            "The AI answers in text only. You get a notification and a note you can open here. " +
            "It cannot send messages, run tools, approve anything, or change this phone. " +
            "Turn it on under Advanced → Built-in features. Timing is approximate: the phone may delay a run to save battery.",
    )

    val CUSTOM_ASSISTANTS = ScreenHelp(
        title = "What are custom assistants?",
        body = "A custom assistant is a named Chat personality: instructions, a colour, a model you already have, " +
            "and an optional shorter list of skills and tools. Tools can only be taken from what this app already allows. " +
            "Approvals, rate limits and safety checks stay the same. Turn Custom assistants on under Advanced → Built-in features. " +
            "The built-in Default assistant is today's Chat. Imported assistants start off and have no tool permissions until you tick them.",
    )

    val BOT_MAKER = ScreenHelp(
        title = "What is Bot maker?",
        body = "Make small helper bots for one job. Each bot has a name, instructions, and optional tools. " +
            "Running a bot opens AI Chat with those instructions. Tools still ask before they change the phone. " +
            "Turn Bot Maker on under Advanced → Kai capabilities first.",
    )

    val SKILL_FILES = ScreenHelp(
        title = "What are skill files?",
        body = "Skill files are instruction folders (SKILL.md) the AI can turn on. " +
            "They are different from Chat prompts, which are short system texts saved inside Chat. " +
            "Turn Skill scripts on under Advanced → Kai capabilities first. Tools a skill mentions still need approval.",
    )

    val NOTES_STUDIO = ScreenHelp(
        title = "What is Notes Studio?",
        body = "Tools for markdown in your Brain vault: write and check AI context files (CLAUDE.md, AGENTS.md, " +
            ".cursorrules, copilot-instructions.md), keep a Prompt Vault, edit with a formatting toolbar and live " +
            "preview with offline Mermaid diagrams, and optionally share the vault read-only on your Wi-Fi with a password. " +
            "Sharing is off until you start it.",
    )

    val FIRST_RUN = ScreenHelp(
        title = "What is this setup?",
        body = "Four short steps so the app can work: what it is, pick a model, pair your other apps, " +
            "and optional permissions. You can skip any step and come back from Settings.",
    )

    val PILOT = ScreenHelp(
        title = "What is a one-step command?",
        body = "Ask the app to run one approved action. It still shows you what it will do and waits " +
            "for you to confirm. This is optional — everyday questions belong on AI Chat.",
    )

    val PLAN = ScreenHelp(
        title = "What is a multi-step plan?",
        body = "Give the app a goal and it breaks the work into steps. Each step that can change " +
            "the phone still asks before it runs. This is optional.",
    )

    val MEMORY = ScreenHelp(
        title = "What is Memory?",
        body = "Facts the app can remember across chats, only if you turn that on. " +
            "You can edit or delete anything stored here.",
    )

    val BRAIN = ScreenHelp(
        title = "What is Brain?",
        body = "Your markdown notes: a folder of plain .md files, a file tree, an editor with preview, " +
            "[[wikilinks]] and backlinks, tags, search, a simple graph, and a daily note. " +
            "Chat can read and write these notes only after you turn on AI can read and write these notes, " +
            "and it will not save a note until you confirm.",
    )

    val TOOLS = ScreenHelp(
        title = "What are extra tools?",
        body = "Security tools, Brain notes, clipboards, and saved commands. " +
            "Each run that can change something still asks you first. " +
            "You do not need these to chat or to pair your other apps.",
    )

    val LOGS = ScreenHelp(
        title = "What is the activity log?",
        body = "A list of what this app already did on this phone — approvals, denials, and similar events. " +
            "It is a record, not a control panel.",
    )

    val HELP = ScreenHelp(
        title = "What is Help?",
        body = "Longer reference notes. The short 'What is this?' button on each screen is the everyday version.",
    )

    val PAIRING = ScreenHelp(
        title = "What is pairing?",
        body = "Pairing means: this install of that app is the one you trust on this phone. " +
            "If the other app is later replaced by a different install, the connection stops until you pair again. " +
            "Pairing does not turn on remote control and does not run any command.",
    )

    val CONNECT_DEVICE = ScreenHelp(
        title = "What is Connect a device?",
        body = "Link this phone to a computer or another phone on the same Wi-Fi. " +
            "You both type the same one-time password and check that a short code matches. " +
            "After that you can only check that the other device is there, or send a note to Chat. " +
            "Remote control stays off unless you turn it on under Advanced.",
    )

    val ORCHESTRATOR = ScreenHelp(
        title = "What are approved commands?",
        body = "A list of commands you can send to an app that is already connected. " +
            "Read-only checks do not change the other app. Anything that can change it still asks you first.",
    )
}

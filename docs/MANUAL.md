# DroidCommand AI — user manual

From Models → On this phone → Training Center, tap Open Teach Mode progress or choose the VoIP edition. An updated VictorSMS shows approved training and exam counts by profile. No messages, profile names or results are exchanged. If needed, finish VictorSMS setup first and reopen the screen.

This is the full manual. **Part 1** is for everyone who uses the app: what each screen does, how to make
helper bots, and how the safety rules work. **Part 2** is the technical reference for remote control and the
fleet (the engineering contract is `docs/specs/REMOTE_CONTROL.md`).

**Honesty rule.** If a screen or this manual says something is planned, stubbed, or not wired, that is the real
status. The screenshots below were taken on an Android 9 (API 28) emulator with software rendering, not on a
real phone, and tool backends there are stand-ins: nothing in a screenshot ran real root, Termux, or a live AI
call. Where a feature has not been run on a real phone, the chapter says so.

## Contents

1. [Getting started](#1-getting-started)
2. [The five tabs](#2-the-five-tabs)
3. [AI Chat](#3-ai-chat)
4. [Models and keys](#4-models-and-keys)
5. [Bot maker](#5-bot-maker)
6. [MCP servers (extra AI tools)](#6-mcp-servers-extra-ai-tools)
7. [Messages and calls through VictorSMS](#7-messages-and-calls-through-victorsms)
8. [Safety: approvals, switches, and the Activity log](#8-safety-approvals-switches-and-the-activity-log)
9. [Troubleshooting](#9-troubleshooting)
10. [Glossary](#10-glossary)

Part 2 (technical reference) starts at [Pilot, Forge, and tools](#pilot-forge-and-tools).

---

# Part 1 — Using the app

## 1. Getting started

1. Open the app. On a first run you see a short "This app does two things" page. Tap **Skip for now** to go straight in; you
   can come back to everything from the tabs.
2. Give Chat something to answer with. Either **pick or download a model that runs on this phone** (Models tab, no
   account needed), or **add a cloud key** (Settings tab). See [chapter 4](#4-models-and-keys).
3. Open **AI Chat** and ask something.

Nothing that can change the phone runs without asking you first, and everything risky is **off until you turn it
on** (see [chapter 8](#8-safety-approvals-switches-and-the-activity-log)).

## 2. The five tabs

The bar at the bottom has five tabs.

| Tab | What it is for |
|---|---|
| **Fleet** | Your other Victorious apps: which are installed, paired, and reachable. |
| **AI Chat** | Where you ask questions and run helper bots. |
| **Models** | Pick a `.gguf` from storage or download one from the free catalog, to run on this phone. With **Model shelf** on you can also search Hugging Face. (A model on your PC is set under Settings → PC-hosted models.) |
| **Settings** | Cloud keys, voice, look, and Remote Control switches. **Use a plan you already pay for** opens the official Claude Code or Codex CLI in VictorSuite so you can sign in with your Claude or ChatGPT plan instead of an API key (you sign in inside that app; DroidCommand never sees the login; Chat still uses keys). Needs VictorSuite or Termux, the RUN_COMMAND permission, and `allow-external-apps=true`. Not tested on a real phone. |
| **Advanced** | One-step commands, multi-step plans, Memory, Brain notes, the Bot maker, custom assistants, the Activity log, extra tools, MCP servers, the built-in feature switches (Brain, helper bots, skill files, skill file import, answer cards, scheduled check-ins, supervised phone control, quick offline commands, Faster engine, Model shelf, custom assistants), and **Status and backup** (save or restore those switches). |

![Fleet tab](images/manual/fleet.png)
*Fleet: status, Refresh, "Connect a computer or another phone", and My PC. Empty until you pair something.*

![AI Chat tab](images/manual/chat.png)
*AI Chat: provider and model at the top, New chat and Library, Attach document, Web search and Speak toggles, the mic, and Send. Until a model or key is set it says so.*

![Models tab](images/manual/models.png)
*Models: the current model, "Pick a .gguf from storage", and "Browse catalog".*

![Settings tab](images/manual/settings.png)
*Settings: Look (brightness and accent colour), Setup, then API keys and the rest below.*

![Advanced tab](images/manual/advanced.png)
*Advanced: the "These tools can change this phone" note, then the power-user screens (One-step command, Multi-step plan, Memory, Brain, Extra tools, Activity log, Bot maker and more). The Kai capabilities switches and MCP servers are further down.*

**Fleet** lists HackerAI plus the fourteen known Victorious apps. **Pairing** stores that you trust the install that
is on this phone *now*; if that app is later replaced, the connection stops until you pair again. Pairing does not
turn on remote control and does not run a command. Live status from other apps is not wired yet; rows say "no
snapshot yet" until it is.

Each fleet card has a short description and a **Download & install** (or **Update**) button that fetches the app's
latest GitHub release. A first install always needs your tap in Android's installer, and after it succeeds the normal
Pair confirmation opens; installing never makes an app trusted. **Auto-update** is a switch that is **off by default**.
(These controls are below the part of the screen shown above, and have not been run on a phone.)

## 3. AI Chat

- **Provider and model.** The line at the top of Chat picks the cloud provider and model. Or use a model on this
  phone or on your PC ([chapter 4](#4-models-and-keys)). **New chat** starts afresh; **Library** holds your chats,
  skills and templates.
- **Voice.** The mic button transcribes into the chat box (on-device speech-to-text when available). Replies can be
  spoken with the system voice when **Speak** is on. Both stay silent, without crashing, if you deny the permission. Phrases that trigger
  actions are set under Settings → Remote Control and are a *local* trigger, not an inbound command.
- **Web search** is a toggle under the message box ("Web search: off"), **off by default**. It adds search snippets to the question; it is
  not live browsing of arbitrary sites, and needs a search key.
- **Documents.** **Attach document** takes a text or PDF file you can then ask about. It needs a separate embedding-model
  download (the "Download embedding model" button, about 80 MB);
  answers are grounded in the attached text when retrieval is on. PDF text only, no scanned pages.
- **Memory.** "Remember this chat" saves facts into Advanced → Memory. Brain notes are plain Markdown files you can
  also open in other apps.
- **Skills and templates.** Chat library "skills" are saved prompt text. **Skill files** (Advanced → Skill files) are `SKILL.md` instruction folders — a different thing. With **Skill file import** on (Advanced → Built-in features, off by default), you can pick a `SKILL.md` or a zip of one from this phone, preview it, and tap **Add skill**. Nothing from an imported file is executed, and listed tools still need your approval.
- **Supervised phone control.** Off until you turn it on under Advanced → Built-in features. Then Advanced → This phone → Supervised phone control. It uses the same model Chat is set to: a `.gguf` on this phone, or a `.litertlm` file when **Faster engine** is also on. If Chat is on a `.litertlm` file and Faster engine is off, it stops and tells you to turn Faster engine on or pick another model — it does not silently use a `.gguf` file or a cloud key. The AI looks at this screen and proposes one tap at a time; you approve each step. Login, passwords, payment and similar screens are handed back to you. To read and tap the screen it needs **either** DroidCommand screen control turned on in Android's Settings → Accessibility (the supervised screen has an **Open Accessibility settings** button) **or** Shizuku. When both are on, the accessibility service is used. Not tested on a real phone; the accessibility path is checked on the CI emulator (read the screen, scroll, Home).
- **Phone control for coding agents.** Off until you turn on both **Supervised phone control** and **Phone control for coding agents** under Advanced → Built-in features, with DroidCommand screen control on in Android's Accessibility settings. Then Settings → Use a plan you already pay for → Claude Code → **Connect phone control** runs `claude mcp add` in a VictorSuite terminal you can see. It registers DroidCommand's endpoint `http://127.0.0.1:47821/mcp` with a private key (shown masked; **Connect** again after a new key). In Claude Code, ask it to use the phone. DroidCommand then asks you on the phone before Claude Code may read the screen (whatever it reads goes to Claude Code's AI provider), and again before every step: tap, type, scroll, Back, Home or open an app. Deny, Back, or no answer runs nothing, and a Deny ends the session. DroidCommand's own screens, and screens with passwords, sign-in codes, payments, permission prompts or Send, Pay and Delete buttons, are never shown to it. A session ends after 10 idle minutes or 25 steps. Only Claude Code is wired; Codex is not yet. Checked on the CI emulator with an MCP client and your Allow/Deny tapped by the test; the real Claude Code CLI connects to it (its health check), but no model has driven it and it has not run on a real phone.
- **Record and replay.** A second switch under Advanced → Built-in features (also off by default). After a supervised run you can save the steps and play them back later with no AI. You still see the list and approve each step. Open a recording and tap **Check current screen** for a one-time look (Matches / Doesn't match / Can't check); that does not start replay, and replay still checks again. Imported recordings start off. Not tested on a real phone. See `docs/RECORD_AND_REPLAY.md`.
- **Quick offline commands.** Off until you switch it on under Advanced → Built-in features. A bar above the chat box turns short phrases (flashlight, battery, volume, camera, clock, calculator, an alarm, Do Not Disturb) into a phone action after you tap **Do it**. It does not send messages, make calls, or use the internet. See `docs/QUICK_OFFLINE_COMMANDS.md`.
- **Running a helper bot.** Tap **Run** on a bot in the Bot maker; Chat switches to that bot until you stop it.

## 4. Models and keys

- **On this phone.** A `.gguf` file lets Chat work without a cloud key. Pick a file you already have or download one
  from the catalog (checked against a published SHA-256 before it loads). Some models are large; use Wi-Fi.
- **Faster engine (off by default).** Advanced → Built-in features → Faster engine (LiteRT-LM). Then pick a `.litertlm`
  file already on this phone. GGUF stays the default. Restoring a settings backup turns this **off**. Not tested on a
  real phone.
- **Model shelf (off by default).** Advanced → Built-in features → Model shelf. Then on Models → Search you can look
  up GGUF files on Hugging Face. Each file shows size and a **Will it run on my phone?** badge (Good / Tight / Too big).
  That badge is an estimate from file size, this phone's RAM and free storage, whether the chip is arm64, and the
  Android version. A download asks you first and names the size. It uses the same resumable downloader as the catalog.
  After a download you can run a speed test on this phone (load time and tokens per second). Nothing is uploaded.
  Restoring a settings backup turns the shelf **off** and never restores a Hugging Face token. An optional token in
  Settings is stored encrypted and is only sent to huggingface.co.
- **On your PC.** Settings → PC-hosted models lets Chat talk to Ollama or an OpenAI-compatible server on your PC over your LAN or VPN. This is
  different from importing a `.gguf` onto the phone. With **Talk to PC** on (Advanced → Built-in features, off until you turn it on),
  **Save and test connection** needs https:// and an approved public-key pin, then reports reachability, certificate trust, model listing,
  and model location separately. Unchecked stays unknown. A check never sends a chat and never runs a model. Saved PC checks are local snapshots, not jobs.
  Restoring a settings backup turns Talk to PC **off**. See `docs/PC_HOSTED_MODELS.md`.
- **Cloud keys.** Settings holds API keys for Anthropic, OpenAI, Google (Gemini) and Groq. Keys are stored encrypted
  on this phone and never shown again after saving.
- **Where text may go.** The inference policy (this device only / my PC only / prefer PC then device / confirmed
  cloud fallback; default "use the model I pick") decides which places may receive your text. See
  `docs/INFERENCE_POLICY.md`. Bot-to-bot replies follow the same policy.
- **Share with other apps on this phone.** Advanced → Built-in features → **Share on-phone model with my apps**
  (off until you turn it on and confirm). Other apps on this same phone can then call a small OpenAI-style HTTP
  API on `127.0.0.1` with a per-app key you create. Text from the loaded `.gguf` or LiteRT-LM file only — no
  tools (including a custom assistant's tools), no cloud, no Wi-Fi. A notification stays up while it is on;
  Stop turns it off. Restoring a settings backup turns it off and does not restore keys. See
  `docs/LOCAL_SHARE.md`.

## 5. Bot maker

A **helper bot** is a saved recipe for one job: a name, instructions, the tools it may use, who it may talk to, and
whether it gets its own Linux sandbox. Bots live only on this phone and run in AI Chat with your usual provider.

**Turn it on first.** Advanced → Kai capabilities → **Bot Maker**. It is off by default.

### The page

The page shows **Your bots** first, each as a card with chips for what it can do (for example "2 tools", "Talks to
Writer", "Sandbox"), and **Run / Edit / Delete**. **New bot** opens one editor with four sections.

![Bot maker: your bots](images/manual/bot-maker.png)
*Your bots, at a glance.*

![Bot maker editor](images/manual/bot-maker-editor.png)
*The editor: 1 · Basics.*

**1 · Basics.** Name, what it should do, and an optional model. A blank model means "the model Chat uses".

**2 · Tools.** Tick what the bot may use. Search by name or description. Tools are grouped by purpose (Terminal &
root, Files, Screen control, Phone, Build, Web & AI, Notes & memory, Texts (VictorSMS), Fleet & remote…) and **MCP tools are grouped per
server**, with **All / None** for a whole group. Tools marked *asks first* still ask you every time they run. Saving
a bot with tools that can change the phone shows one extra "Allow tools that can change the phone?" check.

![Tool groups](images/manual/bot-maker-tools.png)
*Tools, grouped. Tap a group to open it.*

**3 · Talks to other bots.** By default a bot can message **nobody**. Tick the bots it may message.

- Permission is **one way**: ticking Writer for Research lets Research send to Writer, not Writer send to Research.
- It is a **mailbox**, not a live chat. A message waits in the other bot's in-memory mailbox until **you run that
  bot**; it then reads its messages with `bot_message_read`, and the app tells it how many are waiting when it
  starts. Nothing runs the other bot for you, and nothing it reads gives it any tool or permission. Mailboxes are
  **lost when the app restarts**.
- The sender addresses the other bot by its id (the app tells the bot the ids of the bots it may message).
- Limits that cannot be turned off: a message is at most 2,000 characters; a mailbox holds at most 20 messages; a bot
  can send at most 10 messages a minute; a chain of replies is cut off after four steps, so two bots cannot keep
  each other going forever.
- Every send, delivered or refused, is written to the **Activity log** (who, to whom, how long — never the text).
- Deleting a bot also removes it from every other bot's list, and drops its mailbox.

![Talks to other bots](images/manual/bot-maker-peers.png)
*Who this bot may message, and how messages are delivered.*

**4 · Own sandbox.** Gives the bot its own Linux userland (a separate proot-distro container) in Termux or
VictorSuite, with `sandbox_create`, `sandbox_run` and `sandbox_delete`.

- It needs **two** switches: the bot's own switch here, and **Linux environment** under Advanced → Kai capabilities.
  Both are checked again on every call, so turning either off stops the bot at once, even mid-run.
- It is **not a locked vault.** It is a separate set of files and processes from your Termux home and from other bots'
  sandboxes. It is not a virtual machine, runs as the same Android user as Termux, and can still use the network.
- The first `sandbox_create` downloads a Linux image. **Every** sandbox step asks you first, and every step is
  written to the Activity log.
- **Status: not run on a real phone.** The commands are unit-tested and use only options documented by
  proot-distro, but this has not run against a real proot-distro or a real VictorSuite install. It needs a
  proot-distro version that can install images (older releases used a different install syntax).

![Own sandbox](images/manual/bot-maker-sandbox.png)
*The sandbox switch, and why it may be disabled.*

### Running a bot

Tap **Run**. Chat shows "Running helper bot …". The bot sees only the tools you ticked (plus its message tools and its sandbox
tools if you switched those on), and the app refuses anything else. If other bots left it messages, it is told how
many and reads them with `bot_message_read`. It decides *when* to use a tool while it answers;
you decide *whether* each risky call goes ahead, because each one asks you. Tap stop in Chat to end the bot.

Everything a bot does that matters is in **Advanced → Activity log**: tool approvals and denials, bot messages sent
and refused, and sandbox creates, commands and deletes.

## 6. MCP servers (extra AI tools)

MCP lets a bot use tools from a server you run, for example on your home PC.

1. **Turn it on:** Advanced → *Extra AI tools (MCP)* → **Use MCP servers**. It is **off by default**; nothing is
   contacted until you turn it on.
2. **Add a server:** a name, the server address, and an optional token (stored encrypted), then **Add server** and
   **Check servers and load tools**.
3. **Give a bot some of its tools:** in the Bot maker, open the bot's **Tools** section. Each server has its own group
   ("MCP · Home PC"). Tick the tools that bot may use, or tap **All** for that server. Different bots can have
   different servers, and different tools from the same server.

![MCP servers](images/manual/advanced-mcp.png)
*Advanced → Extra AI tools (MCP).*

Rules that keep this safe:

- A bot can use an MCP tool only while it is **exactly the server entry and remote tool you ticked**. If you remove a
  server, or add a different one with the same name, the tool is not offered and the bot shows "Pick again".
- A bot only gets the tools you pick for it; this phone asks before each call, and tools that change something ask
  again.
- With an on-device model selected, a bot's MCP servers are **not** contacted (an on-device chat makes no network
  request of its own).

**"Whenever they need to."** A running bot chooses when to call the tools it was given. What it cannot do is start
itself: a bot runs when you tap **Run** in Chat. Scheduled or phrase-triggered bots are planned, not built.

## 7. Messages and calls through VictorSMS

**Status: a bot can queue a text through VictorSMS. It cannot read or receive messages, or place or answer calls.
And the text path has never been confirmed end to end.**

What a bot can do:

- **`victorsms_send`** (and `victorsms_send_status`) are tools a bot can be given (they appear under *Texts (VictorSMS)*
  in the Bot maker). They only **queue** a text with VictorSMS, and every text needs two approvals: this app's
  confirm prompt, and **Approve on the VictorSMS phone**. A bot is never told a text was sent unless VictorSMS's
  status says `sent`.
- It is **off by default**. Turn it on with the Fleet tab's "Let bots text through VictorSMS" card, which also holds the
  **recipient allow-list** (empty = no one). Limits: 5 texts an hour, 480 characters each.
- On the VictorSMS side, external control must be on, this app must be approved in its Connected apps, and the SEND
  group granted.

What does **not** exist: a bot tool to read texts, receive texts, place a call, answer a call or read the call log.
VictorSMS exposes no operation for those to this app. A bot also cannot hold a live voice conversation: that
would need a real-time speech pipeline this app does not have. Inbound, VictorSMS can only **forward** a whitelisted
SMS that contains your secret code word; that is delivery to DroidCommand, not a message to a bot, and DroidCommand
never auto-approves a remote trigger.

**Known problem, not fixed:** DroidCommand requires the reply from VictorSMS to carry the paired node id, but VictorSMS's
reply does not, and the two apps disagree on that id. Until both sides are changed, DroidCommand may reject VictorSMS's
replies even when VictorSMS did queue the text. The tool then says nothing is confirmed sent, which is true. Treat texting
through a bot as **unverified** until that is fixed.

## 8. Safety: approvals, switches, and the Activity log

- **Approvals.** Anything that can change the phone or reach another app shows a **Confirm action** prompt. Wipe,
  power-off, lock, flashing and security-tool runs always ask. No bot can approve for you.
- **Switches are off by default.** Under Advanced → *Kai capabilities*: MCP client, Linux environment, background
  automation, mailbox, SMS access, cloud transfer, generated UI, skill scripts, Kai Build, Brain, and Bot Maker.
  A bot can never turn one on.
- **Remote control is off** unless you turn it on in Settings, and each paired app has its own switch.
- **Settings backup.** Android's own backup is off for this app. Advanced → **Status and backup** has **Save settings backup**
  and **Restore settings backup**, which use the system file picker (no extra storage permission). The file is the
  built-in feature switches only. It never includes API keys, passwords, a Hugging Face token, or share-server keys.
  Restore asks first (Cancel leaves things as they are), then **replaces** the current switches and turns every
  feature switch off, including sharing the on-phone model. It does not turn on Android's accessibility service, and it never includes
  a Claude Code or Codex login (those stay inside VictorSuite). Remote control stays off. A short summary is shown
  afterwards. A broken or oversized file is refused with a message; nothing is applied. This is not **Restore local
  backup** on the same screen, which only restores macros, pairings and status rows. Not tested on a real phone.
- **Activity log.** Advanced → **Activity log** is an append-only record of security decisions. Denials and refusals
  are shown as problems. If the log is full, the app refuses the action instead of running it unrecorded.

> *Screenshot not captured yet: activity log.*
*The Activity log.*

## 9. Troubleshooting

| You see | Why | What to do |
|---|---|---|
| "Bot Maker is off" | The switch is off by default. | Advanced → Kai capabilities → Bot Maker. |
| The sandbox switch is greyed out | The Linux environment switch is off. | Advanced → Kai capabilities → Linux environment. |
| Bot says "This bot is not allowed to message that bot." | Its **Talks to** list does not include that bot. | Edit the bot, tick the other bot. |
| Bot says "Too many messages sent in the last minute", "That bot's mailbox is full" or "Reply chain is too long" | The fixed message limits. | Wait a minute, run the other bot so it reads its messages, or stop and tell the bot to ask you. |
| A message a bot sent never seems to arrive | The other bot only reads its mailbox when you run it, and mailboxes are lost when the app restarts. | Run the other bot; it is told how many messages are waiting. |
| A bot says its text to someone is "queued" or "not confirmed" | The VictorSMS approval is still waiting, or the known reply problem in chapter 7. | Check the VictorSMS phone; see chapter 7. |
| A bot shows "Pick again" | The MCP server it was tied to was removed or changed. | Edit the bot and tick the tool again. |
| MCP tools do not appear | MCP is off, the server is down, or an on-device model is selected. | Turn MCP on, press **Check servers and load tools**, pick a cloud or PC model. |
| Sandbox step fails | Termux or VictorSuite is missing, or its proot-distro is too old. | Install Termux/VictorSuite; update proot-distro. |
| Chat answers "refused by policy" | The inference policy forbids that place. | Change it under Settings, or pick another model. |
| "That file is not a DroidCommand settings backup" / "too large" | Restore settings backup was given a broken or huge file. | Cancel. Pick the file this app saved, or save a new one. Nothing was changed. |

## 10. Glossary

- **BYOK** — bring your own key: you supply the cloud API key.
- **Helper bot** — a saved recipe (instructions, tools, peers, sandbox) that runs in Chat.
- **MCP** — Model Context Protocol, a standard for a server to offer tools to an AI.
- **Fleet / node** — your other Victorious apps; a node is one of them.
- **Gate / switch** — an off-by-default setting that must be turned on before a feature works.
- **proot-distro** — a Termux tool that runs a Linux distribution without root.
- **Mailbox** — where a message from one bot waits until the other bot is run and reads it. Kept in memory only.
- **Activity log** — the append-only record of security decisions.

---

# Part 2 — Technical reference

## Pilot, Forge, and tools

- **Pilot** runs one named tool with arguments.
- **Forge** runs a multi-step objective through the planner.

Tools include shell, root, Termux `RUN_COMMAND`, Shizuku, Metasploit,
Social-Engineer Toolkit, web search, and catalog stubs for fleet
members. Every non-read tool goes through `SecureToolExecutor` → an
on-device **ApprovalPrompt**.

### Shizuku

Shizuku / Sui privileged ADB-shell ops (`run_shizuku_command`,
`shizuku_read_device_state`, `shizuku_read_package_info`, `shizuku_read_crash_lines`, `shizuku_install_apk`, `shizuku_pm_grant`, `shizuku_grant_runtime_permission`, `shizuku_revoke_runtime_permission`) never auto-run. Missing
or not-running Shizuku degrades to unprivileged use; it does not crash
or skip confirmation.

### YOLO

YOLO is an explicit opt-in. It may waive **non-destructive** shell /
Termux / Shizuku / root / remote_command the same way it waives ordinary
shell. It **cannot** waive:

- WIPE / POWER_OFF / LOCK / flash / bootloader (`remote_wipe`,
  `remote_power_off`, `remote_lock`, `remote_destructive`)
- Kali / Metasploit / SET / Pentest-Swarm authorization (the phrase
  **I confirm these targets are authorized** and per-step ACTIVE/EXPLOIT
  prompts)

A remote SMS or node trigger **never auto-approves**, even with YOLO.

---

## Fleet control

Tools → Fleet opens the home list of HackerAI plus the **fourteen**
`KnownFleet` members (Pentest, RootForge, VictorSuite, EDL-Commander,
KYC-AuditLab, File Manager, Keyboard, Mesh, Browser, VictorSMS,
VictorSpoof, Victorious Flash, VictorLaunch, VictorMindMap). Each row shows a short
role, a color for reachable / trouble / down / unknown, and last seen
or “no snapshot yet”. Live status from the phone is **not wired**.
Pair and manage nodes still opens the pairing screen. None is LIVE.

EXTERNAL_NODE rows pair by **package + observed signing cert**. Pairing
is an explicit confirm. A trusted pairing can run read-only Messenger
`capabilities.get` / `status` on some nodes. This app does not auto-bind
companions and never uses DependencyGuard / a shared signing key on
EXTERNAL_NODE members.

Tools → Fleet Orchestrator is a stub overview of node reachability and
last command. Send command still asks first.

**Island inactivity wipe** (Settings, off by default, not tried on a phone):
the control panel for VictorLaunch's inactivity wipe. If the phone isn't
unlocked for the hours you set (2 to 720, default 72), VictorLaunch erases
its Island work profile; your personal apps and VictorLaunch stay. Tap
**Turn on**, **Change time** or **Turn off**, then **Allow** on VictorLaunch's
own screen. **Refresh** reads the current state and what still needs fixing
(a screen lock, an Island profile, VictorLaunch as the home app, notification
permission for the warnings). VictorLaunch must be paired here first. The
card lists the last requests sent from this phone and how each ended.

**Island remote wipe** (Settings, off by default, not tried on a phone): lets
your paired VictorLinux coordinator erase Island if you lose this phone. Tap
**Turn on**, then **Allow** on VictorLaunch's screen. From the coordinator, run
`victor-fleet wipe island DEVICE_ID --confirm DEVICE_ID`. This phone checks that
the wipe is signed by the coordinator it paired with and names this phone,
then VictorLaunch erases Island without asking, because a lost phone can't
answer. Only Island is erased. The fleet worker must be paired and on for the
wipe to arrive. Each remote wipe and how it ended is in the same log.

**Whole-phone wipe, rooted phones only** (Settings, off by default, not tried on a phone): turns on VictorLaunch's
factory reset through root, after **Allow** on VictorLaunch's screen; your root manager asks you to grant VictorLaunch
first, and VictorLaunch's Dev panel → **Allow root** must be on. Then `victor-fleet wipe phone DEVICE_ID --confirm
DEVICE_ID --erase-everything` from your coordinator erases everything on this phone. **On, with timer** makes the
inactivity wipe reset the whole phone too. This can't be undone. If root fails, VictorLaunch erases Island instead.

**Island app control** (not tried on a phone): a paired companion such as
VictorBots can ask, through COMPANION_EXEC, to list the apps inside VictorLaunch's
Island, freeze, unfreeze, hide or unhide one, or set one of its runtime
permissions (granted, denied or back to the app's own prompt). You tap **Allow**
here first, then VictorLaunch asks again with the exact change. Only apps inside
Island can be reached; your personal apps stay on Shizuku. VictorLaunch doesn't
hear back from Island, so a freeze is checked by listing the apps again. Since
Android 12 a work profile can deny but may not grant sensor permissions
(location, camera, microphone, body sensors). Each request and its outcome is in
the COMPANION_EXEC receipts.

---

## Remote control (controller)

DCA is the **sole authorizer**. An inbound command from a fleet node is
an **UNTRUSTED REQUEST**.

VictorSMS (`com.victorious.sms`) is a known `remote.command`
EXTERNAL_NODE ([planned/pending-merge]). Its inbound op is
`sms.remote_command.forward`. It may check a sender whitelist **and** a
secret code word on **its** side. That is **not authorization** — it
only **delivers** the request. DCA owns only the commandId→action
mapping. `trigger.sourceNumber` / `matchedKeyword` / `rawExtras` are
informational. Catalogued SMS ops are isolated from destructive paths
(a forwarded wipe commandId is still classified independently). Debug
cert is documented (alias `androiddebugkey`) but **not pinned yet**
(fail-open); release cert TBD.

The controller then re-applies, in order:

1. Caller-id = package + cert pairing of the source node
2. External-control switch (**OFF by default**) on **both** node ops and
   the controller inbound surface
3. Envelope / replay check (top-level `nonce` / `timestampMs` / `ttlMs`)
4. The controller's own policy gates (mapping exists, independent
   classification, ApprovalPrompt)

Destructive ops (wipe, power-off, lock, flash, bootloader) always stay
behind device-admin / root / Shizuku **and** explicit on-device
approval. A remote trigger **never auto-approves** and **never
auto-sends** on behalf of a remote caller.

Controller inbound action (named, not exported in this skeleton):
`ai.droidcommand.app.action.BRIDGE`, op `remote.command`.

### Frozen envelope (top-level v1)

Anti-replay fields are **top-level** (not nested under `auth`):

`nonce` (128-bit unique), `timestampMs` (epoch ms), `ttlMs`.

Plus `requestId` (the existing BridgeRequest `request_id`),
`targetNodeRef`, `actionRef`, `args`, advisory `destructive`.

`trigger.sourceNumber` / `matchedKeyword` / `rawExtras` are
informational only. A self-reported number cannot authorize anything.

Replay: seen-nonce cache keyed by `(sourceNodeRef, nonce)`. Duplicate
pair → `replay_detected`. Past `timestampMs + ttlMs` → `expired`. A
timestamp more than 120s in the **future** → `expired`. The 120s window
is future-skew only; past validity is TTL-only (full 300s max TTL is
usable).

`targetNodeRef` errors: blank/malformed → `invalid_parameters`; unknown →
`not_found`; known but unpaired → `not_paired`. Envelope fields inside
`parameters` are camelCase; the outer BridgeRequest wrapper is
snake_case.

### Generic command surface

Every fleet APK advertises:

- `capabilities.get` — protocol minor 1 + per-op descriptors
  `{ name, kind: read|action|destructive, remoteAllowed, requiresConfirm }`
- `macro.step` `{ op, params }`
- `macro.run` `{ steps: [{ op, params, onError, timeoutMs }], dryRun }`
- `node.status.get` — frozen STATUS-TRAY snapshot (`docs/specs/STATUS_TRAY.md`).
  Standalone BridgeRequest `operation`, not a `remote.command` `actionRef`.
- `config.export` / `config.import` — frozen SETTINGS/BACKUP bundle
  (`docs/specs/UNIFIED_BACKUP.md`). Standalone ops, not `remote.command`
  `actionRef`s. Off the remote surface by default.

The node runner dispatches **only** to its own advertised ops, sequentially.
`onError: abort` (atomic) stops on first error and reports **partial**
results — it does **not** roll back. `dryRun` validates params + gates
without executing.

### Four trigger types

1. **SMS** — VictorSMS delivers `sms.remote_command.forward` after its own gates.
2. **Voice** — exact phrase in Settings → Remote Control.
3. **Schedule** — stored expression only; live scheduler is a stub.
4. **Manual** — Run on a mapping or macro (still asks first).

### Macros bot

Settings → Remote Control → Macros names an ordered list of fleet
steps and binds one of the four triggers. Dry-run validates. Run still
opens the approval dialog, then the stub fails. Any independently
classified destructive step requires approval at run.

---

## Status tray

Settings → Remote Control → Status tray consumes **and** publishes last
health rows per node (mesh / VPN / browser / SMS / node health). Shared
with VictorLaunch. The snapshot schema is frozen in
`docs/specs/STATUS_TRAY.md` (`node.status.get`). This app still uses an
in-memory aggregate. No live bind.

---

## Backup / restore

Advanced → **Status and backup** has two different copies. They are not
interchangeable.

**Settings backup** (Save settings backup / Restore settings backup) writes
the built-in feature switches through the system file picker. The format is
`core-config.SettingsBackup` wrapping
`FileAssistantCapabilitySettingsStore.encode` and the on-phone-share
properties file. Restore uses `decodeForRestore` (every built-in feature
switch is forced **off**) and `FileLocalShareSettingsStore.decodeForRestore`
(sharing forced off). Tokens, API keys, passwords, the Hugging Face token,
share-server `dca_` keys, and Claude Code / Codex vendor keys are refused on
save and on restore. The file never names Android's accessibility service, and
restore does not turn that service on. `externalControlEnabled` and
`allowUiActions` stay off. Android's own backup is off for this app
(`android:allowBackup="false"`). Not tested on a real phone.

Settings → Remote Control → Local backup (same buttons on Status and backup)
exports a **versioned JSON** of this controller's **macros, mappings, and
device pairings** (plus targets and last status-tray rows) to a file on this
device. That JSON is one entry in the frozen cross-app bundle
(`docs/specs/UNIFIED_BACKUP.md`). API keys, signing keys, passwords,
and VictorSMS secrets are **not** included. Restore never turns
external control / `remote.command` back on by itself. Restoring the on-phone
model-share settings file also forces that switch **off** and never restores
per-app keys. No live bind.

---

## VictorSpoof

VictorSpoof (`com.victorious.spoof`) is a known EXTERNAL_NODE (novelty /
prank caller-ID). It is a remote.command **target**, isolated from
wipe / power-off / lock / flash / bootloader. Signing certs are not
pinned yet (fail-open). TODO: pin later.

---

## KYC-AuditLab companion

KYC-AuditLab's companion APK (`com.identityshield.companion`) is a
`remote.command` EXTERNAL_NODE **[provisional/pending-stable-cert]**. The
**active** debug SHA-256 (`6F:46:77:…:2D:4D`) is from a **per-machine
default debug.keystore** and is **not stable across machines** —
documented, **not enforced** (fail-open). The **pending permanent** debug
SHA-256 (`22:4F:C1:…:44:1D`) is from KYC's **committed debug keystore**
(reproducible) in **KYC PR #29**, which is **not merged yet** — recorded,
**not enforced**. Swap the active pin once #29 merges. Do not enforce
either. `remote.command` is **OFF by default**. All PII ops are
`remoteAllowed:false`; the controller never remote-allows them either.
Isolated from wipe / power-off / lock / flash / bootloader. The localhost
IdentityShield simulator stays a host-process slot; the hub must not
call `/scope` admin.

---

## Approval gates (summary)

| Action | Gate |
|---|---|
| Cloud chat | BYOK key in the vault |
| Shell / Termux / Shizuku / root | ApprovalPrompt; YOLO may waive |
| Kali / pentest / Metasploit / SET | Phrase + per-step prompts; YOLO cannot waive |
| Remote wipe / power-off / lock / flash / bootloader | Device-admin/root/Shizuku **and** ApprovalPrompt; remote never auto-approves; YOLO cannot waive |
| Remote non-destructive command | ApprovalPrompt; YOLO may waive like shell |
| Inbound node command | Pairing, then external-control OFF-default, then replay, then policy |

Help in the app is this manual. The live privileged buttons still fail
closed after they ask.

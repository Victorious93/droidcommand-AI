<!-- victorious-fleet-readme-refresh:start -->
<p align="center">
  <img src="assets/logo.png" alt="droidcommand-AI logo" width="200">
</p>

# droidcommand-AI

Fleet controller/brain — remote command and orchestration of every app in the Victorious fleet.

**Package id:** `ai.droidcommand.app`

**Status:** CI green / awaiting device test *(from [fleet-manifest ROADMAP](https://github.com/Victorious93/fleet-manifest/blob/main/ROADMAP.md))*

## Install / build

Kotlin / Jetpack Compose multi-module Gradle project. Typical: `./gradlew :app:assembleDebug` (requires Android SDK). See repo Gradle files for modules.

_Steps above are taken from this repo’s build files / existing docs; anything not exercised in this refresh is unlabeled as verified on a device._

## Victorious fleet

- Monorepo: [https://github.com/Victorious93/victorious-fleet](https://github.com/Victorious93/victorious-fleet)
- Fleet site: [https://victorious-framework.pages.dev](https://victorious-framework.pages.dev)

<!-- victorious-fleet-readme-refresh:end -->

<p align="center">
  <b>Chat with it. Plan with it. Let it command the rest of your fleet — under a strict security policy.</b>
</p>

<p align="center">
  <a href="https://github.com/Victorious93/droidcommand-AI/actions/workflows/ci.yml"><img alt="CI" src="https://github.com/Victorious93/droidcommand-AI/actions/workflows/ci.yml/badge.svg"></a>
  <a href="https://github.com/Victorious93/droidcommand-AI/actions/workflows/android-apk.yml"><img alt="Android APK" src="https://github.com/Victorious93/droidcommand-AI/actions/workflows/android-apk.yml/badge.svg"></a>
  <a href="https://github.com/Victorious93/droidcommand-AI/actions/workflows/android-emulator.yml"><img alt="Emulator smoke" src="https://github.com/Victorious93/droidcommand-AI/actions/workflows/android-emulator.yml/badge.svg"></a>
  <img alt="Kotlin 2.4.10" src="https://img.shields.io/badge/Kotlin-2.4.10-7F52FF?logo=kotlin&logoColor=white">
  <img alt="JDK 21" src="https://img.shields.io/badge/JDK-21-orange">
  <img alt="minSdk 28" src="https://img.shields.io/badge/minSdk-28-3DDC84?logo=android&logoColor=white">
  <a href="LICENSE"><img alt="License: Apache-2.0" src="https://img.shields.io/badge/license-Apache--2.0-blue"></a>
</p>

<p align="center">
  <a href="#-what-is-it">What is it</a> ·
  <a href="#-fleet-controller">Fleet</a> ·
  <a href="#-features">Features</a> ·
  <a href="#-screenshots">Screenshots</a> ·
  <a href="#-quick-start">Quick start</a> ·
  <a href="#-requirements">Requirements</a> ·
  <a href="#-signing">Signing</a> ·
  <a href="#-documentation-map">Docs</a> ·
  <a href="#-contributing">Contributing</a>
</p>

---

## 🧭 What is it

DroidCommand AI (DCA) is the **hub app** of a small fleet of independently installed Android apps. You talk to
it in chat; it can plan work, call tools under a strict security policy, run build/deploy (“Forge”) workflows,
and **command the member apps** — without folding those apps into this codebase.

Think of it as the controller. The other apps (HackerAI, RootForge OS, VictorSuite, EDL-Commander, and so on)
stay their own products. DroidCommand reaches them over a local connection. It does **not** replace them, and
uninstalling DroidCommand must not disable the independent members.

The project is a multi-module **Gradle** build written in **Kotlin**. The on-phone UI (`:app`) is **Jetpack
Compose**. Most of the engine is **pure Kotlin/JVM** and builds without an Android SDK; the Android modules need
the Android SDK and Android Gradle Plugin (AGP).

```mermaid
flowchart LR
    You([You]) --> App[":app · Compose UI"]
    App --> Agent["core-agent<br/>Pilot · Forge · planner"]
    Agent --> LLM["core-llm*<br/>cloud · PC-hosted · on-device"]
    Agent --> Sec{"core-security<br/>approve · deny · audit"}
    Sec --> Tools["shell · root · Termux · ADB · build"]
    Sec --> Fleet["Fleet members<br/>(separate apps)"]
```

> **Status in one line:** the JVM engine is implemented and CI-tested. The Android debug APK is built in GitHub
> Actions and has been launched on an API 28 x86_64 emulator (launch smoke + primary-screen captures). It has
> **not** been run on a physical device. Live LLM calls, real device/root/Termux/Metasploit/SET backends and
> companion-APK bindings stay **UNVERIFIED**.

Authoritative status lives in [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) and
[`docs/AUDIT_2026-09-05.md`](docs/AUDIT_2026-09-05.md) (read the addenda at the bottom first). Session
orientation: [`AGENTS.md`](AGENTS.md).

## 🛰️ Fleet controller

DroidCommand is the **fleet controller**: the hub that lists the member apps and, when wiring is real, sends
them commands. It also **defines the connection class** of each member — the kind of relationship, which
decides how talking works and which security rules apply. Those classes live in
`core-security.KnownFleet` / `FleetIntegrationClass`. Full map: [`docs/FLEET_CONTROL.md`](docs/FLEET_CONTROL.md).
Companion bind protocol: [`COMPANION_PROTOCOL.md`](COMPANION_PROTOCOL.md).

> **Honest status:** none of the members is LIVE control. The Tools → Fleet screen only probes whether a
> package is installed. It does not run the member.

### Connection classes

| Class | Meaning |
|---|---|
| **`BOUND_COMPANION`** | A helper APK that binds to DroidCommand over AIDL, must share DroidCommand’s signing certificate, and is meant to stop working without the hub (`DependencyGuard`). |
| **`EXTERNAL_NODE`** | An independent product DroidCommand can ask questions of (Messenger + shared JSON). It must keep working if DroidCommand is uninstalled, and must **never** share DroidCommand’s signing key or get `DependencyGuard`. |
| **`TERMUX_IPC`** | Talks to VictorSuite the way Termux already allows: the public `com.termux.RUN_COMMAND` intent (plus plugin IPC). Not a new bound service. |
| **`HOST_PROCESS_TOOL`** | A program on this computer (localhost only), reached as a tool through `SecureToolExecutor`. Never AIDL, never `DependencyGuard`. |

AIDL + `DependencyGuard` apply **only** to bound companions (HackerAI, Pentest-Swarm-AI, EDL-Commander).
RootForge OS, Victorious File Manager, Victorious Keyboard, Victorious Mesh, Victorious Browser, VictorSuite and
KYC-AuditLab must not get them.

### Members

| Member | Repo | Class | How DCA reaches it | Status |
|---|---|---|---|---|
| **HackerAI** | [Victorious93/HackerAI-Commander](https://github.com/Victorious93/HackerAI-Commander) | Bound companion | AIDL `IHackerAIService`; `core-hackerai` | PARTIAL (not one of the nine room-fleet items) |
| **Pentest-Swarm-AI** | [Victorious93/Pentest-Swarm-AI](https://github.com/Victorious93/Pentest-Swarm-AI) | Bound companion | One command-envelope AIDL (planned). Older REST/AIDL copies in this repo are not LIVE | PLANNED |
| **VictorSuite** | `Victorious93/VictorSuite` (documented; not publicly resolvable 2026-10-14) | Termux IPC | `com.termux` + `RUN_COMMAND` / plugin IPC; gated on their PR #15 | PARTIAL |
| **RootForge OS** | [Victorious93/rootforge-os](https://github.com/Victorious93/rootforge-os) | External node | Their main already has Messenger + JSON (`ai.rootforge.os.action.BRIDGE`). This repo speaks SSH fallback only. No DependencyGuard, no shared signing key | PARTIAL |
| **KYC-AuditLab** | unpublished as of 2026-10-14 | Host process | `kyc_auditlab_status` stub — localhost simulator; hub must not call `/scope` admin | PLANNED |
| **EDL-Commander** | `Victorious93/EDL-Commander` (APK in progress) | Bound companion | Package `ai.edlcommander.companion`. `edl_commander_status` stub. AIDL `IEdlCompanion` copied; bind action `ai.edlcommander.companion.BIND`. Owns Sahara/Firehose | PLANNED |
| **Victorious File Manager** | [Victorious93/VictorFiles](https://github.com/Victorious93/VictorFiles) | External node | `filemanager_status` stub. Their main already has Messenger `ai.victorious.filemanager.action.BRIDGE`. This repo does not bind it. No DependencyGuard, no shared signing key | PLANNED |
| **Victorious Keyboard** | [Victorious93/Victorious-Keyboard](https://github.com/Victorious93/Victorious-Keyboard) | External node | `keyboard_status` stub. Planned Messenger `com.victorious.keyboard.action.BRIDGE`. This repo does not bind it. Never forwards typed text/keystrokes. No DependencyGuard, no shared signing key | PLANNED |
| **Victorious Mesh** | [Victorious93/victorious-mesh](https://github.com/Victorious93/victorious-mesh) | External node | `mesh_status` stub. Planned Messenger `com.victorious.mesh.action.BRIDGE`. Package `com.victorious.mesh` (debug==release). This repo does not bind it. Own release key. No DependencyGuard, no shared signing key | PLANNED |
| **Victorious Browser** | unpublished as of 2026-10-18 (repo not in ratified facts) | External node | `browser_status` stub. Planned Messenger `com.victorious.browser.action.BRIDGE`. Package `com.victorious.browser`. This repo does not bind it. Own release key (CI-only; [planned/unverified]). No DependencyGuard, no shared signing key | PLANNED |

Companion binding glue (`:core-companion`) needs the Android SDK, so it is in the opt-in Android block, not the
default JVM build.

## ✨ Features

- **Training Center memory preview** — Models → On this phone warns when GGUF cache details are missing. For tight or oversized estimates, it can show a shorter context and estimated RAM without changing the saved profile.

Honesty grades: **IMPLEMENTED / PARTIAL / STUB / PLANNED** — see the audit docs. A feature is not “working”
here unless the audit says what was actually run.

| Area | What exists in-repo |
|---|---|
| 🧠 **Agent core** | State machine, tool registry/executor, planner, Forge objective loop, Pilot/Forge session (`core-agent`) |
| 🔌 **LLM providers** | Anthropic, OpenAI, Google Gemini, Groq, on-device (llama.cpp/GGUF by default, optional LiteRT-LM for `.litertlm` files you already have), and **PC-hosted** models (Ollama / OpenAI-compatible) behind one factory; an owner **inference policy** decides where text may go ([`docs/INFERENCE_POLICY.md`](docs/INFERENCE_POLICY.md), [`docs/PC_HOSTED_MODELS.md`](docs/PC_HOSTED_MODELS.md)). Optional **Model shelf** (off by default) searches Hugging Face for GGUF files and shows a Will-it-run estimate. Mock-server tests — **no live API calls in CI** |
| 🛡️ **Security** | Fail-closed `SecurityPolicyEnforcer` / `SecureToolExecutor` (allow / require-approval / deny), grants, audit log, secrets vault ([`docs/SECURITY.md`](docs/SECURITY.md)) |
| 🔨 **Build & deploy (Forge)** | Workspace/pipeline, local process executor (refuses Android project type), remote build delegation, APK lifecycle pipeline (real device executor PLANNED) |
| 📱 **Execution targets** | Android device-control tools (ADB seam), shell allow-list, root-gated tools (`NullRootExecutor` default), Termux `RUN_COMMAND`, Shizuku. The in-app root check (`su -v`, to see which root manager answers) runs through VictorSuite, never inside DroidCommand. VictorSuite runs it only when its privileged switch is on, the Privileged scope is granted to DroidCommand, and the owner approves that exact command on VictorSuite's screen. The tool stays root-gated and still needs owner approval. |
| 🧰 **Security-tooling clients** | HackerAI, Pentest-Swarm, Metasploit and SET modules — all routed through the secure executor |
| 🤖 **Bots & skills** | Helper-bot maker, skills, templates, MCP client, n8n bridge. A `SKILL.md` (or a zip with plain-text notes) can be imported from phone storage after a preview and an explicit tap; the switch is **off by default**, scripts are never run, and listed tools never grant permissions |
| 🕒 **Check-ins** | `core-checkins`: notify-only scheduled check-ins. Each runs a short prompt on a timer, saves a history note and may show a notification. **Off by default**; the model is offered no tools, cannot approve anything and cannot start another run |
| 📱 **Supervised phone control** | The AI looks at this phone's screen (Accessibility first, then Shizuku) and proposes **one** tap, type, scroll, Back, Home, or open-app step. You approve steps on a card. Optional Accessibility screenshot previews stay in the app cache. MCP reads and execution checks use the tree only. **Off by default**; restoring a settings backup forces it off. Login, passwords, codes, captchas, payment, permission dialogs and system settings are handed back to you. Place-order, subscribe, start-free-trial, donate, send-money and transfer-money buttons are handed back too, rather than proposed as taps. The same hand-back covers checkout, bids, payments and top-ups; withdrawals, cash-outs, fund transfers and subscription renewals; submit, publish and tweet; bookings, reservations and premium upgrades; factory reset and erase; clear data and empty trash; close account and cancel subscription or order; grant access and device admin; add payment method and link bank account; emergency call; sideload and turning off Play Protect; and USB debugging approval. Look-alike labels such as Unsubscribe, Orders, Order history and Subscriptions stay allowed. Never run on a real phone in this repo |
| 🔌 **Dock mode** | A computer on the USB cable (the PyraClaw Pi) reads the screen and runs ordinary taps, typing and vertical scrolls without an Allow tap each time, with the display panel off and the phone awake (Shizuku). Passwords, codes, payments and buttons that send, post, agree or delete stay yours. Press power or unplug to take the screen back. **Off by default**; a settings restore forces it off. See [`docs/DOCK_MODE.md`](docs/DOCK_MODE.md). Never run on a real phone |
| 🚦 **Trusted autonomy** | Off by default and after restore. With the floating Stop button attached, up to eight vertical scrolls can run on a single identified scrollable view using Android scroll actions. A repeated screen stops the run. All taps, typing, app launches, navigation, MCP steps and replay steps still require approval. No physical-device validation yet. |
| 🎙️ **Voice fast path** | After the wake word (or a hands-free voice round), simple requests skip the AI. `VoiceFastPath` (in `core-quick-commands`) answers the time and date on the phone, and sends a sentence that matches a quick offline command to the usual quick-command card. It uses rules only (the local model is never asked), so it is fast and cannot invent an action. A command runs hands-free only if you already ticked **Don't ask again** for that harmless action; Do Not Disturb and alarms always need a tap; anything mentioning messages, calls, pay, Wi-Fi or delete goes to the AI as before. **Off by default**; a settings restore forces it off. JVM-tested; never run on a real phone |
| ⚡ **Event triggers** | `core-triggers`: "when this happens, do that." Watches notifications from an app you pick (texts too, via your SMS app), optionally only when they contain a word, or the charger being plugged in or unplugged. Then it reads the notification aloud, offers a quick offline command with a **Do it** button, or offers a phone-control task you still start and approve. Only flashlight, volume and battery can run without asking, and only if you tick that box. It never sends, calls or pays; it ignores its own, ongoing and excluded-app notifications; and each rule has a 1-minute cooldown, 20 runs a day, and a shared 30-an-hour cap. Needs Notification access. **Off by default**; a settings restore forces it off. JVM-tested; never run on a real phone |
| 🔁 **Backup cloud provider** | Under the **PC, then this device, then cloud** policy, pick a second cloud provider in Chat (for example Anthropic first, then Gemini). It receives the conversation only when the first one is down, times out or is rate limited (HTTP 429/5xx); a bad API key is shown, never hidden by switching. Every reply says which provider answered and why the first was not used. Needs its own API key. **Off by default**; a settings restore forces it off. JVM-tested with fake providers; never run against a live API |
| 📼 **Record and replay** | After a supervised run, save the steps and play them back with **no AI**. You still approve each step. Open a recording for a one-time **Check current screen** look (advisory only). Second switch, **off by default**; a settings restore forces it off. Recordings stay on this phone. Never run on a real phone ([`docs/RECORD_AND_REPLAY.md`](docs/RECORD_AND_REPLAY.md)) |
| 📡 **On-phone model share** | `core-local-api`: optional loopback OpenAI-compatible HTTP for other apps **on this phone** to use the loaded GGUF or LiteRT-LM file. **Off by default**; text only; per-app keys; never LAN, tools, or cloud. See [`docs/LOCAL_SHARE.md`](docs/LOCAL_SHARE.md) |
| 🃏 **Answer cards** | `core-generated-ui`: tappable answer cards in Chat |
| ⚡ **Quick offline commands** | `core-quick-commands`: short phrases (flashlight, battery, volume, camera, alarm, Do Not Disturb) after a confirm tap. **Off by default**; never uses the internet. See [`docs/QUICK_OFFLINE_COMMANDS.md`](docs/QUICK_OFFLINE_COMMANDS.md) |
| 🎭 **Custom assistants** | `core-assistants`: named Chat personalities (instructions, colour, model, optional shorter skill/tool list). **Off by default.** Tools can only narrow what the app already allows. Import is JSON/text only, starts off, and never carries permissions. Inspired by PocketPal Pals (MIT) and Jan assistants (Apache-2.0): ideas only; no source copied |
| 📚 **Knowledge** | Conversations (Room), RAG, knowledge graph, on-device Markdown notes vault (`core-notes`), web search |
| 🎙️ **Voice** | STT/TTS logic and on-device neural voice wrappers (never run on a device) |
| 💬 **Communications** | `core-communications`: owner-grant based `communications.*` capabilities for VictorBots/VictorSMS — JVM-tested; Android transport built but never run ([`docs/COMPANION_COMMS.md`](docs/COMPANION_COMMS.md)) |
| ⚙️ **System Settings** | Typed System/Secure/Global editor with journal, readback and rollback, plus whole-table JSON backups with a restore preview ([`docs/SYSTEM_SETTINGS.md`](docs/SYSTEM_SETTINGS.md)) |
| 🛡️ **Phone security** | Advanced → **Phone security**: a read-only look at this phone's screen lock, storage encryption, security patch age (90 / 180 day limits), developer options, USB debugging and whether a VPN is up. Standard Android calls only, no new permission, changes nothing. The VPN line can't tell which VPN it is. Phase 2 adds battery health and temperature, charge cycles (Android 14 and up), free storage, and on a tap a root check through VictorSuite (it asks Allow first) and Island status from VictorLaunch. Phase 3 adds **Check apps**: apps installed outside the Play Store, apps allowed to install other apps, and apps with accessibility, device admin, notification or draw-over access, plus what was installed or updated since the last check (uses the see-all-apps permission; the list stays on the phone). Phase 4 adds **Check this** to the share menu for a link, Android app, PDF or picture: on-phone checks for look-alike or hidden link addresses, files that aren't what they say, PDF scripts and data hidden after a picture, then, with your own VirusTotal key saved on the Phone security page, a lookup of the file's fingerprint or the link. A whole file is uploaded only when you tap Upload. Phase 5 adds **Known malware** (on a tap, each app you installed is fingerprinted and the SHA-256 checked against MalwareBazaar with your own abuse.ch key; the apps stay on the phone) and **AdGuard Home** (reads your Pi's protection status, blocked count and most-blocked domains with the login you save; plain http only on your own network or VPN). Phase 6 adds a **Firewall and deep checks** row that opens victorRoot, whose Firewall tab blocks chosen apps from the internet with root; phase 8 is victorRoot's read-only **Run deep checks** (verified boot, dm-verity, writable system, setuid files, su copies, root boot scripts, hosts file). Not yet run on a phone |
| 🧩 **Small-model broker** | Phase 2 groundwork so phones with 3 to 4 GB of RAM can run small task models without hurting RAM stability, with VictorSMS always first. The contract, a pure-JVM simulation, and an Advanced settings preview live under `core-llm-local/.../broker/`. Models → **Advanced** shows the settings, can switch the VictorSMS priority lock and thermal back-off, and has **Reset to defaults**. Choices are not saved and are not connected to real model runs. The simulation keeps one resident base model and switches tasks by hot-swapping a LoRA adapter; VictorSMS jobs run before other waiting jobs; SMS jobs never go to a PC; every result is a draft for approval (`needsApproval = true`, `sent = false`). Not wired to llama.cpp, LiteRT-LM or the real model runtime, and not tested on a phone or emulator. See [`docs/SMALL_MODEL_BROKER.md`](docs/SMALL_MODEL_BROKER.md) |
| 💳 **Billing** | Entitlement logic (`core-billing`); Play Billing glue and UI not built |
| ⌨️ **CLI** | Device-free Pilot/Forge entrypoint (`:cli`) |

From Models → On this phone → Training Center, tap Open Teach Mode progress or choose the VoIP edition. An updated VictorSMS shows approved training and exam counts by profile. No messages, profile names or results are exchanged. If needed, finish VictorSMS setup first and reopen the screen.

**Night School** in Models → On this phone → Victorious AI Training Center supports an optional CPU demo. Night School can start or cancel a confirmed synthetic CPU demo on an explicitly enabled VictorLinux PC. Check a paired PC for a synthetic run, or [open a saved status report](docs/AI_TRAINING_CENTER.md#night-school-status-file) to review adapter results offline.

## 📸 Screenshots

Captured 2026-10-14 on an API 28 x86_64 emulator (AVD `dca_ui`, TCG — this
host’s KVM hits `kvm_arch_vcpu_create`). Sources: instrumented
`PrimaryScreensScreenshotTest` (production `MainActivity`) and
`adb exec-out screencap` after tapping the real bottom bar. Reproduce with
`./scripts/capture-app-screenshots.sh`. Tool backends are the existing
`Null*` stubs — nothing here executed real root, Termux, Metasploit, or SET.

| Chat (Pilot) | Tool approval | Forge build run | Memory / knowledge | Settings / providers | Notes vault |
|---|---|---|---|---|---|
| <img src="docs/images/chat.png" alt="Chat screen with Mode 1 selected" width="160"> | *UNVERIFIED* — Confirm action dialog not captured. Pilot `run_root_command` was denied (`root is disabled for this session`) before a prompt. The Metasploit form did not reach Run Module via coordinate taps on TCG. | <img src="docs/images/forge.png" alt="Forge engine empty objective" width="160"><br>*Empty Forge UI.* A finished build run needs a live LLM — UNVERIFIED. | <img src="docs/images/memory.png" alt="Persistent Memory empty state" width="160"> | <img src="docs/images/settings.png" alt="Settings mode names and API keys" width="160"> | <img src="docs/images/notes.png" alt="Notes vault" width="160"> |

Additional screens from the same emulator session (not in the table above):

| Tools | Metasploit (Null backend) | Pilot engine | System Logs |
|---|---|---|---|
| <img src="docs/images/tools.png" alt="Tools launcher" width="160"> | <img src="docs/images/tools-metasploit.png" alt="Metasploit form, no program connected" width="160"> | <img src="docs/images/pilot.png" alt="Pilot engine" width="160"> | <img src="docs/images/logs.png" alt="System Logs empty state" width="160"> |

Still UNVERIFIED on emulator and device: live chat against a real provider, a
finished Forge run, the Confirm-action dialog, Social-Engineer Toolkit,
clipboards / automation / coding, voice, GGUF load, and any `Null*` backend
executing for real.

Walkthrough screenshots of the bot maker, Advanced and System Settings screens live in
[`docs/images/manual`](docs/images/manual) and [`docs/images/system-settings`](docs/images/system-settings),
used by the [user manual](docs/MANUAL.md).

## 🚀 Quick start

Default Gradle includes only the JVM modules. These are the commands CI actually runs; this README does not
invent extra ones and does not claim they were re-run when it was written.

```sh
# JVM modules + tests            (.github/workflows/ci.yml)
./gradlew test --continue
./gradlew ktlintCheck --continue

# Android modules' unit tests    (.github/workflows/android-checks.yml; needs SDK/AGP)
./gradlew -PincludeAndroid=true testDebugUnitTest ktlintCheck --continue

# Debug APK                      (.github/workflows/android-apk.yml; needs SDK/AGP + NDK/CMake)
./gradlew :app:assembleDebug -PincludeAndroid=true
# → app/build/outputs/apk/debug/app-debug.apk

# Smaller, phone-sized debug APK (drops x86 / x86_64 / armeabi-v7a native libs)
./gradlew :app:assembleDebug -PincludeAndroid=true -PabiFilter=arm64-v8a

# Device-free CLI (JVM; no Android SDK)
./gradlew :cli:run --args="list-fleet"
./gradlew :cli:run --args="pilot echo text=hello"
./gradlew :cli:run --args="--help"
```

The debug APK bundles native llama.cpp and sherpa-onnx libraries and is large (hundreds of MB with all ABIs
packed). CI’s default is the 4-ABI artifact; `-PabiFilter=arm64-v8a` is the phone-sized one. There is **no**
`assembleRelease` job in the workflows, and `app/build.gradle.kts` does not configure a release `signingConfig`.
First time on a real phone? Read [`docs/FIRST_DEVICE_RUN.md`](docs/FIRST_DEVICE_RUN.md) (written from the code,
not run).

## 🧱 Requirements

**JVM engine** (always included — see `settings.gradle.kts`)

- JDK **21** (CI: Temurin 21)

**Android APK** (opt-in: `-PincludeAndroid=true`, or `includeAndroid=true` in user-level `~/.gradle/gradle.properties`)

- Android SDK: `platforms;android-36`, `build-tools;36.0.0`, `platform-tools`
- NDK `28.2.13676358` (r28c) and CMake `3.22.1` (llama.cpp + sherpa-onnx native builds)
- AGP **9.4.1** (built-in Kotlin), Gradle **9.6.1**, Kotlin **2.5.0**, Compose compiler plugin **2.5.0**
- `:app`: `applicationId` `ai.droidcommand.app`, `minSdk` 28, `compileSdk` 37.2, `targetSdk` 36,
  `versionName` `0.1.11`, Jetpack Compose

## 🔏 Signing

Details: [`docs/SIGNING.md`](docs/SIGNING.md). Debug fingerprint also
re-checked against the committed keystore with `keytool` (alias
`androiddebugkey`, `CN=DroidCommand Debug`).

**Debug (committed, DEBUG ONLY)**

`signing/droidcommand-debug.keystore` is DroidCommand’s **own** debug
identity. It is committed on purpose. It is **not** a secret, **not** a
release key, and **not** a shared fleet keystore.

- Alias: `androiddebugkey`
- Store/key password: `android`
- Distinguished name: `CN=DroidCommand Debug`
- Certificate SHA-256:
  `88:00:51:A6:D9:5D:38:DD:8D:81:E1:93:1E:17:05:48:03:87:D5:93:C3:09:43:53:99:68:E6:EF:11:A0:C8:4D`

`:app`’s debug `signingConfig` points at this file
(`app/build.gradle.kts`). Every CI debug APK and every local
`./gradlew :app:assembleDebug` should carry that fingerprint, so a new
debug build installs over an older one.

If an older debug APK was built before this key existed, uninstall
`ai.droidcommand.app` once; those used a random CI debug key.

**Release (not in this repository)**

The RELEASE key lives **only in CI secrets** and is **never committed**.
`app/build.gradle.kts` does not point at a release keystore.
[`docs/SIGNING.md`](docs/SIGNING.md) says not to reuse the debug keystore
— or any fleet companion key — for release builds.

Bound companions (HackerAI, Pentest-Swarm, EDL-Commander when it lands)
must share DroidCommand’s **production** certificate so Android
`protectionLevel="signature"` binds work
([`COMPANION_PROTOCOL.md`](COMPANION_PROTOCOL.md) “Sign and install both
APKs with the same key”). Independent members (`EXTERNAL_NODE`,
`TERMUX_IPC`, `HOST_PROCESS_TOOL`) must **not** share that key
([`docs/FLEET_CONTROL.md`](docs/FLEET_CONTROL.md)).

- **[Likely]** release APKs of this app are signed with the shared fleet
  **release** key, certificate SHA-256 `9E:A7:B3:14:…:2D:8D`. That
  fingerprint is **not recorded** in this repository’s files
  (`docs/SIGNING.md`, `app/build.gradle.kts`, the committed debug
  keystore). Treat it as fleet-operator knowledge, not as something Gradle
  in this tree can prove.

## 🗂️ Project structure

```text
core-agent/          Agent session, tools, planner, Forge/Pilot
core-llm*/           Provider-independent LLM stack + vendor modules (+ local, factory, routing)
core-security*/      Policy enforcement, secure tool execution, KnownFleet
core-build*/         Forge build/deploy pipeline
core-tools-android/  Device-control tools (ADB seam)
core-termux/ core-root/ core-shizuku/   Execution targets
core-fleet-*/        Fleet messenger, tools, worker, update
core-companion/      AIDL contracts (Android; opt-in)
core-*/              RAG, voice, notes, skills, bots, communications, system-settings, …
cli/                 Device-free entrypoint
app/                 Jetpack Compose UI + Hilt (Android; opt-in)
tools/pc-companion/  PC-side companion (module :pc-companion)
signing/             Committed DEBUG keystore only
docs/                Architecture, audit, security, fleet, manual, integration plans
```

`settings.gradle.kts` is the source of truth: **59** modules are always included (including `core-llm-litert` and `core-quick-commands`). Android modules join with
`-PincludeAndroid=true`: `:app`, `:core-conversations`, `:core-companion`, `:core-rag-android`,
`:core-templates-android`, `:core-knowledge-android`, `:core-llm-local-android`, `:core-llm-litert-android`, `:core-voice-android`,
`:core-voice-neural-android`. Re-check the file before trusting these counts as they age.

## 📖 Documentation map

| Start here | For |
|---|---|
| [`docs/MANUAL.md`](docs/MANUAL.md) | Using the app (screens, bots, safety) + remote-control reference |
| [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) | Per-component status |
| [`docs/AUDIT_2026-09-05.md`](docs/AUDIT_2026-09-05.md) | Requirements matrix and dated addenda (newest at the bottom) |
| [`docs/SECURITY.md`](docs/SECURITY.md) | Storage, networking, secrets, logging, tool execution |
| [`docs/FLEET_CONTROL.md`](docs/FLEET_CONTROL.md) · [`COMPANION_PROTOCOL.md`](COMPANION_PROTOCOL.md) | Fleet classes and the AIDL contract |
| [`docs/INFERENCE_POLICY.md`](docs/INFERENCE_POLICY.md) · [`docs/PC_HOSTED_MODELS.md`](docs/PC_HOSTED_MODELS.md) | Where model calls may go |
| [`docs/ON_DEVICE_GGUF_CHECKLIST.md`](docs/ON_DEVICE_GGUF_CHECKLIST.md) · [`docs/FIRST_DEVICE_RUN.md`](docs/FIRST_DEVICE_RUN.md) | Device checklists |
| [`docs/SIGNING.md`](docs/SIGNING.md) | Debug vs release signing |
| [`docs/KAI_INTEGRATION.md`](docs/KAI_INTEGRATION.md) · [`docs/KAI_INTEGRATION_PLAN.md`](docs/KAI_INTEGRATION_PLAN.md) | Kai capability map and phased plan (Phase 2 needs owner approval) |
| [`docs/QUICK_OFFLINE_COMMANDS.md`](docs/QUICK_OFFLINE_COMMANDS.md) | Short on-phone commands (flashlight, volume, alarm) after a confirm tap |
| [`docs/SMALL_MODEL_BROKER.md`](docs/SMALL_MODEL_BROKER.md) | Small-model broker contract, JVM simulation and Advanced settings preview |
| [`docs/RIVAL_FEATURE_PLAN.md`](docs/RIVAL_FEATURE_PLAN.md) | 50-product competitive design priorities, linked to existing acceptance gates (planned) |

## 🏷️ Status conventions

Every intentional non-real implementation is named as such (`Mock*`, `Null*`). A component is **IMPLEMENTED**
only when `./gradlew test` passes for it. Device, root, live LLM credentials and on-device execution stay
**PLANNED / UNVERIFIED** rather than faked. Read the audit addenda before assuming any capability is complete.

## 🤝 Contributing

1. Work on a branch and open a PR; never push to `main`. Merge only when every check is green.
2. Keep status honesty: don’t mark device-only work IMPLEMENTED without evidence.
3. Prefer pure-Kotlin cores with tests; thin Android shells.
4. Security-sensitive paths (tool execution, secrets, logging) stay fail-closed.
5. Companion protocol changes need coordinated copies in companion repos — see `COMPANION_PROTOCOL.md`.
6. Don’t mix bound-companion, external-node, Termux and host-process classes — see `docs/FLEET_CONTROL.md`.
7. Never commit secrets (API keys, tokens, keystore passwords, `.env`).

## 📜 License

Licensed under the **Apache License, Version 2.0** ([`LICENSE`](LICENSE)); SPDX `Apache-2.0`. Bundled third-party
notices stay under [`third_party/`](third_party/) (LiteRT-LM and Shizuku: Apache-2.0; Mermaid: MIT; Shaderc, glslang and SPIRV for the Vulkan backend: see `vulkan-shaderc/NOTICE.md`).

Companion apps are independently licensed (notably Pentest-Swarm-AI from AGPL-3.0 upstream; VictorSuite from
Termux/GPLv3). DCA integrates across process boundaries and does not vendor their source; GPL/AGPL code must not
be linked into this repo.
For on-device GGUF inference with the Vulkan backend, llama.cpp compiles shaders at runtime on the phone rather than bundling precompiled shaders. This can add setup time when the backend initializes; CPU inference doesn't use Vulkan shaders.

The one exception is glslang's Bison-generated parser, linked into the Vulkan backend since llama.cpp v1.2.0
under GPL-3.0's Bison exception; see [`third_party/vulkan-shaderc/NOTICE.md`](third_party/vulkan-shaderc/NOTICE.md).

---

<p align="center"><sub>Victorious Framework · droidcommand-AI</sub></p>

## Security checks

`.github/workflows/security-scan.yml` scans for committed secrets (gitleaks, full git history) and known-vulnerable dependencies (osv-scanner, plus direct Gradle dependencies) on every pull request, on pushes to `main` and weekly. It is report-only: findings show as warnings and in the run summary, with secret values redacted, and never block a merge.

The shell-route guard (`scripts/ci/check_app_shell_routes.py`) fails the build if `:app` wires a shell path that bypasses VictorSuite. It reads past comments, including code that follows the end of a multi-line block comment (Python tests in `scripts/ci/`; CI only, no app change).

### Fleet Guide — Victor Assistant

In DroidCommand AI, go to Settings → Voice → Victor Assistant → Open default apps.
Select Digital assistant app and choose DroidCommand AI if available. Use the phone’s assistant gesture to open the Victor Assistant panel. If you previously chose the old Chat entry, select DroidCommand AI again.
Choose a permitted imported GGUF and tap **Ask locally**, or choose **Chat policy** if configured in Chat → Options → Where replies come from.
Check the displayed policy before sending. It can route your question and up to three recent exchanges to a PC or cloud provider.
The panel has no tools or screen access. Switching models, New chat and closing the panel clear the in-memory exchanges.

Tap **Dictate** and review the text before tapping Ask. Android speech recognition may use the network. Voice ID still applies when enabled.
With the wake model installed, **Enable wake word** listens while the panel is visible. Stop mic or leaving the panel stops panel listening.
Use **Read aloud** to hear the last reply and **Stop speech** to interrupt it.
**Open Chat** opens regular Chat for more options. Panel text does not transfer. Close, swipe down or press Back to dismiss.
This shortcut ignores supplied commands and does not start listening. Existing wake word settings are separate.
To switch back, choose your previous assistant in Android’s Default apps. VictorLaunch is optional and its Ask dialog still works separately.

### Fleet Guide — Victor Assistant music controls

Start a queue in VictorLaunch → Widgets → Music and enable its DroidCommand assistant add-on.
Open Victor Assistant and tap Music for Play, Pause, Previous and Next. No language model is required.
You can also type or dictate “pause music”, “resume music”, “next track” or “previous song” and tap the matching VictorLaunch button.
Only the selected action goes to a verified launcher. Recognition alone never changes playback.

### Fleet Guide — Victor Assistant Memory Vault

Open **Victor Assistant → Memory Vault** on an unlocked phone. Choose a topic, review your text and tap **Save note**. You can edit it or choose **Forget this note → Delete note**. To use a saved note for one question, select an imported local model first, reopen that topic and tap **Ask locally with this note**. These notes stay separate from regular Chat memory, cloud routing, bot permissions and training. The current version stores one short note per topic on this phone.

[Personal assistant plan and verification checklist](docs/VICTOR_ASSISTANT.md) covers Apprentice Mode, Skill Library, Personality Studio, Dream Mode, Night School and continuity across devices. These follow-up milestones are planned.

### Fleet Guide — Dock mode

On the phone: Advanced → Built-in features → Dock mode, then Copy dock key. Save the key on the Pi and run
`pyra-phone <device> read`. Press the power button or unplug to take the screen back; replug to resume.
Setup, limits and what stays yours: [Dock mode](docs/DOCK_MODE.md). Not yet tried on a phone.

# Kai → DroidCommand AI capability map

This document records an evidence-based review of `Victorious93/Kai`
against this repo's existing architecture, per the project owner's
"Integrate Kai capabilities into DroidCommand AI" prompt. It is the
`KAI-###` companion to `docs/AUDIT_2026-09-05.md` and
`docs/CAPABILITY_ROADMAP_PROMPT.md`. Read those first for what DCA
already has; this document only records what Kai adds on top, and the
decision for each area.

**Architectural independence.** DCA keeps its identity, modules, security
pipeline, and companion-app integrations. Kai is a **read-only
reference**. This build does not require a Kai checkout, submodule, or
running Kai service. Adaptation is licensed reuse with attribution, not
a merge and not a formal clean-room process (Kai's docs/source were read
directly).

**Commits reviewed this session (2026-10-30):**

- DroidCommand AI `main`: `c9d9116fe1ea778cd686afb6190a3f5191f9a08c`
  (`fix: fleet live connect bundle (#258)`) is the branch point for
  this refresh. The owner's prompt
  named `ba1deea41a22f516ea22cffadfcefc098550d8e1` as a 2026-10-07
  navigation anchor, not a downgrade target. Recent `main` commits
  reviewed before branching include inbound COMPANION_ASSIST (#256),
  Victorious File Manager CODE_ASSIST (#255), cert-pin fail-close (#254), HackerAI
  `executeEnvelope` (#252), and bugsweep #257.
- Kai `main`: `3818b2fccc0fb9bc977ab198b8bdb4a647dbab47` (prompt
  anchor; still HEAD on 2026-10-30). Cloned read-only, `--depth 1`,
  not modified.

**Method:** Kai's `docs/features/` (21 markdown files, each "Last
verified: 2026-10-02") were listed and the rows below re-checked against
the files they name. DCA overlap was re-read against current
`settings.gradle.kts`, `core-*` sources, and the latest audit addenda —
not the 2026-10-07 module count. No Kai file was copied into this tree.

**Inbound / remote-control constraints this map does not change:**

- 14 included / 4 excluded inbound `COMPANION_ASSIST` callers (VictorBots
  added 2026-11-09 with owner approval)
  (`docs/ENTRY_POINTS.md`, `InboundEntryPointCatalog`). Cert pins stay
  in `KnownNodeSigningCatalog` / `KnownFleet` only.
- `RemoteControlConfig.externalControlEnabled` stays **false** by
  default.
- Destructive actions stay `confirmation_required`.

**Format:** one row per capability. **Decision** is one of: *extend
existing*, *adapt source* (non-verbatim rewrite of documented behavior
after reading Kai), *new adapter*, *optional later phase*, *blocked*.
Implementation status is separate from the decision.

---

## KAI-001 — Rich chat (history, streaming, attachments, markdown/kai-ui, model selection)

**Kai:** `ui/chat/`, `data/RemoteDataRepository.kt`, `ui/markdown/`.
Compose chat: history, per-provider streaming, image/PDF attachments
gated per model, markdown including a `kai-ui` fence (KAI-011),
copy/share, live model switching, visible fallback attempts.

**DCA overlap (2026-10-30):** `ConversationStore` /
`JsonFileConversationStore` / Android `RoomConversationStore` persist
chats. `:app` Chat screen + `ChatSession` stream through
`LlmProvider.completeStreaming` / `StreamingLlmProvider.stream` (no
longer request/response-only). Model picker and Settings key entry
exist. `LlmRequest` still has **no** image/PDF attachment type.

**Destination:** `app` (UI), `core-llm` (already has streaming).

**Decision:** *extend existing* for remaining UI (markdown/math, copy/
share, visible provider-attempt status); *optional later phase* for
attachments (needs a real `LlmRequest` modality field and per-provider
limits). Do not treat a stub screen as done.

**Implementation status:** PARTIAL — streaming + history + model
selection exist; attachments and kai-ui rendering do not.
**Acceptance (later):** streamed tokens render incrementally; a
provider that cannot take an image fails clearly rather than pretending.

---

## KAI-002 — Persistent memory (categorized, reinforced, promotable)

**Kai:** `data/MemoryStore.kt`, `data/ChatSystemPromptBuilder.kt`,
`data/HeartbeatManager.kt`. Four categories (General/Learning/Error/
Preference), hit-count reinforcement, promotion into soul text, tools
`memory_store` / `memory_learn` / `memory_forget` / `memory_reinforce` /
`promote_learning`. Injected into the system prompt (2 000-char on-device
cap; uncapped remote).

**DCA overlap:** `KnowledgeStore` / `KnowledgeGraph` / Second Brain
`memory/` (`MemoryClass`, `MemoryWriter`, `MemoryRetriever`,
`TokenBudgetManager`) is a **richer** graph store. It does not yet
carry Kai's four-category taxonomy, hit-count promotion, or those five
tools. Do not add a second KV store.

**Destination:** `core-agent.KnowledgeStore` / `memory/` (extend).

**Decision:** *extend existing*. Budget through `TokenBudgetManager`,
not a second 2 000-char constant. New tools register through
`ToolRegistry` / `SecureToolExecutor`.

**Implementation status:** PARTIAL. Graph + budgeted retrieval already
exist. The 2026-10-31 Brain slice (grown 2026-10-31e) adds a
from-scratch markdown vault (`core-notes` parser/index/BM25 + file
tree + graph + daily notes + confirm-to-save) gated by
`AssistantCapability.BRAIN` (default OFF; Brain screen: "AI can read
and write these notes"). Kai categories, hit-count, and promotion
into Persona are still NOT STARTED.
**Acceptance (Phase 2+):** restart-surviving memories; visible
reinforcement; promotion into `Persona` is user-visible and reversible.

---

## KAI-003 — Personality / system instructions

**Kai:** `data/ChatSystemPromptBuilder.kt`, `data/AppSettings.kt` soul
text. One free-text soul plus baked-in honesty/tool-use sections the
user cannot strip while tools exist.

**DCA overlap:** `Persona` / `StyleProfile` / `PersonaManager` is
already richer. No Compose editor for an active persona was found
under `:app` this session. Precedence between persona, `core-templates`
`Skill`, and `SecureToolExecutor` policy is not a single documented
stack.

**Destination:** `core-agent.Persona`, `:app` Settings.

**Decision:** *extend existing* (UI + documented precedence). Do not
add a parallel "soul" string.

**Implementation status:** FIRST SLICE (Custom assistants, 2026-12-14).
The owner-facing personality surface is **Custom assistants**, not a
second soul string and not a rewrite of `Persona`. Each assistant has a
name, a fleet-neon colour, instructions that become Chat system text,
a chosen model already on this install, optional temperature/length,
and an allowed list of skills and tools that can only *narrow* what
the app already permits. Approvals, rate limits and safety gates are
unchanged. The built-in Default assistant matches today's Chat. A
Settings switch (Advanced → Built-in features → Custom assistants)
defaults **off**; restoring a settings backup forces it off. Import is
plain JSON/text only, starts disabled, and never carries tool
permissions. `Persona` / `StyleProfile` stay the style layer; helper
bots stay one-job bots. Never run on a device.
**Acceptance:** editing a persona / assistant changes the next turn's
system prompt; policy denials still win over that text.

---

## KAI-004 — Provider configuration, fallback, streaming

**Kai:** `data/Service.kt`, `data/RemoteDataRepository.kt`. Multiple
configured instances, ordered fallback, capability discovery, visible
attempt status.

**DCA overlap:** `MultiLlmConfigLoader`, `LlmProviderFactory`,
`ModelRouter`, `AiProviderSelector`, Anthropic/OpenAI/Google/Groq
providers, `StreamingLlmProvider`, `HttpUrlConnectionTransport` (Android)
and `JdkHttpTransport` (JVM, pinning/mTLS). No competing router should
be added. Local-to-cloud fallback must stay off unless the user allowed
the cloud provider.

**Destination:** `core-llm`, `core-llm-factory`, `core-remote`.

**Decision:** *extend existing*. Add protocol adapters only when a
provider is genuinely missing. Foundation delivered
`PlatformHttpTransport` (this session) so new call sites pick an
Android-safe transport without loading `java.net.http` on device.

**Implementation status:** PARTIAL — multi-provider + streaming +
Android transport exist; visible per-attempt UI and a LiteRT adapter
do not.
**Acceptance:** the provider that answered is named; no unapproved
endpoint is used; unsupported modalities are unavailable, not faked.

---

## KAI-005 — Local inference (LiteRT vs GGUF)

**Kai:** LiteRT on-device models, pinned downloads, idle release.
**DCA:** GGUF stays the default on-phone engine (`core-llm-local` +
`core-llm-local-android`, llama.cpp, `ChatSession.sendLocal`). A second,
optional engine now exists beside it: `core-llm-litert` (JVM seam) +
`core-llm-litert-android` (Google's published LiteRT-LM Android artifact
`com.google.ai.edge.litertlm:litertlm-android:0.20.1`, Apache-2.0).

**How to turn it on:** Advanced → Built-in features → Faster engine
(LiteRT-LM). It is **off by default**. Restoring a settings backup
forces it off. Then pick a `.litertlm` file already on the phone
(Models or Chat → import). Nothing here downloads a LiteRT model.
CPU / GPU / NPU can be chosen; if GPU or NPU cannot start, the reply
uses CPU and says so. Chat names the engine in use. Switching is
always the owner's choice — turning the switch off does not silently
fall back to GGUF or the cloud.

**Decision:** parallel adapter; **do not replace** GGUF. This slice
does **not** add a LiteRT download source (Kai's pinned-download /
idle-release pieces stay later).

**Implementation status:** GGUF path IMPLEMENTED (fake-backend JVM
tests; device inference UNVERIFIED). LiteRT-LM first slice ON DISK /
JVM-tested (engine pick, backend fallback, default-off, restore-forces-off,
Chat labels). The native SDK is packaged for **arm64-v8a only**. Not
run on a real phone. An x86 emulator cannot load the native library
and falls back with a plain message; the app still builds and launches.

**Model shelf (2026-12-14, not from Kai):** Hugging Face GGUF search
and a “Will it run on my phone?” estimate sit on the existing catalog
downloader. Gate `modelShelfEnabled` (default off). `.litertlm` is a
reserved listing hook only; this slice does not download or run
LiteRT-LM. That engine lives behind the separate Faster engine switch.

---

## KAI-006 — MCP client (beside the existing MCP server)

**Kai:** `mcp/McpClient`, `McpServerManager` — client that imports
remote tools. **DCA:** `core-mcp.McpToolServer` is an MCP **server**.
Complementary, not competing. Server executor is `ToolRunner` (accepts
`SecureToolExecutor`); JSON array/object args are preserved as JSON
text; explicit JSON `null` is omitted. This session added
`ToolParameterSchema` validation and `ToolCallEnvelope` call ids on
that path.

**MCP client — now wired (2026-11-10).** The client side lives in
`core-skills` (`ai.droidcommand.skills.mcp`) and the phone app:

- `McpToolSource` is the one interface for "a connection to an MCP
  server". Two implementations: `core-mcp.McpToolClient` (the official
  MCP Kotlin SDK client, JVM) and `HttpMcpToolSource` (MCP Streamable
  HTTP over core-remote's `HttpTransport`, used on the phone so the APK
  does not pull in ktor / the SDK).
- `McpToolCatalog` loads each turned-on server's tools into the app's one
  `ToolRegistry` as `McpBridgedTool`s named `mcp_<server>_<tool>`, and
  removes them again on refresh or when MCP is turned off.
- **Off by default.** Nothing is contacted unless
  `AssistantCapabilitySettings.mcpClientEnabled` is on (Advanced → Extra
  AI tools (MCP), which asks before turning on). The owner adds a server
  address there; an optional token goes to `EncryptedSecretsVault`
  (`mcp.server.<id>.token`), never to prefs or the repo.
- **Same path as every other tool.** A loaded MCP tool is only pickable
  in Bot Maker. In Chat, a helper bot reaches it only if its allow-list
  names it (`ScopedToolRunner`), then `SecureToolExecutor` (policy,
  approval dialog, audit). MCP tools are `SENSITIVE` + `NETWORK`, never
  auto-approved by the read-only policy, and never offered to the Pilot
  or Forge planners (empty `allowedModes`). A skill file's `tools:` list
  never grants one.
- **Confirm before write.** A tool the server does not mark
  `readOnlyHint: true` also asks inside the tool, with the exact inputs,
  before anything is sent; YOLO and grants cannot skip that ask.
  `destructiveHint: true` or no hints at all (MCP's defaults) gets the
  stronger "can delete or overwrite" wording. The hints come from the
  server, so they can only add asks, never remove the normal dialog.
- Server down, timeout, 401/403, error codes, JSON-RPC errors and
  unreadable answers become plain messages (settings row or tool
  result), never a crash.
- Not done: prompts/resources, stdio servers on the phone, OAuth sign-in
  flows (token paste only), plain Chat without a helper bot (still runs
  no tools). Not tested on a real phone.

**Destination:** `core-skills` (`ai.droidcommand.skills.mcp`) + `app/mcp`;
`core-mcp` keeps the server and the SDK client.

**Decision:** *new adapter* for the client. Wrap imported tools as
`core-agent.Tool` through `SecureToolExecutor`. Disabled until
`AssistantCapabilitySettings.mcpClientEnabled` is on (Foundation
default **false**).

**Implementation status:** server prerequisites IMPLEMENTED; client
IMPLEMENTED and wired into core-skills and the phone app's helper-bot
Chat path (JVM unit tests with a fake MCP server; device UNVERIFIED).

---

## KAI-007 — SKILL.md skills

**Kai:** SKILL.md parse/install, slash-command activation, bundled
resources, per-turn injection. **DCA:** two different "skill" ideas, kept
apart on purpose:

- Chat library "skills" (`core-templates.Skill`) are saved prompt bundles
  (system text + optional provider hint). That older Chat concept is
  unchanged.
- **Skill files** are packaged `SKILL.md` instruction folders
  (`core-skills`: parse, discover, registry, prompt assembly). They are
  not Chat prompts. `Persona` stays style identity.

**Local import (2026-12-14):** Victorious can pick a `SKILL.md` (frontmatter
`name`/`description`) or a zip of one plus plain-text reference files
from this phone via the system file picker (Storage Access Framework).
A preview (name, description, full text, included files, warnings) is
required; nothing is stored until **Add skill**. Duplicate names ask to
replace or rename (never silent overwrite). Imported skills show up in
the existing Skill files list, start **off**, can be turned off, and
delete asks to confirm. Optional export writes the skill back out as
markdown or a zip.

**Safety:** imported files are never executed (no scripts, shell,
Termux, or intents). Script/binary types are refused or stored as inert
flagged text. Frontmatter `tools` / `allowed-tools` is shown as
information only and does not grant tools or skip approval. No URL
download and no skill store. Zip path traversal, symlinks, nested zips,
oversize, and zip64 are refused. Gate:
`AssistantCapability.SKILL_FILE_IMPORT` (`skillFileImportEnabled`),
default **off**, under Advanced → Built-in features. Restoring a
settings backup forces this switch off. Settings export still does not
carry secrets.

**Decision:** *adapt source* for SKILL.md lifecycle on top of the
existing `core-skills` model (not a second skill type). Skill install
must not grant tool permissions. Script-bearing skills are **not**
executed; `skillScriptsEnabled` still only means "use instruction
files", not "run scripts".

**Implementation status:** prompt-bundle Chat skills PARTIAL; SKILL.md
loader + local file import IMPLEMENTED (JVM-tested; phone UI ON DISK,
never run on a device). Slash-command activation and Kai-style skill
stores are NOT STARTED and not wanted for this slice.

---

## KAI-008 — Tasks, heartbeat, background execution

**Kai:** `TaskScheduler.kt`, `HeartbeatManager.kt`, daemon foreground
service (`docs/features/daemon.md`, `docs/features/heartbeat.md`,
`docs/features/tasks.md`). **DCA:** `MacroScheduler` /
`ScheduledExecutorServiceScheduler` persist and fire macros on a JVM
thread — not Android WorkManager/Doze-aware, no heartbeat, no active
hours.

**Decision:** *extend existing* scheduler taxonomy; *optional later
phase* for Android daemon/heartbeat. Background automation stays off
until `backgroundAutomationEnabled` is on.

**Implementation status:** JVM macros IMPLEMENTED. Notify-only scheduled
check-ins (2026-12-13 first slice, `core-checkins` + `:app` WorkManager):
Victorious writes a short prompt and a schedule; when it fires the model answers
in text only (no tools), a notification and a history note are saved.
Master switch `scheduledCheckInsEnabled` default **off**. Inspired by
Kai heartbeat/scheduled tasks (Apache-2.0): ideas only; no Kai source
copied. Never run on a device. Heartbeat/daemon as Kai ships them is
still NOT STARTED.

---

## KAI-009 — Linux environment and terminal

**Kai:** Debian (Kai Build) + Alpine, PRoot GPL binaries, package
manager, conversation shells, PTY. **DCA:** `core-termux` /
VictorSuite `RUN_COMMAND`, `core-shell`, `core-root`. No embedded
PRoot module. Kai's bundled `libproot.so` is **GPL-2.0** — do not
copy it; source independently from Termux PRoot if this phase is
approved later.

**Decision:** *optional later phase* (`core-proot`). Prefer Termux/
VictorSuite when that already satisfies the request. Gated on
`linuxEnvironmentEnabled` (default off). PRoot is not a VM.

**Implementation status:** Termux/root PARTIAL; PRoot NOT STARTED.

---

## KAI-010 — Kai Build (coding workspace)

**Kai:** `build/`, `build/runtime/`, `BuildAgents.kt`,
`BuildProotExecutor.kt`. Project folders + PTY for optional CLIs.
**DCA:** `core-build` `BuildPipeline`, `core-coding-session`, Developer
Mode / Forge. Kai Build is not proof of an on-device Android compiler.

**Decision:** *optional later phase*. Connect to `BuildPipeline` only
after SDK/JDK/Gradle compatibility is verified. Gated on
`kaiBuildEnabled` (default off). User-initiated CLI installs only.

**Implementation status:** NOT STARTED.

---

## KAI-011 — Generated interactive UI

**Kai:** `ui/dynamicui/`, validated declarative tree, callbacks, chat
fallback. **DCA:** `core-generated-ui` (bounded `answer-card` JSON
parser) plus Chat Compose cards.

**Decision:** *adapt source* for a bounded schema/parser (pure JVM);
Compose renderer for a small, fail-closed card (choice / yes-no / tiny
form). Inspired by Kai's interactive UI
(https://github.com/SimonSchubert/Kai, Apache-2.0): ideas only; no Kai
source was copied. Disabling `generatedUiEnabled` must disable
interactive behavior, not only omit prompt text. A card can only send
Victorious's next chat message — never a tool, approval, URL, intent, or
settings change.

**Implementation status:** FIRST SLICE ON DISK (2026-12-13) — JVM
parser + Chat renderer + Advanced toggle, all off by default. Never
run on a device.

---

## KAI-012 — Personal tools (search, fetch, calendar, mail, SMS, TTS)

**Kai:** `tools/WebSearchTool.kt`, `FetchUrlTool.kt`, notifications,
calendar, alarms, TTS, email/SMS. `fetch_url` SSRF-guards private
address classes on every redirect hop.

**DCA overlap:** `core-websearch` (Brave + SerpAPI fallback,
`ChatSession` toggle, vault keys); `core-voice` TTS/STT (JVM +
Android wrappers); `core-tools-android` notification listing stub.
No `fetch_url` SSRF tool. Calendar/email/SMS send paths are not
wired as Kai-style tools.

**Decision:** *extend existing* web search/voice; *adapt source* for
`fetch_url` SSRF (later); Android send tools stay gated on real
permissions + `mailboxAccessEnabled` / `smsAccessEnabled` (default
off) and `ApprovalFlow` `SENSITIVE` + confirmation.

**Related, not a Kai tool:** Quick offline commands (`core-quick-commands`,
2026-12-14) turn a short phrase into one allow-listed phone action after a
confirm tap. They are not Kai personal tools, not SMS/call, and not a
cloud call. See `docs/QUICK_OFFLINE_COMMANDS.md`.

**Implementation status:** web search + voice PARTIAL; fetch_url /
mail / SMS send NOT STARTED. Quick offline commands are a separate
first slice (JVM-tested; phone UI ON DISK, never run on a device).

---

## KAI-013 — Settings and data portability

**Kai:** `data/AppSettingsImportExport.kt`,
`docs/features/settings-export-import.md`,
`docs/features/encryption.md`. Section-selective export; posting keys
never exported; Replace vs Merge; secure platform storage.

**DCA overlap:** `SecretsVault` / `EncryptedSecretsVault` /
`KeystoreSecretsVault`; unified fleet backup spec
(`docs/specs/UNIFIED_BACKUP.md`) which already forces
`externalControlEnabled=false` on import. No Kai-style
section-selective assistant export. This session added
`AssistantCapabilitySettings` (all capabilities default **off**,
persisted, corrupt file fails closed).

**Decision:** *extend existing* vault + capability settings
(Foundation, this session); *optional later phase* for selective
conversation/memory export. Imports must not silently enable MCP,
schedules, or tools. Secrets export only by explicit selection.

**Implementation status:** PARTIAL — secrets + capability gates
exist; selective export/import NOT STARTED.

---

## KAI-014 — Splinterlands

**Kai:** isolated Hive-signed auto-battle. **DCA:** none, and none
expected.

**Decision:** *optional later phase*, lowest priority, only if the
owner asks by name. Never a core dependency.

**Implementation status:** NOT SCHEDULED.

---

## Capabilities checked and folded into the rows above

- `reasoning.md` / `appearance.md` — UI chrome; folds into KAI-001.
- `encryption.md` — vault; KAI-013.
- `daemon.md` — Android foreground service; KAI-008.
- `multi-service.md` — provider list; KAI-004.
- `notifications.md` / `sms.md` — KAI-012.
- `tools.md` — native tool catalog; KAI-012 + existing DCA tools.

No 15th capability row is required.

### Supervised phone control (not a Kai row)

Owner-driven, one-step-at-a-time phone taps with an on-screen approval card
(`core-screen-adapter` + Advanced). Default **off**; a settings restore
forces it off. It is not a Kai capability, does not change
`externalControlEnabled`, and does not turn on Chat `allowUiActions`.
See `docs/SCREEN_CONTROL_RESEARCH.md`. Device UNVERIFIED.

**Record and replay** (same module, second switch `recordAndReplayEnabled`,
default **off**, restore forces off): save a finished supervised run and play
the steps back with no model. The owner still sees the list and approves each
step. **Check current screen** is a one-time foreground look at the first
step (advisory; replay still re-checks). File format: `docs/RECORD_AND_REPLAY.md`.
Device UNVERIFIED.

---

## Foundation delivered this session (Phase 1)

| Item | Where | Status |
|---|---|---|
| Capability map (this file) | `docs/KAI_INTEGRATION.md` | refreshed against current commits |
| Phased plan | `docs/KAI_INTEGRATION_PLAN.md` | Phase 1 done; Phase 2+ gated |
| Android-capable HTTP transport | `core-remote.HttpUrlConnectionTransport` (pre-existing); `PlatformHttpTransport` factory (this session) | JVM-tested; `:app` already injects `HttpUrlConnectionTransport` |
| Per-capability settings, default OFF | `core-config.AssistantCapabilitySettings` + file/in-memory stores | JVM-tested; does not touch `externalControlEnabled` |
| Secrets persistence | `EncryptedSecretsVault` / `KeystoreSecretsVault` | pre-existing; unchanged |
| Tool schema + call ids + string-map adapter | `ToolParameterSchema`, `ToolArgumentCodec`, `ToolCallEnvelope`; `McpToolServer` validates when a schema is set | JVM-tested |
| MCP server `ToolRunner` + nested JSON args | `core-mcp` | pre-existing 2026-10-07; still in place |
| Android modules opt-in | `settings.gradle.kts` `includeAndroid=true` | pre-existing; this environment has no `ANDROID_HOME`, so `:app:assembleDebug` was not re-run here |
| Inbound 13/4 + cert gating | `InboundEntryPointCatalog` | **unchanged** |
| `externalControlEnabled` default false | `RemoteControlConfig` | **unchanged** |
| Destructive `confirmation_required` | Companion assist + remote-control transports | **unchanged** |

Do not count a toggle, placeholder screen, or fake executor as an
integrated Kai capability. The settings object is a gate, not the
feature.

---

## Licensing

- **Kai:** Apache License 2.0 (`LICENSE.txt`, read 2026-10-30). Safe
  to adapt behavior with attribution.
- **Kai native binaries are not Apache-2.0** (`THIRD_PARTY_LICENSES.md`):
  PRoot GPL-2.0, talloc LGPL-3.0 under `androidApp/src/main/jniLibs/`.
  Future PRoot work must source binaries independently and carry those
  notices — never inherit them by copying Kai's jniLibs.
- **This repo** still has no `LICENSE` file. This document does not
  invent one.
- Provenance: no Kai source file is copied here. "Adapt source" means
  a non-verbatim rewrite after reading Kai. Future implementers must
  record which Kai file informed the design at the point of coding.

---

## Summary table

| ID | Capability | Decision | Status (2026-10-30) |
|---|---|---|---|
| KAI-001 | Rich chat | extend existing + later attachments | PARTIAL (streaming exists) |
| KAI-002 | Persistent memory | extend existing | PARTIAL (graph + Brain notes app; no Kai categories yet) |
| KAI-003 | Personality | extend existing (UI) | FIRST SLICE — Custom assistants (off by default; device UNVERIFIED). `Persona` model unchanged. |
| KAI-004 | Providers / fallback | extend existing | PARTIAL |
| KAI-005 | Local inference (LiteRT) | optional later; keep GGUF | GGUF PARTIAL; LiteRT-LM first slice ON DISK (toggle off by default; pick `.litertlm` on the phone; no new download; never run on a device) |
| KAI-006 | MCP client | new adapter | server done; client wired into core-skills (`McpToolCatalog`) and the phone app (Advanced → Extra AI tools, helper-bot Chat path); off by default; device UNVERIFIED |
| KAI-007 | SKILL.md | adapt source | loader + local SAF import IMPLEMENTED (off by default; device UNVERIFIED); Chat prompt-skills stay a separate concept |
| KAI-008 | Tasks / heartbeat | extend existing + later | macros done; notify-only check-ins FIRST SLICE (off by default; device UNVERIFIED); Kai-style heartbeat/daemon NOT STARTED |
| KAI-009 | Linux / PRoot | optional later | Termux PARTIAL |
| KAI-010 | Kai Build | optional later | NOT STARTED |
| KAI-011 | Generated UI | adapt source (bounded cards) | FIRST SLICE (parser + Chat cards; off by default; device UNVERIFIED) |
| KAI-012 | Personal tools | extend + adapt later | websearch/voice PARTIAL |
| KAI-013 | Settings / portability | extend + later export | PARTIAL (gates this session) |
| KAI-014 | Splinterlands | optional later | NOT SCHEDULED |

Per-phase work is in `docs/KAI_INTEGRATION_PLAN.md`.

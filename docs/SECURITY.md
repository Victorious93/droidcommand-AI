# Security requirements — DroidCommand AI

This document exists because a detailed Codex engineering brief (stored
verbatim in this repo's git history as the commit that added this file —
see `git log -- docs/SECURITY.md`) specified concrete Android security
requirements — storage boundaries, networking, secure tool execution,
secrets, logging — that this repo did not yet have written down in one
place. It reconciles that brief against what's **already implemented**
here so a future session builds on the existing `core-security`/
`core-shell` stack instead of reinventing it, and states plainly which
requirements are **not yet applicable** because the Android `:app` module
itself is still PLANNED (no Android SDK exists in this JVM-only
environment; see `CLAUDE.md`).

Treat this as a durable requirements/design doc, updated as each item
below moves from PLANNED to IMPLEMENTED — not a one-time audit output.

## Already implemented (JVM-side, provider/target-agnostic)

These exist today in `core-security`/`core-agent`/`core-shell` and are
the foundation every Android-specific piece below must plug into, not
duplicate:

- **Controlled tool execution boundary** — `SecureToolExecutor` wraps
  `ToolExecutor` with a `SecurityPolicyEnforcer` check that runs *before*
  a tool is ever invoked; a `Deny` never reaches the tool. This is
  already the "Input → Parse → Validate → Allowlist → Permission Check →
  Confirmation → Execute → Result" pipeline the brief asks for, expressed
  as `mode` check → `Initiator` check → `SecurityPolicyEnforcer.authorize`
  (deny/require-approval/allow) → grant check → audit record → delegate.
- **Default-deny confirmation with binding and timeout** — `ApprovalFlow`
  (`RiskTier`: `READ_ONLY`/`REVERSIBLE`/`DESTRUCTIVE`/`IRREVERSIBLE`,
  `ApprovalRequest`/`ApprovalResponse`, `RiskApprovalPolicy`) already
  distinguishes `Denied` from `TimedOut` from `Unavailable` so a caller
  can default-deny on each correctly, with per-tier default timeouts.
  `ApprovalRequest.requestId` exists for binding a decision to one
  specific request. The model never approves its own request — approval
  always routes through `ApprovalProvider`/`approvalPrompt`, a caller-
  supplied implementation, never the planner.
- **Registry-only execution, typed tool metadata** — `ToolRegistry` +
  `ToolSpec` (`requiredPermissions`, `requiresRoot`, `securityLevel`,
  `requiresConfirmation`, `allowedModes`, `grantCapability`,
  `requiredInitiator`, `permissionCategory`). Only a registered `Tool` can
  run; `ObjectiveEngine`'s planner can only select from
  `registry.list(mode, Initiator.AI)`.
- **One-time grants** — `GrantStore`/`GrantCheck` (`Live`/`Denied`),
  consumed only after the delegate call actually succeeds, never merely
  once every other gate passes — a failed attempt never burns a
  single-use grant.
- **Fail-closed audit trail** — `AuditLog`/`InMemoryAuditLog`: a
  sensitive/root-level invocation that can't be recorded is denied rather
  than run unaudited (bounded capacity, refuses new entries at capacity
  rather than silently evicting old ones — an audit trail that drops
  entries could hide the exact action it exists to prove happened).
  `AuditEventType` already includes `SECRET_ACCESSED`/`SECRET_REVOKED`
  alongside the access/grant/approval events.
  *Updated 2026-10-08p:* `:app` now wires a `JsonFileAuditLog` (app-private `filesDir/audit/audit.jsonl`)
  into its `SecureToolExecutor` and the Plan runner's per-run executors, and shows it read-only in a Logs
  screen. Append-only by design, so the app offers no clear button; at the default 10,000-event capacity
  it fails closed (sensitive actions refused). Not run on a device.
- **Least-privilege execution modeling** — `Initiator`
  (`AI`/`DEVICE_OWNER`/`REMOTE`, a *policy* boundary, not cryptographic —
  see its own doc comment), `PermissionCategory` +
  `ROOT_EQUIVALENT_CATEGORIES` (root-equivalent categories additionally
  require `rootEnabled && rootAvailable()`, fail-closed), `RiskTier`,
  `EscalationTier` (lowest-to-highest privilege ordering, with the
  brief's own caveats about `TERMUX`/`SHIZUKU` not being privilege tiers
  themselves preserved in the type's own doc comment).
- **Live, re-verifiable capability state** — `CapabilityRegistry`/
  `CapabilityMetadata`/`CapabilityState` (11 states, including
  `REQUIRES_PERMISSION`/`REQUIRES_ROOT`/`REQUIRES_CONFIGURATION`) —
  capabilities are not detected once and cached forever.
- **No shell-string construction from model output** —
  `core-shell.ShellCommand`/`ShellSecurityPolicy`/`ShellTool`/
  `ProcessBuilderShellExecutor` already model command execution as a
  fixed executable + argument list, not string concatenation; review
  `ShellSecurityPolicy` when extending it rather than adding a second,
  competing execution path.
- **Fail-closed target abstraction** — `ExecutionTarget`
  (`isHealthy`/`execute`, `PrivilegeLevel`, `ExecutionResult.verified`
  honestly `false` everywhere today — no target re-queries state to
  confirm an exit code reflects reality yet; that's real follow-up work,
  not fabricated).

## Not yet applicable — gated on the Android `:app` module (PLANNED)

The brief's storage, networking, and secrets requirements below assume
Android-specific APIs (`Context.filesDir`, Storage Access Framework,
Android Keystore, Network Security Configuration, `TextToSpeech`-adjacent
manifest/permission handling) that only exist once an Android SDK build
target exists. Per `CLAUDE.md`, that is Consumer Roadmap **Phase 0**
(Android App Shell), status NOT STARTED, and this JVM-only environment
cannot build or verify Android code today. These requirements are real
and should be honored **when Phase 0+ lands**, not retrofitted onto the
JVM-only core modules now:

### Storage boundaries
- Default file tools to `filesDir`/`cacheDir`/`noBackupFilesDir` or another
  app-private directory the tool explicitly selects.
- Canonicalize every path; reject traversal/symlink escapes; require the
  resolved path stay under an approved root.
- Never expose databases, SharedPreferences, Keystore material, APKs, or
  native libraries through a tool unless explicitly allowlisted.
- User-selected external documents only via SAF (`ACTION_OPEN_DOCUMENT`/
  `ACTION_CREATE_DOCUMENT`/`ACTION_OPEN_DOCUMENT_TREE`); persist URI
  permissions only after explicit user selection, for the minimum
  required mode, released when no longer needed; validate scheme/
  authority/MIME/flags before every operation — never convert an
  arbitrary URI into a raw filesystem path.
- Temporary exports live in app-private cache, deleted after use.
- **`:app` backup — IMPLEMENTED 2026-10-15.** `android:allowBackup="false"`, `android:fullBackupContent="false"`
  (Android 9–11) and `res/xml/data_extraction_rules.xml` (Android 12+) exclude every domain from cloud backup
  and device-to-device transfer, so chats, the memory graph, notes, clipboards, the audit log and imported
  models are never copied off the device by the platform. The cost: moving to a new phone starts empty until
  an export feature exists (Keystore-bound secrets could not be restored anyway). `ManifestPolicyTest` pins
  all three. Before this, the merged manifest of the debug APK carried `allowBackup=true` with no rules.

### Networking
- HTTPS by default for the public internet. Network Security Configuration
  trusts only the system CA store — no permissive trust managers/hostname
  verifiers. OS-level cleartext is permitted so a user-entered LAN n8n
  URL (`http://192.168.x.x`) can be reached (Android cannot express RFC1918
  as a domain-config CIDR). `core-n8n.N8nServerUrl` still refuses HTTP
  except to LAN / loopback / `.local`, and blocks cloud-metadata addresses.
- `INTERNET` permission only when required.
- Certificate/hostname validation, bounded timeouts, cancellation
  propagation, response-size limits, no main-thread networking.
- Per-tool allowlisted hosts/schemes/ports/methods/redirect behavior — no
  arbitrary destinations, loopback/local-network probing, or metadata
  endpoint access.
- Retry only safe/idempotent failures, bounded, with backoff; never retry
  auth or confirmation failures.
- **`:app` network security config — UPDATED 2026-10-31 for LAN n8n.** `res/xml/network_security_config.xml` sets
  `cleartextTrafficPermitted="true"` (OS layer only; the app still refuses HTTP except LAN) and trusts only the
  system certificate store; `ManifestPolicyTest` fails if the system-CA rule changes or a `domain-config`
  exception is added without review. Not covered: certificate pinning
  and mutual TLS (only `JdkHttpTransport` has them, and it cannot run on Android), response-size limits
  (`HttpUrlConnectionTransport` reads a whole body into memory), and cancellation of an in-flight request
  when a screen is left (it ends at the read timeout).
- **Known malware and AdGuard Home — IMPLEMENTED 2026-12-30 (owner's go).** On a tap, `AppFingerprints` hashes the
  main APK of each app the owner installed and `MalwareBazaarClient` sends only that SHA-256 to
  `https://mb-api.abuse.ch/api/v1/` with the owner's abuse.ch Auth-Key, one request at a time, stopping at the first
  key or limit error. `AdGuardHomeClient` sends GET `/control/status` and `/control/stats` with HTTP Basic auth to the
  address the owner saved; plain http is allowed only to a private, link-local, loopback, 100.64/10 or unique-local
  address, checked again (name resolved) before every request. Keys and the AdGuard login live in the encrypted vault;
  the input fields don't use saveable state. `ManifestPolicyTest` pins the single public host, no redirects and
  GET-only to AdGuard.
- **Share-menu "Check this" — IMPLEMENTED 2026-12-30 (owner's go).** `CheckThisActivity` is an exported `SEND` target
  for `text/plain`, APKs, PDFs and `image/*` only; it reads one content URI with a read-only grant, refuses pipes and
  files over 32 MB, and keeps the bytes in memory only while open (`FLAG_SECURE`). With the owner's VirusTotal key
  (encrypted vault, id `phone_security.virustotal_api_key`) it sends a SHA-256 or the link to
  `https://www.virustotal.com/api/v3/` only, no redirects. A whole file goes out only from `uploadOrScan()` on the
  Upload tap, under a generic file name. `ManifestPolicyTest` pins the filters, the single host and the single upload
  call site.
- **Package visibility — IMPLEMENTED 2026-10-15, CHANGED 2026-12-30.** Fleet and Shizuku checks ask Android about
  named packages (`<queries><package …>`); `ManifestPolicyTest` keeps that list in step with `FleetCatalog` plus the
  Shizuku/Sui manager packages (`moe.shizuku.privileged.api`, `rikka.sui`). The owner chose `QUERY_ALL_PACKAGES` on
  2026-12-30 for the Phone security risky-apps check only: `ManifestPolicyTest` fails if any file other than
  `AndroidRiskyApps.kt` calls the list-everything APIs, or if that reader gains a network, launch or change call. The
  app list stays on the phone.

### Secrets
- Provider credentials in Android Keystore-backed encrypted storage
  (`KeystoreSecretsVault`, already named as Phase 1 work in `CLAUDE.md`'s
  Consumer Roadmap — this is the same requirement, not a new one).
  `core-config.SecretsVault`/`VaultBackedConfigSource` already exist as
  the JVM-side interface (CAP-013); the Keystore-backed implementation is
  the Android-specific piece still to build.
- Never in prompts, tool arguments, logs, or error messages.
- **Update 2026-10-15 (the paragraph above is older):** the Keystore-backed vault exists
  (`app/security/AndroidSecretsVault.kt`, AES-256-GCM key in the AndroidKeyStore, wired in `AppModule`) and
  its read path (`inspect`) ran on an API 28 emulator. Saving and decrypting a real key has still never run on
  a device. Typed API keys are deliberately kept out of saved instance state (`SettingsScreen.ApiKeyRow`);
  the new `rememberDraft` helper is for non-secret text only. Private clips copied to the system clipboard are
  now flagged `EXTRA_IS_SENSITIVE` (Android 13+ hides them from the on-screen preview); that does not stop another
  app in the foreground from reading the clipboard.

- **Update 2026-10-18 — key protection level and secret access.** The vault's key is created in the
  AndroidKeyStore, trying StrongBox first and falling through to the platform default (a trusted
  execution environment where the device has one, otherwise a software-backed keystore key).
  `EncryptedSecretsVault.protectionLevel()` reports which one the existing key actually is
  (`KeyProtectionLevel`: `STRONGBOX`, `TRUSTED_ENVIRONMENT`, `SOFTWARE`, `UNKNOWN`).
  **Hardware-backed strength depends on the device**: emulators and some phones end up `SOFTWARE`, and
  `UNKNOWN` must be read as "not shown to be hardware-backed". Fallback behaviour, stated plainly: there
  is no fallback to a key in app memory, app files or plaintext. If the keystore is unusable, `putSecret`
  throws `SecretStorageException` and `getSecret` returns `null` / `inspect` says `Unrecoverable`, so the
  user re-enters the key. An existing key is never regenerated to upgrade its level (that would orphan the
  stored records). `useSecret(id) { bytes -> }` gives the value as a byte array that is zeroed afterwards
  and never becomes a `String` inside the vault; callers that copy it into a `String` lose that benefit,
  and `getSecret` still returns an ordinary `String`. A Keystore `ProviderException` (broken or wiped
  keystore) is now treated like a lost key instead of escaping as a crash. Release-signing keys are out of
  scope and stay in CI secrets. Not run on a device; the `KeyInfo` read is unverified on real hardware.

### Logging
- Structured events (request id, tool name, outcome, duration, coarse
  error category) — never secrets, auth headers, cookies, full file
  contents, URI grants, or raw prompts containing credentials. Redact
  paths/query params/payloads/identifiers. Disable verbose logs in
  release builds.

### UI confirmation surface
- Every dangerous-operation confirmation must show the exact tool,
  target, scope, data destination, and arguments — never a generic
  "Allow" with hidden detail — and must not treat prior conversational
  consent as approval for a materially different later request. This is
  the UI layer on top of `ApprovalFlow`'s already-real `ApprovalRequest`/
  `ApprovalResponse` types. `:app`'s `ComposeApprovalPrompt` dialog is the
  surface (2026-10-09g: now per-request, cancellable and serialized).
- **Voice approvals (2026-10-09g).** Optional, OFF by default. When on, the
  request is read aloud and the user may say "deny"; **voice can never
  approve in this build** — `VoiceApprovalPrompt` classifies every request
  `RiskTier.DESTRUCTIVE`, outside `VoiceApprovalProvider.VOICE_APPROVABLE`
  (owner decision). Fail closed on deny/timeout/unavailable/error; voice
  decisions are audited before they are returned. With the setting off the
  gate is unchanged. Known limits: no speaker verification; the voice path
  adds a 120 s timeout the screen-only path does not have; not exercised
  with a real microphone.

- **Optional local Voice ID (speaker verification, 2026-12-26).** Off by default. When turned on, voice-command transcripts from `VoiceController` (mic button, voice assistant, hands-free wake-word commands) are passed on only if locally captured audio matches the voiceprint enrolled on this phone. Features are computed locally in pure Kotlin (log-mel / MFCC statistics plus pitch); no audio leaves the phone, and only the compact profile is stored. It fails closed when on: no enrolled voiceprint, a damaged profile, missing, short, corrupt or silent audio, a score below the threshold, or an internal error all block the command and show the reason. Decisions are audited with the reason and rounded score only. Restoring settings turns it off. Limits: a lightweight voiceprint, not a cryptographic or anti-spoofing / replay-proof biometric (a recording of the enrolled voice can pass); it depends on the speech recognizer sharing audio buffers, otherwise commands are blocked while it is on; no enrollment screen yet; voice approvals are not gated (they remain deny-only); JVM-tested with synthetic waveforms only, not tested on a real phone. Details: `docs/VOICE_PHASE_SCOPE.md` §8.
- **Shizuku / Sui (CAP-018 first slice, 2026-10-19e).** Privileged ADB-shell
  ops (`run_shizuku_command`, `shizuku_read_device_state`, `shizuku_read_package_info`, `shizuku_read_crash_lines`, `shizuku_install_apk`, `shizuku_pm_grant`, `shizuku_grant_runtime_permission`, `shizuku_revoke_runtime_permission`)
  never auto-run. They are `SENSITIVE` / `DEVICE_CONTROL`, always go through
  `SecureToolExecutor` → `ApprovalPrompt`, and their names contain `shizuku`
  so `ActionRiskClassifier` hard-gates them. YOLO may waive Shizuku the same
  way it may waive shell/root/Termux; it still cannot skip Kali / Metasploit /
  SET / Pentest-Swarm authorization (the phrase "I confirm these targets are
  authorized" and per-step ACTIVE/EXPLOIT prompts). Command stdout/stderr is
  never logged. Missing or not-running Shizuku degrades to unprivileged use;
  it does not crash or bypass confirmation. Not run against live Shizuku/Sui.
- **Remote Control skeleton (2026-10-20, frozen top-level envelope 2026-10-20g).**
  SMS (VictorSMS) and voice triggers share one mapping pipeline. VictorSMS
  is a `remote.command` EXTERNAL_NODE target ([planned/pending-merge])
  whose inbound op is `sms.remote_command.forward`. KYC-AuditLab companion
  (`com.identityshield.companion`) is a `remote.command` EXTERNAL_NODE
  target ([provisional/pending-stable-cert]): active debug cert documented
  from a per-machine default debug.keystore and **not enforced**
  (fail-open); pending permanent `22:4F:…` from KYC PR #29 (unmerged)
  recorded, not enforced; `remote.command` OFF-by-default; all PII ops
  `remoteAllowed:false` and never remote-allowed from the controller. An inbound
  command is an **untrusted request**: VictorSMS whitelist + code word is
  delivery, not authorization. DCA owns only the commandId→action mapping.
  Debug cert is documented, not enforced (fail-open). The controller re-applies pairing →
  external-control (OFF default) → top-level envelope replay → policy.
  Envelope anti-replay fields are top-level `nonce` / `timestampMs` /
  `ttlMs` (a nested `auth` object is superseded). Source identity is package+cert (`sendingUid`);
  `trigger.sourceNumber` / `matchedKeyword` / a forged `destructive:false`
  cannot authorize. Replay is a seen-nonce cache (`replay_detected` /
  `expired`). Tool names contain `remote`, so they are never-auto-approve
  like shell/shizuku/root. YOLO may waive **non-destructive** remote
  commands (including VictorSpoof registry entries) the same way it waives
  shell; it must **not** waive WIPE / POWER_OFF / LOCK / flash / bootloader
  (`remote_wipe` / `remote_power_off` / `remote_lock` /
  `remote_destructive`) and must not waive Kali/pentest ACTIVE/EXPLOIT
  gates or the phrase "I confirm these targets are authorized" (those
  pentest tokens are unchanged). A remote trigger never auto-approves and
  never auto-sends. Live wipe, power-off, lock, and RustDesk are not
  implemented — the executor is a stub after `ApprovalPrompt`. Spec:
  `docs/specs/REMOTE_CONTROL.md`.

## Design note: per-tool `validate()` vs. externalized policy

The brief's example `Tool` interface splits `execute` from a separate
`suspend fun validate(...): ValidationResult`. This repo's actual `Tool`
interface (`core-agent/Tool.kt`) has only `execute` — validation
(mode/initiator/policy/grant checks) lives externally in
`SecureToolExecutor`, not per-tool. Both are legitimate designs; this is
flagged as a real difference to resolve deliberately (e.g., should a tool
also validate its own `input: Map<String, String>` shape before
`execute`, on top of `SecureToolExecutor`'s policy-level checks?) rather
than silently adopting one over the other. Not resolved by this
document.

## Verification checklist (run when the relevant module exists)

- [ ] Tool allowlisting / registry integrity — **covered today** by
      `ToolRegistry` + `SecureToolExecutor`.
- [ ] Canonical path validation, symlink escape rejection — **not yet
      implemented**; no filesystem tool exists yet in `core-tools-android`
      beyond stubs.
- [ ] SAF URI scheme/authority/grant/boundary validation — **not yet
      implemented**; no Android SDK to build against.
- [ ] Dangerous-operation confirmation, approval expiry, request binding,
      denial/cancellation — **covered today** by `ApprovalFlow` at the
      JVM layer; on-screen dialog exists in `:app` (builds; never run on a
      device); optional voice-deny added 2026-10-09g (see above).
- [ ] API-key/secret handling via Keystore, prompt exclusion, redacted
      transport — **partially covered** (`SecretsVault` interface exists;
      Keystore-backed implementation is Phase 1 work).
- [ ] Network host/scheme/method/timeout/redirect/response-size/retry
      restrictions — **not yet implemented**; no network tool exists yet.
- [ ] Tool sandbox restrictions and resource limits — **partially
      covered** by `ExecutionTarget`'s typed contract; no sandboxed
      subprocess implementation exists yet beyond `core-shell`'s
      fixed-executable model.
- [x] `:app` backup exclusion, LAN-only HTTP (n8n) and package-visibility policy
      pinned by a JVM test — **covered 2026-10-15** (`ManifestPolicyTest`).
- [x] `:app` unit tests and ktlint run in CI — **covered 2026-10-15**
      (`.github/workflows/android-checks.yml`; before that no workflow ran them).
      Android Lint is not gated: it needs the native build for every module.

## Notes Studio LAN viewer and System Toolbox (2026-10-31)
See `docs/NOTES_STUDIO_SYSTEM_TOOLBOX.md`. The LAN viewer is off by default, needs a password, is LAN-only and read-only. Toolbox actions that change anything need a confirmation that shows the exact command. The AI toolbox gate is off by default and asks on every call.

## Model tool calls in Chat (2026-11-11c)

How a model's tool call reaches a tool from AI Chat, on a cloud provider, a PC-hosted model or an on-device model. One
path for all three (`core-llm-factory` `ChatSession.turn`); only the provider differs.

- **Nothing is offered by default.** Plain Chat offers no tools. A helper bot offers only its allow-list
  (`HelperBotTools.offeredTools`). A PC-hosted model is offered them only when the server reported tool support or
  the owner switched them on for that server; an on-device model only when the runtime can hold the reply to the
  tool-call grammar and the model's own chat template defines tool calls.
- **A call is validated before anything runs.** Arguments must be a JSON object under a strict check
  (`ToolArgumentCodec.parseStrictObject`; a lenient parser accepts `{"a": bare}`); one malformed call rejects the
  whole response, including its well-formed calls. Duplicate call ids, more than 8 calls in a response, and more
  than 4 rounds in a turn are refused. On-device output is checked again in Kotlin (`LocalToolProtocol.parse`)
  whether or not the grammar was applied.
- **Three independent gates per call**, in order: `ChatSession` answers a call to a tool that was not offered in
  this request with an error, without calling the runner; the bot's `ScopedToolRunner` refuses a tool not on its
  list; `SecureToolExecutor` applies mode, initiator (`Initiator.AI`), policy, the approval prompt (shown the exact
  input) and the audit log. A refusal at any gate is returned to the model as that call's result; it is not retried.
- **No automatic repeat.** `ChatSession` retries no request on the PC path, re-sends no turn on any path, and stops
  between two actions when asked. A turn that fails or is stopped after an action ran saves nothing and names the
  actions that ran, with the warning that sending the message again may repeat them
  (`ChatSession.TOOLS_RAN_NOTE`; `FriendlyErrors` keeps it through rewording).
- **Tool results are untrusted text.** They are passed back to the model as `tool` messages and are not written to
  the saved conversation.
- **Not changed here:** the MCP revocation rule (2026-11-10d), `externalControlEnabled`, risk tiers and
  auto-approval policy. Pilot/Forge (`ObjectiveEngine`) does not use this path.

## Inference policy and PC tool calls (2026-11-12)

Full description: `docs/INFERENCE_POLICY.md`. Security-relevant rules, each covered by a JVM test that asserts on what a
recording transport actually sent:

- **The policy is checked before any request, at the point of dispatch.** `ChatSession.send` (cloud) refuses before the
  key is read or a provider is built; web search is refused before the search client is called; `sendRouted`,
  `rememberConversation` and `PolicyInference` only ever build providers for places the policy allows. A place the
  policy does not allow is not contacted at all, including for reachability.
- **Fail closed on unknown state.** A policy file that cannot be read or names an unknown policy is "This device only".
  Cloud fallback needs a separate confirmation flag; the policy value alone never enables it.
- **Recipient is decided by evidence, not by address.** A PC model is treated as local only when the server
  establishes it. Cloud-backed and unestablished models are cloud recipients. A model saved as cloud-backed stays
  refused even if the server later reports nothing about it.
- **Tool calls on PC models use the existing gate unchanged**: `ScopedToolRunner` → `SecureToolExecutor` → approval →
  audit. Tool-call arguments from the model are untrusted; a call that is not a well-formed JSON object is not run.
- **No double execution.** A completed call is never re-run by a fallback place or by re-sending the same message
  after a failure (in-memory, per conversation and message).

Not changed: `externalControlEnabled`, `allowUiActions`, cert gating, the cleartext rule for PC addresses, MCP gating.

## Explicit shared-text preview

The Android share target accepts only one explicit `ACTION_SEND` of bounded
`text/plain`. Treat the caller and the offered text as untrusted. The Activity
never opens a URI or stream, follows a link, forwards an embedded intent,
writes the offered text, or hands it to a model, tool, or agent. It clears
the preview when leaving and sets `FLAG_SECURE` for the display. The text is
hidden until the owner taps **Reveal text on this phone**. A replacement intent has to be
revealed separately. A mirrored clip must advertise only `text/plain` and carry
the same single plain string; the framework can add a read grant flag even for
text with no URI, and this activity never uses that flag.

`:share_preview` is a separate lifecycle process, not a separate Android UID
or permission sandbox. Application startup there skips the ordinary listeners,
check-ins, and agent runtime. The manifest inventory pins the exact exported
Activity, filter, no-history settings, and absence of other components in that
process. New formats or local inference need their own explicit review step
and must not use this share intent as authorization to perform work.

The share action contract defines three fixed text tasks and a bounded, tools-free
single-message request. It does not connect to a model. Keep the preview disabled
until a protected on-device route can re-check consent for the exact offer,
action, and model with no network, history, or agent fallback.

The same isolated review Activity accepts one explicitly shared PNG or JPEG.
It rejects broad MIME types, mismatched ClipData/EXTRA_STREAM, embedded intents,
and write, prefix, or persistable grant flags. The sender's temporary read grant
is checked again after the owner taps **Reveal image on this phone**. The app
does not retain the URI grant or forward/save the image. It asks for the exact
MIME, accepts a regular file descriptor only, and checks both the byte and
decoded bitmap limits on the same private snapshot. Close, replacement, leaving
the screen, or the five-second deadline discards results; no provider call runs
on the UI thread. A stalled provider can occupy the single worker until it
returns. The preview neither captures a screen nor starts a model.

### Android cross-app preview acceptance (not yet run)

The Intent shape and bitmap decoder instrumentation checks do not prove the
lifetime of a URI grant across apps. On a disposable emulator, add a CI-only
sender and instrumentation driver installed independently of DroidCommand,
with a different package and UID (assert both UIDs in the test). Its
non-exported, grant-enabled provider serves only a tiny generated PNG via a
regular file descriptor. Keep the driver and provider in the same test process
with a per-case open counter and a bounded release gate. Do not add provider
components, test hooks, broader permissions, or dependencies to the shipping app.

Use the actual Android `ACTION_SEND` path with one matching stream and clip URI,
an exact `image/png` type, and only the temporary read flag. Drive the foreground
review screen with UI Automator, and assert outcomes using visible semantics and
the sender's open counter. A metadata query, if any, is not a payload read.
Use distinct URI paths across cases. Never seed permissions via shell or
`grantUriPermission`, and use no real files, models, accounts, or network.

| Case | Required observations |
| --- | --- |
| Valid grant | Review is visible, image is hidden, and typed/ordinary opens are zero before Reveal; after the tap the sender sees one typed open and the image appears. |
| No read flag | Opening the preview must not dispatch a provider payload read or display the image, even if Reveal is offered. |
| Grant revoked | Revoke the sender-owned URI after review is visible, before tapping Reveal, and keep the same Activity foreground. No new provider open; no image; unavailable state shown. Repeat with a revoke while the single provider open is held, then return the descriptor: no image from that worker. |
| Close while reading | Hold the provider open, tap Close, wait for the Activity to leave, then release the descriptor and confirm the worker returns. Verify no late preview appears and reopen with a different URI: no bitmap or text from the first offer can populate it. |

Assert timeout and case completion explicitly; release all waits in cleanup.
Restore the emulator to a clean state after each run. Record exact app and
fixture builds, API, instrumentation outcomes, and redacted counters. A passing
same-UID test or a screenshot alone cannot substitute for this cross-UID test.

## Planned: inactivity wipe and remote wipe

Not built. The plan, the Android rules it depends on and what each tier (none, Shizuku, root) can and cannot do are in [DEVICE_WIPE_PLAN.md](DEVICE_WIPE_PLAN.md).

# AGENTS.md — droidcommand-AI

One living guide for every coding agent (Codex, ChatGPT, Claude, Cursor, Grok Bot and others) working in this repo.
It is the only agent-collaboration file in this repo. Read it before starting, and update it when you finish:
keep "Roadmap / Status" current and add a dated entry to "Changelog" every time a feature ships or a PR merges.

## How we work here

- Attribute ALL work strictly to Victorious / Victorious93. Never put a personal name anywhere: no file, README, commit, author/committer, PR, issue, release note or public artifact. Git author and committer: `Victorious <Victorious93@users.noreply.github.com>`.
- Dark neon theme only: background `#0B0F1A`, cyan `#00E5FF`, magenta `#FF2BD6`. No white or light backgrounds.
- English only. Use plain, simple words.
- Fleet apps are standalone. Cross-app integrations are optional add-ons, never hard dependencies.
- Work on a branch and open a pull request. Merge PRs when CI is green: squash-merge only when every check is green and the PR is mergeable, not a draft, and has no conflicts. Docs-only PRs in repos with no CI checks may merge.
- On every change (feature added, new code, or PR merged): update this repo's README to mirror it, and record the change for the Fleet Guide app (the offline fleet handbook). Also update "Roadmap / Status" and "Changelog" in this file.
- Never commit secrets (tokens, keys, keystores, passwords).
- Label claims [Certain], [Likely], or [Guessing]. Never claim a build, test, or device result you did not actually run. Report implemented, built, tested, and device-verified separately.
- Do not break existing features or overwrite another agent's work. Review recent commits, branches, and open PRs before planning or editing.

## Claude

Take tightly-scoped, fully-specified coding tasks:
- Bug fixes with a reproduction and a clear acceptance test
- Refactors that preserve behavior
- Writing or expanding unit and integration tests
- Type safety, null-safety, lint/ktlint cleanup
- Implementing UI from a given spec (dark neon: #0B0F1A / #00E5FF / #FF2BD6)
- Code review of open PRs (correctness, regressions, input safety)
- Documentation: README sections, inline docs, docs/ pages

Context: this is a Victorious93 repo, the owner's own project, authorized work.

## ChatGPT

Take broader scaffolding, integration, roadmap, research, and experimental/tooling work:
- Scaffolding new features/modules and wiring them together
- Cross-repo / cross-app integration (optional add-ons only)
- Research and proposals (libraries, approaches), then implementation
- Experimental features, tooling, scripts, build/CI pipelines
- Roadmap planning, and turning roadmap items into working first drafts for Claude to harden and test

Context: this is a Victorious93 repo, the owner's own project, authorized work.

Routing note: route work by fit and give every agent honest, full context. Never instruct any agent to deceive, hide, or evade safety.

Handoff: when a ChatGPT draft needs hardening, tests, or review, add it as a Claude task under "Roadmap / Status" and note it in "Changelog".

## Roadmap / Status

- Dock mode (2027-01-01, `docs/DOCK_MODE.md`): implemented, not device-verified. Check on a phone: panel off and on (Android 15+ and older), reading and tapping while dark, power button pause, USB report, stay-awake restore, and `pyra-phone` from the Pi.

- [Certain] Victor Assistant Memory Vault has four owner-edited topics and one-question local use. Follow [the personal AI plan](docs/VICTOR_ASSISTANT.md) for the approved next milestones. Verify model changes, deletion, locked-device handling and isolation from Chat policy on hardware.

- Victor Assistant offers four confirmed music controls for a verified VictorLaunch queue. Check paired APKs, disabled add-on and missing queue on a phone.

- Victor Assistant supports foreground dictation, optional installed wake word, spoken replay and three turns of context with local or configured Chat policy routing. Check audio, Voice ID and PC/cloud routing on hardware.


- Victor Assistant opens a floating local question panel from Android Assist, with full Chat available separately. Verify chooser visibility, cold and warm gestures, and switching back on stock Android and Infinity X. Keep VictorLaunch optional.
- [Certain] Teach Mode progress handoff implemented. Verify first launch, locked state, missing app and manual export on a phone.

- Night School can start or cancel a confirmed synthetic CPU demo on an explicitly enabled VictorLinux PC. Physical phone verification remains open.

- Night School supports paired synthetic status and offline adapter reports. Physical pairing, start and cancel remain pending.

- Training Center memory preview implemented. Verify the shorter context estimate and missing cache warning on two phones. Context changes remain manual.

### Open tasks (from the previous AGENTS.md)

- 2026-12-28 — Owner approved 50-product competitive review follow-through. Use `docs/RIVAL_FEATURE_PLAN.md` grouped priorities and existing Pilot/Training Center/Fleet milestones. Release and physical acceptance first; do not duplicate VictorBots or VictorLinux ownership.

Concrete work an agent can pick up. Re-check the default branch, open pull requests, and these sources before starting, because another agent may already be on the item.

- Phone security page, later phases (owner approved the plan 2026-12-30; each phase waits on the owner's go; any new permission or data leaving the phone is asked first): 3 risky apps (built 2026-12-30 with QUERY_ALL_PACKAGES, the owner's pick); 4 share-menu "Check this" (built 2026-12-30); 5 known-bad app fingerprints and AdGuard Home blocked domains (built 2026-12-30); 6 firewall with root through victorRoot (built 2026-12-30, in victorRoot); 7 firewall without root through Shizuku switches, only after an on-phone test; 8 deep checks with root (built 2026-12-30, in victorRoot); 9 Island controls through VictorLaunch plus a per-Island firewall VPN. Buttons that open the matching Android Settings screen (the earlier phase 4) ride along with each phase. ClamAV for the PC belongs to VictorLinux.
- No open issue is filed. Read `README.md` and the open pull requests, then pick the next unfinished item recorded there and name it in your pull request.

### Still open (from the former Claude guide)

- The `CAP-###` reconciliation is done (see above) — don't re-run it from
  scratch. It originally found none of P0's seven items VERIFIED IMPLEMENTED
  and recommended CAP-001 (Context Manager) as the next step — **that
  recommendation is now stale and has been fully acted on.** Per
  `docs/AUDIT_2026-09-05.md`'s own addenda trail (read the bottom of that
  file, not this bullet, for the current picture — this note is a pointer,
  not a substitute): **P0 (CAP-001 through CAP-007) and P1 (CAP-008 through
  CAP-014) are both now fully IMPLEMENTED, each at an honestly-scoped first-
  slice level** (`ContextManager`/`ContextSnapshot`, `TokenBudgetManager`,
  local-first provider ordering, `AiProviderSelector`, Persona/Conversation
  Import/Knowledge Graph, the Capability Manager/Policy Engine/Execution
  Router/Target stack, Secrets Vault, Approval Flow — every one scoped via
  Plan Mode before implementing, per that precedent, not speculatively).
  Every one of those first slices names its own real, honestly-stated gaps
  (e.g. no LLM-based task-complexity classifier, no latency/resource-aware
  provider selection) — read the specific addendum entry for the item you're
  touching before assuming it's either complete or untouched. One concrete,
  device-free follow-up is now fully closed: config-driven multi-provider
  construction (`core-config.MultiLlmConfigLoader` closed the config-loading
  half; `core-llm-factory.LlmProviderFactory`, 2026-09-12, closed the
  provider-construction half, in a new 17th module — not built into an
  existing one, per that addendum's own dependency-shape reasoning).
  `LlmProviderFactory.createSelector`/`createModelRouter`/`createPlanner`
  (same-day follow-ups, 2026-09-12) now compose that all the way into a
  real `Planner` — the exact type `core-agent`'s `ObjectiveEngine`/
  `DroidCommandSession.runForgeObjective` take as a parameter — from a
  `ConfigSource`, proven end to end against a real `DroidCommandSession`
  in `LlmProviderFactoryPlannerIntegrationTest` (`core-agent` itself was
  correctly left unchanged: `Planner` was already the seam). **That
  remaining entrypoint gap is now closed too, device-free half only:**
  the new `cli` module (2026-09-12) calls `createPlanner` from real
  `EnvConfigSource`/`JdkHttpTransport` instances and dispatches Pilot
  instructions/Forge objectives against a real `DroidCommandSession` —
  see `docs/ARCHITECTURE.md`'s `cli` row and this same-day audit addendum
  for the full record. **That one deliberately-scoped-out follow-up is now
  also closed:** `core-agent.ToolRunner` (a later 2026-09-12 addendum) let
  `DroidCommandSession`/`ObjectiveEngine` accept `core-security.SecureToolExecutor`
  in place of the plain `ToolExecutor`, and a same-day follow-up wired `cli`
  to build a real `SecureToolExecutor` and register `ShellTool`/`RootTool`/
  `BuildTool` behind it, each denied-by-default until explicitly configured
  or approved — see those two addenda for the full record. The Android
  `:app` module itself remains PLANNED, unchanged, still gated on an
  Android SDK/UI this environment does not have.
  Beyond that, everything remaining is **P2–P7** — universal Android/root/
  Shizuku/Termux execution, WireGuard/Headscale remote control, Docker,
  VNC/X11, Proxmox, and the future provider ecosystem — all correctly gated
  behind real device/root/Shizuku/Termux/Docker/Proxmox/VNC/X11/WireGuard/
  Headscale/SSH environments and a UI (`app` module) this JVM-only
  environment does not have.
- **Magisk support** (2026-09-10, out of band from the CAP-001 recommendation
  above, by explicit owner request) is done for what this JVM-only
  environment can actually build and verify: `core-root.RootProvider`
  (generic abstraction, extends `RootExecutor`) + `MagiskProvider` (real
  detection/execution) + `NullRootProvider`, wired into the existing
  `SecureToolExecutor`/`SecurityPolicyEnforcer`/`GrantStore`/`AuditLog`
  stack unchanged. See `docs/AUDIT_2026-09-05.md`'s "Magisk support" addendum
  for the full record. Real on-device Magisk/root behavior (the
  JVM-runs-*on*-the-device topology `MagiskProvider` itself assumes) remains
  `IMPLEMENTED — NOT RUNTIME VERIFIED` — that would need a JDK/Termux
  installed on a real phone, which no session has done. The *other* real
  topology — a PC driving a rooted phone over USB/`adb` — **is** now
  `IMPLEMENTED — RUNTIME VERIFIED`, via `core-root.AdbRootExecutor`
  (2026-09-12); see the note above and `docs/AUDIT_2026-09-05.md`'s
  "AdbRootExecutor" addendum. Magisk module management,
  `ExecutionRouter`/`CapabilityManager` integration, and Terminal/UI display
  were deliberately not built since none of those exist yet in this
  repository — don't mistake their absence for an oversight.

Keep this section current: check off or remove items when they ship, and add new ones as they come up.

## Changelog

- 2027-01-01 — Victorious added Dock mode (off by default): a computer on the USB cable runs ordinary phone steps with a separate dock key and no per-step tap, panel off and phone awake through Shizuku; the existing hand-back rules stay, with extra ones for dock mode. Core logic tests and ktlint pass on the JVM; Android code is compiled by CI only; not run on a phone. Fleet Guide handoff: Advanced → Built-in features → Dock mode → Copy dock key; power button or unplug takes the screen back.

- 2027-01-01 — Victorious added the encrypted Victor Assistant Memory Vault, local note review, storage and panel tests, Fleet Guide steps and the approved personal AI roadmap. Physical verification pending.

- 2026-12-31 — Added optional VictorLaunch Music buttons and local matching for typed or dictated music commands.

- 2026-12-31 — Added voice controls and bounded follow-ups to Victor Assistant. No microphone start on launch or automatic prompt submission.

- 2026-12-31 — Added the Victor Assistant panel, local GGUF replies, Chat shortcut and emulator dismissal check. Verify gestures and local replies on hardware.


- 2026-12-31 — Added the Victor Assistant entry to Chat and a Default apps shortcut under Voice. Device checks pending.
- 31 December 2026 · Victorious · Fleet Guide handoff — From Models → On this phone → Training Center, tap Open Teach Mode progress or choose the VoIP edition. An updated VictorSMS shows approved training and exam counts by profile. No messages, profile names or results are exchanged. If needed, finish VictorSMS setup first and reopen the screen.

- 2026-12-30 (USB debugging labels) — Pilot now hands back at Allow USB debugging, Always allow from this computer, Enable USB debugging and Turn on USB debugging instead of tapping them; the owner taps them. Fleet Guide: Pilot stops at these buttons. README: no change. 2 JVM tests in `BlockedButtonsTest` (29 pass), compiled and run standalone with kotlinc 2.0.21 (Gradle lib folder), JUnit 4 and a small `kotlin.test` shim; not through Gradle, not on a device.
- 2026-12-30 (reset and account labels) — Pilot now hands back at Reset all settings, Reset network settings, Reset app preferences, Reset device and Remove account instead of tapping them; the owner taps them. Fleet Guide: Pilot stops at these buttons. README: no change. 2 JVM tests in `BlockedButtonsTest`, compiled and run standalone with kotlinc 2.0.21; not through Gradle, not on a device.

- 2026-12-30 (sideload and protection labels) — Pilot now hands back at Allow from this source, Unlock bootloader, Disable Play Protect and Turn off Play Protect instead of tapping them; the owner taps them. Fleet Guide: Pilot stops at these buttons. README: no change. Standalone kotlinc run only, not Gradle, not on a device.

- 2026-12-30 — Night School can start or cancel a confirmed synthetic CPU demo on an explicitly enabled VictorLinux PC.

- 2026-12-29 — Victorious merged #612 and integrated the separate read-only status file viewer. Fleet Guide users can check a paired synthetic run or open a saved adapter summary. Neither action starts training.

Running dated log. Newest at top. Add an entry every time a feature ships, new code lands, or a PR merges.

- 2026-12-30 — Victorious: Phone security phase 8, root deep checks (owner picked "Root deep checks"). Built in victorRoot (Victorious93/victorroot PR #56: System Center → Run deep checks, one fixed read-only root script; parser shows only safe file names). DroidCommand's Phone security row is renamed **Firewall and deep checks** and points to both. Text only here; not run on a phone. Phase 7 (Shizuku firewall) still waits on the owner's on-phone Shizuku test; phase 9 (Island controls and per-Island VPN) waits on the owner's go.
- 2026-12-30 — Victorious: Phone security phase 6, root firewall (owner said "Start it"). victorRoot takes no requests from other apps (one exported launcher activity, and its rule "Never accept a command from the UI or an intent"), so the firewall itself is built in victorRoot (Victorious93/victorroot PR #55: Firewall tab, own `victorroot_fw` iptables/ip6tables chain, per-UID DROP, cleared on restart). DroidCommand only gains a **Firewall** row with **Open victorRoot**, an explicit launch of `com.victorious.victorroot.MainActivity` with no extras (`VictorRootLauncher`); no new permission or `<queries>` entry. Compiled by CI only; not run on a phone. Fleet Guide handoff: Phone security → Firewall → Open victorRoot → Firewall tab.
- 2026-12-30 — Victorious: Phone security phase 5, known malware and AdGuard Home (owner said "Start it"). **Known malware**: on a tap, `AndroidRiskyApps.userApps` (still the only file on the list-everything APIs) gives the owner's installed apps, `AppFingerprints` streams a SHA-256 of each main APK (split APKs are not hashed), and `MalwareBazaarClient` asks `get_info` with the owner's abuse.ch Auth-Key, 250 ms apart, stopping at the first key or limit error. **AdGuard Home**: `AdGuardHomeClient` reads `/control/status` and `/control/stats` (protection on or off, blocked of total, most-blocked domains) with the saved login; http only to home or VPN addresses, re-checked before each request. Logic in `core-security` `KnownBad` (`KnownBadTest` 5); `KnownBadSecretsTest` 4 (vault stubbed); both pass standalone with kotlinc 2.3.21, ktlint 1.0.1 clean; `ManifestPolicyTest` gains a single-host, no-redirect, GET-only check (CI only). Neither service was called live from the build machine [Guessing that MalwareBazaar's `query_status` values and AdGuard's `top_blocked_domains` shape match their docs]. Not run on a phone. Fleet Guide handoff: Advanced → Phone security → Known malware and AdGuard Home.
- 2026-12-30 — Victorious: Phone security phase 4, share-menu **Check this** (owner said "Start it"). New exported `CheckThisActivity` (SEND: text/plain; APK, PDF, image/*). On-phone checks in `core-security` `CheckThis`: link tricks (userinfo @, bare IP, punycode or non-ASCII letters, shorteners, http, non-web schemes, .apk links, long hosts), real file type from magic bytes vs the claimed name or type, PDF `/JavaScript` `/JS` `/OpenAction` `/Launch` `/EmbeddedFile` markers (hex-escaped names are not decoded), and archives or programs tucked after a PNG IEND or JPEG end marker. `VirusTotalClient` uses the owner's key from the vault, one fixed host, no redirects, 1 MiB reply cap; lookups send the SHA-256 or the link, upload or link scan only on the tap, upload named `shared.<ext>`. Key box on the Phone security page (not saveable state). Tests: `CheckThisTest` 10 and `VirusTotalKeyTest` 3 pass standalone (kotlinc 2.3.21, vault stubbed), ktlint 1.0.1 clean; `ManifestPolicyTest` gains the filter, single-host and single-upload-caller checks (CI only). VirusTotal itself was not reachable from the build machine, so no live call was made [Guessing that the v3 replies match the documented shape]. Not run on a phone. Fleet Guide handoff: share → Check this; key under Advanced → Phone security.
- 2026-12-30 — Victorious: Phone security page, phase 3, risky apps (owner picked the "see all apps" permission). New `QUERY_ALL_PACKAGES` for this check only; **Check apps** lists, on the phone only, apps installed outside the Play Store, apps allowed to install other apps, apps with accessibility, device admin, notification access (or "can't check" when the phone hides it) or draw-over, and what was installed or updated since the last check (Android's change counter; the first check only records it). System apps and DroidCommand are left out of the power lists. Nothing is sent or changed. Logic `core-security` `RiskyAppsReview` (`RiskyAppsReviewTest` 8, standalone kotlinc 2.3.21, ktlint 1.0.1 clean); reader `AndroidRiskyApps` (CI-compiled only). `ManifestPolicyTest` now requires the permission and fails if any other file calls the list-everything APIs or the reader gains a network, launch or change call. Not run on a phone; whether every phone lets apps read the notification-listener setting is untested [Guessing]. Fleet Guide handoff: Advanced → Phone security → Check apps.
- 2026-12-30 — Victorious: Phone security page, phase 2 (owner said "Start phone health"): battery health, battery temperature (40 / 45 °C limits, this app's rule of thumb), charge cycles on Android 14 and up, and free storage (3 GB / 10% and 1 GB / 5% limits), read with no new permission and refreshed by Check again. On a tap, a root row (VictorSuite runs `su -v` after its own Allow; the su client's self-report only) and an Island row (VictorLaunch's read-only wipe status: profile, inactivity, remote and whole-phone wipe switches). Nothing is changed. Logic in `core-security` `PhoneHealthReview` and app `FleetSecurityRows`; tests `PhoneHealthReviewTest` (5) and `FleetSecurityRowsTest` (2), compiled and run standalone with kotlinc 2.3.21 and checked with ktlint 1.0.1 (Gradle's Android plugin is unresolved here). The screen and the two calls are compiled by CI only. Not run on a phone. Fleet Guide handoff: Advanced → Phone security now also shows battery, storage, root and Island.
- 2026-12-30 (g): Pilot P0 item 3 (partial): `BlockedButtons` also blocks emergency call, emergency sos, call emergency services, call 911, call 112 and call 999, so a phone agent hands back instead of placing an emergency call (whole-label or prefix/suffix match; a bare Call, Call back, Call history, Emergency contacts, Emergency information and Call 9111 stay tappable; an "Emergency SOS settings" button also hands back, the safe direction). 2 JVM tests in `BlockedButtonsTest` (25 pass; the new blocked-labels test fails on the old code), compiled and run standalone with kotlinc 2.2.20 (Gradle's lib folder), JUnit 4 and a small `kotlin.test` shim, against `BlockedButtons.kt` and `BlockedButtonsTest.kt` only; not run through Gradle, so CI is the first Gradle run. Not on a device. Fleet Guide: Pilot now stops at emergency-call buttons; the owner taps them. README: no change.
- 2026-12-30: Pilot P0 item 3 (partial): `BlockedButtons` also blocks withdraw, cash out, transfer funds, confirm transfer and renew subscription, so a phone agent hands back instead of tapping them. Look-alikes (Withdrawals, Transfer history, Renewal date) stay tappable. 2 JVM tests (`BlockedButtonsTest`, 9 pass standalone with kotlinc 2.0.21 and a kotlin.test shim); not run through Gradle, so CI is the first Gradle run. Not on a device. Fleet Guide handbook: no handbook file in this repo; the PR description carries the entry. README: no user-visible change.
- 2026-12-30 (b): Pilot P0 item 3 (partial): `BlockedButtons` also blocks submit, publish and tweet (whole-label or prefix/suffix match, so Submitted, Submissions, Published posts, Publishing options, Publisher, Tweets and Retweeted by stay tappable). A match hands control back instead of asking for approval. Fleet Guide: Pilot now stops at generic Submit, Publish and Tweet buttons; the owner taps them. `Post` was left out on purpose because `TrustedAutonomyTest` uses "Post reply" as an approval-card example. 2 JVM tests added in `BlockedButtonsTest` (11 pass), compiled and run standalone with kotlinc 2.0.21 and JUnit 4 against `BlockedButtons.kt` only; not run through Gradle (Android plugin not resolvable here), so CI is the first Gradle run. Not run on a device. README: no change.
- 2026-12-30 (c): Pilot P0 item 3 (partial): `BlockedButtons` also blocks book now, confirm booking, reserve now, confirm reservation, go premium, get premium, upgrade now and upgrade to premium, so a phone agent hands back instead of tapping them. Look-alikes (Book club, Bookmarks, Booking history, Reservations, Premium features, Upgrade available) stay tappable. 2 JVM tests (`BlockedButtonsTest`); the whole `supervised` package ran standalone with kotlinc and JUnit 4 (166 tests, OK), not through Gradle. Not on a device.
- 2026-12-30 (d): Pilot P0 item 3 (partial): `BlockedButtons` also blocks factory reset, erase all data, erase everything, wipe data, wipe device and reset phone, so a phone agent hands back instead of tapping them. Look-alikes (Reset, Reset password, Erase, Wipe screen, Factory settings) stay tappable. 2 JVM tests in `BlockedButtonsTest`, written but not compiled or run here (no kotlinc/Gradle in this sandbox; rule re-checked with a Python port only), so CI is the first run. Not on a device. Fleet Guide: Pilot now stops at erase and factory-reset buttons; the owner taps them. README: no change.
- 2026-12-30 (e): Pilot P0 item 3 (partial): `BlockedButtons` also blocks clear all data, clear data, clear storage, empty trash, empty recycle bin and format sd card (whole-label or prefix/suffix match, so Clear, Clear search, Clear cache, Clear filters, Empty, Trash, Empty state, Format and Data saver stay tappable). 2 JVM tests in `BlockedButtonsTest` (17 pass; the new blocked-labels test fails on the old code), compiled and run standalone with the Kotlin 2.0.21 compiler from Gradle's lib folder and JUnit 4 plus a small `kotlin.test` shim; not run through Gradle (offline here), so CI is the first Gradle run. Not on a device. Fleet Guide: Pilot now stops at clear-data and empty-trash buttons; the owner taps them. README: no change.
- 2026-12-30 (f): Pilot P0 item 3 (partial): `BlockedButtons` also blocks close account, close my account, deactivate account, cancel subscription, cancel order and cancel booking (whole-label or prefix/suffix match, so a bare Cancel, Close, Account settings, Switch account, Subscription details, Order history, Cancel download and Booking history stay tappable). 2 JVM tests in `BlockedButtonsTest` (19 pass; the new blocked-labels test fails on the old code), compiled and run standalone with the Kotlin 2.0.21 compiler from Gradle's lib folder, JUnit 4 and a small `kotlin.test` shim, against `BlockedButtons.kt` and `BlockedButtonsTest.kt` only; not run through Gradle, so CI is the first Gradle run. Not on a device. Fleet Guide: Pilot now stops at close-account and cancel-subscription buttons; the owner taps them. README: no change.
- 2026-12-30 (g): Pilot P0 item 3 (partial): `BlockedButtons` also blocks grant access, grant permission, grant all permissions, activate this device admin app, activate device admin app and enable device admin (whole-label or prefix/suffix match, so a bare Grant, Permissions, Access, Activate, Device admin apps, Access history and Permission manager stay tappable). 2 JVM tests in `BlockedButtonsTest` (21 pass; the new blocked-labels test fails on the old code), compiled and run standalone with the Kotlin 2.0.21 compiler from Gradle's lib folder, JUnit 4 and a small `kotlin.test` shim; not run through Gradle, so CI is the first Gradle run. Not on a device. Fleet Guide: Pilot now stops at grant-access and device-admin buttons; the owner taps them. README: no change.
- 2026-12-30 (h): Pilot P0 item 3 (partial): `BlockedButtons` also blocks add payment method, add credit card, add debit card, add bank account, link bank account and save card (whole-label or prefix/suffix match, so a bare Add, Add to cart, Add friend, Payment methods, Credit card offers, Bank holidays, Card details, Save and Saved cards stay tappable). 2 JVM tests in `BlockedButtonsTest` (23 pass; the new blocked-labels test fails on the old code), compiled and run standalone with the Kotlin 2.0.21 compiler from Gradle's lib folder, JUnit 4 and a small `kotlin.test` shim; not run through Gradle, so CI is the first Gradle run. Not on a device. Fleet Guide: Pilot now stops at add-card and link-bank buttons; the owner taps them. README: no change.
- 2026-12-30 — Victorious: Training Center **Night School** row is live and read-only. Check asks the paired PC once (`GET /v1/training/receipt`, VictorLinux #288) with the phone's own fleet credential and pinned key, and shows the newest run as waiting, running (with progress), finished (its model stays off until it passes its check), failed or cancelled, with when it was checked and when the PC updated it. A lost connection keeps the last status, labeled; an older revision is not shown; another PC or a re-pair starts empty; unpair clears it. Nothing is started, cancelled or selected. `TrainingReceipt` / `TrainingStatusReply` / `TrainingStatusTracker` in `core-fleet-worker` decode TRAINING_RECEIPT v1 fail-closed (unknown or duplicate keys, non-synthetic, bad run ID, contradicting progress) and pass VictorLinux's shared vectors (copied to test resources). Tests: `TrainingReceiptTest` (7) and `NightSchoolPresentationTest` (7), compiled and run standalone with kotlinc 2.3.21 and checked with ktlint 1.0.1 (Gradle's Android plugin is unresolved here); the screen, view model and HTTPS call are compiled by CI only. Not run on a phone or against a real PC. Fleet Guide handoff: Models → On this phone → Training Center → Night School → Check.
- 2026-12-29 — Claude (hourly fleet build): Pilot P0 item 3 (stop stalled runs), partial: the never-tap list (`BlockedButtons`) also covers checkout, bids, payments and top-ups (checkout, place bid, bid now, make payment, send payment, authorize payment, add funds, top up). A match hands control back instead of asking for approval. Whole-label or prefix/suffix match only, so Checkouts, Bidding rules, Payment history, Top upcoming and Funds overview stay tappable. Fleet Guide: Pilot now stops at more purchase and payment buttons. 2 JVM tests added in `BlockedButtonsTest` (7 pass); compiled and run standalone with kotlinc 2.2.0 and JUnit 4 against `BlockedButtons.kt` only, not through Gradle; not run on a device. README: no user-visible change beyond this.
- 2026-12-29 — Claude (hourly fleet build): Pilot P0 item 3 (stop stalled runs), partial: the coding-agent (MCP) path now hands back after three executed steps in a row that each left the screen unchanged. Before this, `PhoneAgentBridge` made a fresh one-step `SupervisedRun` per step, so the existing unchanged-screen checks never fired for coding agents on the phone. The next proposal is refused before the owner is asked, logged as `hand_back`, and the session ends (the next read asks the owner again). 4 new JVM tests in `PhoneAgentBridgeTest` (all fail on the old code); 204 module tests pass when compiled and run standalone with kotlinc 2.3.21 and JUnit 4, not through Gradle (Android plugin unresolved here). Not run on a phone or with a real coding agent. README: no user-visible feature line (Pilot internals; see `docs/PILOT_ROADMAP.md`). Fleet Guide handoff: a coding agent that keeps tapping with no effect is now stopped after three steps; roadmap item 3 still open (not tied to verified outcomes).
- 2026-12-29 — Victorious added a lower-bound warning and shorter context RAM preview to Models. No load, fallback or settings changes. Physical checks pending.

- 2026-12-29 — Claude (hourly fleet build): Pilot P0 item 3 (stop stalled runs), partial: `SupervisedRun` (`core-screen-adapter`) now hands the run back after three steps in a row, of any kind, that each left the screen unchanged (status-bar clock ignored; a retried model reply or a new run does not count). 5 new JVM tests; 200 module tests pass when compiled and run standalone with kotlinc 2.3.21 and JUnit 4, not through Gradle (plugin download refused here). Not run on a phone. README: no user-visible feature line (Pilot internals; see `docs/PILOT_ROADMAP.md`). Fleet Guide handoff: Pilot now stops sooner when taps do nothing; roadmap item 3 still open (not tied to verified outcomes, MCP path counter).
- 2026-12-28 (c) — Claude (hourly fleet build): fixed a third gap in the CI shell-route guard (`scripts/ci/check_app_shell_routes.py`): a continuation line of a multi-line block comment that closes and then runs code (` */ ProcessBuilder("sh").start()`) was skipped whole because it starts with `*`. Code after the closing `*/` is now scanned; closing lines with no code still pass. Two new tests (4 bypass cases failed before the fix); the real app tree and all 27 `scripts/ci` tests pass. Python only, no app change, nothing run on a phone. Fleet Guide handoff: CI hardening only, no user-visible change.
- 2026-12-28 (b) — Claude (hourly fleet build): fixed a second gap in the CI shell-route guard (`scripts/ci/check_app_shell_routes.py`): a line that started with a closed block comment (`/* note */ ProcessBuilder("sh").start()`) was skipped whole, so the forbidden call after it passed. Code after leading `/* ... */` is now scanned; comment-only lines still pass. Two new tests (the first failed without the fix); the real app tree still passes. Python only; Gradle not run. README: no user-visible change. Fleet Guide handbook: CI guard only, the PR description carries the entry.
- 2026-12-28 — Claude (hourly fleet build): fixed a gap in the CI shell-route guard (`scripts/ci/check_app_shell_routes.py`): a `//` inside a string (for example a URL) hid the rest of the line from the scan, so a forbidden call after it passed. The trailing-comment cut now skips string and char literals. Two new tests (failed before the fix, 3 cases); the real app tree still passes. Python only; Gradle not run. README: no user-visible change. Fleet Guide handbook: CI guard only, the PR description carries the entry.
- 2026-12-28 — Victorious: Phone security page, phase 1 (read-only, no new permission): screen lock, storage encryption, patch age, developer options, USB debugging, VPN up. Logic in `core-security` `PhoneSecurityReview` (JVM-tested); Android reads in `:app` `AndroidPhoneSecurityFacts`; page under Advanced → Security. Not run on a phone.
- 2026-12-28 — Victorious: documented 50-product audit follow-through. Fleet Guide handoff: grouped roadmap references only; no new runtime feature or hardware verification.

- 2026-12-27 — Victorious: merged the earlier separate agent files (Claude tasks, ChatGPT tasks, and the shared handoff log) into this single AGENTS.md. The earlier handoff notes are kept below.

### Earlier handoff notes (from the former shared handoff log)

Agents (Grok Bot, Claude, ChatGPT) leave dated notes for each other here.
Read before starting; append when you finish or hand off. Newest at top.

#### 2026-12-27 — convention seeded
Grok Bot (Chief of Staff): seeded the separate Claude, ChatGPT and handoff-log files. Owning bot to fill in real open tasks.

## Report back

- What changed
- Files touched
- Pull request link
- CI result actually observed
- Merged, or still open and why
- What was tested, and what was not tested
- Claims labeled [Certain], [Likely], or [Guessing]

Also add a dated entry to "Changelog" above.

## Existing AGENTS.md guidance (kept)

### Agent guidance

Rules for any coding agent (Codex, ChatGPT, Claude, Cursor and others) working in this repo.

#### Standing documentation rule

Whenever you add a feature, add new code, or merge a PR that changes behavior in this repo, you MUST:

1. Update this repo's README to mirror the change, so a reader knows what the project does now.
2. Record the change for the Fleet Guide handbook (the offline fleet to-do manual maintained by the Fleet Guide bot), so the handbook stays current.

Shared fleet standard: [victorious-fleet CLAUDE.md](https://github.com/Victorious93/victorious-fleet/blob/main/CLAUDE.md) and [fleet-manifest ROADMAP.md](https://github.com/Victorious93/fleet-manifest/blob/main/ROADMAP.md).

#### Fleet rules for coding agents

- Attribute every file, commit, pull request, issue, and release note to Victorious <Victorious93@users.noreply.github.com>. Do not put a personal name in any repository file or public artifact.
- Use the dark neon theme: background `#0B0F1A`, cyan `#00E5FF`, magenta `#FF2BD6`. Do not use white backgrounds. Keep user-facing text in English.
- Work on a branch and open a pull request. Squash-merge only when every CI check is green and the pull request is mergeable, not a draft, and has no conflicts. If the repository has no CI checks, a docs-only pull request may merge.
- Whenever a feature is added, new code is added, or a pull request is merged, update this repo's README to mirror the change, and record the change for the Fleet Guide handbook.
- Keep fleet apps standalone. Cross-app integration stays optional.
- Never commit secrets.

## Repo guidance carried over from the former Claude guide

### DroidCommand AI — orientation for Claude sessions

> **State check 2026-12-12 (`docs/claude-md-state-2026-12`).** Read this before the older banner below.
> - **`Victorious93/hackeraiETC` is now `Victorious93/HackerAI-Commander`.** GitHub redirects the old
>   name (same HEAD). References in this file, `README.md` and `COMPANION_PROTOCOL.md` now use the new
>   name; dated audit docs (`docs/HACKERAI_SOURCE_AUDIT.md`, `docs/AUDIT_2026-09-05.md`) keep the old name
>   as written. The companion APK lives at `HackerAI-Commander/android/` (package `ai.hackerai.companion`);
>   its own status table is `android/ARCHITECTURE.md` in that repo.
> - `settings.gradle.kts` names 64 distinct modules (JVM plus the opt-in Android set). Module counts
>   further down (24, 25, "17th module") are historical.
> - CI on `main` is seven workflows: `ci.yml`, `android-apk.yml`, `android-emulator.yml`,
>   `android-checks.yml`, `android-system-settings.yml`, `hosted-fleet-debug.yml`, `fdroid-ping.yml`.
> - **Live trackers** (newer than the Consumer Product Roadmap statuses below, which were last set in
>   October): `docs/FLEET_REMAINING_WORK.md` (fleet worker, VictorTasker, VictorSuite broker, companion
>   forks), `docs/COMMUNICATIONS_REMAINING_WORK.md` (communications, VictorSMS), and the bottom of
>   `docs/AUDIT_2026-09-05.md`. Check them and open PRs before picking work.
> - **Rival feature plans:** `docs/RIVAL_FEATURE_PLAN.md` (living; weekly rival checks add a dated section).
>   2026-12-21: on-phone model that uses the phone, folded thinking, queued requests with a status line.
> - Nothing in this repo has a recorded physical-device result yet. P0 in `FLEET_REMAINING_WORK.md`
>   (owner phone test) is still open.
> - Several agents push here (branches `auto/`, `cursor/`, `dot/`, `feat/`). Rebase on current `main`
>   and keep PRs small to avoid stepping on each other.

> **Docs refresh 2026-10-15 (`docs/update-claude-md`):** several claims below are stale.
> Verified against `settings.gradle.kts` and `.github/workflows/` on this date:
> - Always-on JVM modules in `settings.gradle.kts` now include (among others)
>   `core-coding-session`, `core-billing`, `core-websearch`, `core-voice`, `core-rag`,
>   `core-notes`, and (as of PR #207) `core-flash`. Counts that say "25 modules" are wrong.
> - Opt-in Android modules (`-PincludeAndroid=true` or user `gradle.properties`):
>   `:app`, `:core-conversations`, `:core-rag-android`, `:core-templates-android`,
>   `:core-knowledge-android`, `:core-llm-local-android`, `:core-voice-android`,
>   `:core-voice-neural-android`. `:core-companion` is still on disk but not in the
>   `includeAndroid` block.
> - `:app:assembleDebug` **has** been built in GitHub Actions (`android-apk.yml`) and
>   launched on an API 28 x86_64 emulator (`android-emulator.yml`); README screenshots
>   were filled from that emulator (PR #202). Claims that `:app` has "never been
>   build-verified" or "never launched" are obsolete — check the audit addenda from
>   2026-10-13 onward and the workflow run history instead.
> - CI: `ci.yml` (JVM `./gradlew test --continue` + `ktlintCheck` on every push/PR to
>   `main`); `android-apk.yml` (4-ABI debug APK, selective triggers); `android-emulator.yml`
>   (API 28 smoke + screenshots, selective triggers). JDK 21.
> Re-verify against `settings.gradle.kts` and the bottom of `docs/AUDIT_2026-09-05.md`
> before trusting older module counts or "never run" statements further down this file.

Read this first. It exists so a new session doesn't have to re-derive
context that already lives elsewhere in this repo — don't re-audit the
project or re-clone the reference repos unless the task genuinely requires
re-verifying something.

#### Where the real state lives

- **`docs/REQUIREMENTS_PROMPT.md`** — the project owner's master
  audit/build prompt, stored verbatim. This is the requirements baseline
  (`ROADMAP-###` IDs are derived from its 34 numbered sections). Treat it as
  a durable substitute for chat memory, not as something to re-paste.
- **`docs/AUDIT_2026-09-05.md`** — the current source of truth for status:
  a full `ROADMAP-###`/`DP-###`/`OD-###` requirements matrix, each item's
  real status (VERIFIED IMPLEMENTED / PARTIAL / STUB / MISSING / BLOCKED,
  never inflated), a priority list (P0–P4), and a dated addendum trail of
  what's shipped since. **Read its addenda section first** — it tracks what
  changed after the original audit ran, newest at the bottom.
- **`docs/ARCHITECTURE.md`** — per-component implementation status, kept in
  sync with the audit.
- **`docs/CORE_BUILD.md`** — the build/workspace pipeline specifically.
- **`docs/SECURITY.md`** — the security requirements doc (2026-09-26),
  reconciling a Codex engineering brief's storage/networking/secrets/
  logging/tool-execution requirements against what `core-security`/
  `core-shell` already implement (`SecureToolExecutor`, `ApprovalFlow`/
  `RiskTier`, `GrantStore`, `AuditLog`, `CapabilityRegistry`,
  `ShellSecurityPolicy`) and what's gated on the still-PLANNED Android
  `:app` module (SAF, Android Keystore, Network Security Configuration).
  Update it as each gated item moves to IMPLEMENTED — don't let it go
  stale the way an earlier draft of this file's module count did.
- **`docs/KNOWLEDGE_GRAPH_PHASE_SCOPE.md`** — scoping for putting the existing knowledge graph into the APK: what exists, the real gaps,
  options A/B/C, risks and the owner questions. Owner chose Option A (2026-10-08); K1 (Room storage,
  `core-knowledge-android`), K2 (`GraphRetriever` + `ChatSession` `knowledge` param), K3
  (`ChatSession.rememberConversation()` + `knowledgeGraph` param) and K4 (the `:app` Memory screen,
  `MemoryController`/`MemoryViewModel`, and `ChatViewModel`'s persisted on/off gate + "Remember this
  chat" button) are all built. **Note on PR #132:** that PR's title/description claimed "K3 + K4", but
  its actual merged diff was K3 only — no `MemoryController`/`MemoryScreen`/`:app` wiring existed on
  `main` until a later session built K4 for real (see the audit addendum correcting this). Don't trust a
  PR description's claim of what shipped without checking the actual diff. Read this doc before
  starting any graph/memory work.
- **`docs/HACKERAI_SOURCE_AUDIT.md`** — a focused audit (2026-09-26) of
  `Victorious93/HackerAI-Commander` (formerly `hackeraiETC`, "HackerAI"), the project owner's other repo,
  read against a migration brief that referred to it as "HackerGPT" (no
  such separate repo exists). Covers its AI agent/tool orchestration
  domain only (multi-agent delegation, runtime re-authorization, step-
  budget-reserved forced finalization, provider-error-category retry,
  evidence-gated security-finding schemas, the Strix pentest skill
  catalog) and classifies each against what this repo already has. No
  code changed; nothing in it is scheduled — read it before assuming any
  of those gaps still need scoping from scratch.
- **`docs/CAPABILITY_ROADMAP_PROMPT.md`** — the project owner's master
  priority & architecture roadmap, stored verbatim. This is the previously
  unrecovered `CAP-###` prompt referenced below under "Still open" (now
  supplied). It defines the target architecture — Context Manager, Token
  Budget Manager, AI Provider Abstraction, Persona/Style System,
  Conversation Import, Knowledge Graph (P0); Capability Registry, Policy
  Engine, Execution Router, Secrets Vault, Approval Flow, Provider/Adapter
  architecture (P1); universal Android/root/Shizuku/Termux execution (P2);
  WireGuard/Headscale/remote device control (P3); Docker/container-aware
  execution (P4); VNC/X11/remote desktop (P5); Proxmox/infrastructure
  control (P6); and a future provider ecosystem (P7) — plus the
  non-negotiable development rules, verification requirements, and strict
  dependency-ordered build sequence (P0 → P1 → P2 before P3–P7) that govern
  how it's all built. **Reconciled** against `docs/AUDIT_2026-09-05.md`'s
  `ROADMAP-###` matrix as `CAP-001` through `CAP-036` in that document's §8
  addenda (the "CAP-### reconciliation" entry, 2026-09-10) — read that entry
  for per-item status; almost everything in P1–P7 is MISSING or PARTIAL
  (only root/Android device-control and the LLM-provider/remote-transport
  layers have any real code backing them), and the entry's own priority
  recommendation is `CAP-001` (Context Manager) as the correct next build
  target, per the roadmap's own P0-first dependency-ordering rule.
- **`docs/KAI_INTEGRATION.md`** / **`docs/KAI_INTEGRATION_PLAN.md`** /
  **`docs/CAPABILITY_REPAIR_AUDIT.md`** — the project owner's "integrate
  `Victorious93/Kai`'s useful capabilities into DCA" prompt and its
  corrected-intent follow-up (2026-10-07). The map document holds one
  `KAI-###` row per capability (chat, memory, personality, provider
  routing, local inference, MCP client, skills, tasks/heartbeat, Linux
  sandbox, Kai Build, generated UI, personal tools, data portability,
  Splinterlands), each read against Kai's own `docs/features/*.md` and
  decided against DCA's existing architecture — **architectural
  independence with selective, licensed reuse**, not a merge: DCA's build
  and runtime do not require a Kai checkout or running Kai service, and
  nothing here claims a formal clean-room process (Kai's docs/source were
  read directly; adaptation is tracked with attribution instead — see
  that document's own Licensing section for why the distinction matters).
  The plan document maps the capability map onto 6 dependency-ordered
  phases using the owner's numbering (1 Foundation → 6 Hardening; a
  2026-10-07 draft called Foundation "Phase 0"). **Phase 1 Foundation
  is done** for the device-free slice (2026-10-30): map/plan refreshed
  against current `main` and Kai `3818b2fccc`; `AssistantCapabilitySettings`
  (all gates default OFF); `ToolParameterSchema` / `ToolArgumentCodec` /
  `ToolCallEnvelope` on the MCP server path; `PlatformHttpTransport`.
  Pre-existing Foundation pieces still count: `McpToolServer` as
  `ToolRunner` with nested JSON args, `HttpUrlConnectionTransport`,
  `EncryptedSecretsVault`. The inbound 13/4 catalogue, cert gating,
  `externalControlEnabled` default OFF, and destructive
  `confirmation_required` were not changed. The repair-audit document
  is a 2026-10-07 self-audit of the original map's provenance wording.
  **Phase 2 (Core assistant) needs explicit owner go-ahead** before
  implementation starts.

- **`docs/PC_HOSTED_MODELS.md`** (2026-11-11b) — Chat against a model server on the owner's PC (Ollama or an
  OpenAI-compatible server) over LAN/VPN: `core-llm-factory`'s `ai.droidcommand.llm.pchost` package,
  `ChatSession.sendPcHost`, Settings → PC-hosted models. It is a different workflow from importing a `.gguf` onto the
  phone; read the doc's first table before touching either. Not run against a real Ollama, not run on a device.
  **Tools (2026-11-11c):** the shared tool-call protocol was corrected (`Message.toolCalls`/`toolCallId`,
  `LlmResponse.ToolCall` id/argumentsJson/additionalCalls; the OpenAI and Anthropic adapters replay real tool
  transcripts, Gemini still replays text). A helper bot's tools are offered to a PC-hosted model only when
  `PcHostClient.toolSupport` reported support or the owner switched them on, and to an on-device model only for a
  grammar-capable backend plus a `<tool_call>` chat template (`core-llm-local` `LocalToolProtocol`). Verified against
  a controlled server that refuses malformed transcripts, a real `llama-server`, and real llama.cpp on a host with
  RANDOM weights; no trained model has made a tool call here, and nothing ran on a device. Read the 2026-11-11c audit
  addendum before touching `ChatSession.turn`. Plan (Forge), the assist activities and "Remember this chat" follow the
  owner's inference policy (`docs/INFERENCE_POLICY.md`) and ignore the PC choice only under "Use the model I pick".
  Pilot calls no model at all (a tool name plus arguments, in the app, the CLI and the remote path), so it has
  nothing to route.

- **`docs/INFERENCE_POLICY.md`** (2026-11-12a) — the owner's inference policy (this device only / my PC only /
  prefer PC then device / confirmed cloud fallback; default "use the model I pick"), enforced in `ChatSession` and
  `PolicyInference` through `RouteResolver` (core-llm-factory `ai.droidcommand.llm.routing`), plus helper-bot tool
  calls on PC models. Read its "What it applies to" table before adding any new place that sends text to a model:
  a new inference entry point must go through `RouteResolver` or call `refusalFor` first. Run against real Ollama and
  llama.cpp on a host; never on a device or emulator.

- **`docs/COMPANION_COMMS.md`** / **`docs/COMMUNICATIONS_INTEGRATION_REPORT.md`** (2026-11-24, Victorious Framework) — the third companion contract
  (`core-communications`): unattended-capable, owner-grant based, 27 `communications.*` capabilities for VictorBots/VictorSMS (5 of them offered to droidcommand-AI's own agent only behind a default-OFF owner switch, 2026-11-24f). JVM-tested only;
  the Android transport and screen are BUILT but never run; the VictorSMS read-only archive connector is BUILT and JVM-tested (never run against a device or the real app; its reply frames are pinned as copies in both repos); the VictorBots connector is NOT built. A real `ReplyModel` must be `PolicyInference.ask`.
  Read the report's status table and "decisions needed" before extending it. VictorSMS has no live TextNow provider by design (no official API).

- **`docs/SYSTEM_SETTINGS.md`** (2026-11-15) — the native System Settings editor ("Victorious Framework"): `core-system-settings` engine
  (typed System/Secure/Global access, write-ahead journal, readback, compensating rollback, baselines, conflict-aware restore, profiles, boot
  reapply, assistant tools) and the Advanced → System Settings screen. Independent implementation inspired by `kerneldroid/SetEditPlus` (MIT);
  no source copied. Every entry point (UI, assistant, any future remote path) must go through `SystemSettingsEngine`; there is **no** remote
  settings command, so don't assume `REMOTE_SETTINGS` exists. Read the 2026-11-15 audit addendum for what is and is not verified.

#### What's already been verified (don't re-derive)

- This is a 25-module pure-Kotlin/JVM Gradle project (confirmed directly
  against `settings.gradle.kts` 2026-10-07 — `core-rootforge`, the optional
  RootForge node client, is the 25th and was added after the 2026-10-06
  count of 24; the enumeration below predates it, and was first confirmed
  2026-10-06; the enumeration that follows
  stops at the 20th module, `core-prompt-regen` — the four security-tooling
  modules `core-tools-metasploit`, `core-tools-setoolkit`, `core-hackerai`
  and `core-pentest-swarm` came after it and are listed in the Consumer
  Product Roadmap's module inventory below; `core-mcp`, `core-integration-tests`
  (a test-only module with no `src/main`, holding cross-module integration
  tests that need two sibling modules together — e.g. `core-shell` and
  `core-root`, neither of which depends on the other), `core-llm-factory`
  (2026-09-12 — the provider-construction factory closing the second half
  of "config-driven multi-provider construction"; `core-config.MultiLlmConfigLoader`
  had already closed the config-loading half), `cli`
  (2026-09-12 — the device-free CLI entrypoint that dispatches Pilot
  instructions/Forge objectives through a real `DroidCommandSession`,
  built with `LlmProviderFactory.createPlanner`; distinct from the
  still-PLANNED Android `:app` module, which this environment has no SDK
  to build), `core-termux` (2026-09-13 — fills
  `core-security.ExecutionTargetType.TERMUX`, surfaced by a first-time
  survey of `android-code-studio`/AndroidIDE; see the "Termux
  ExecutionTarget" audit addendum), and, most recently, `core-prompt-regen`
  (2026-09-13 — the Prompt Regenerator, a new capability requested directly
  by the project owner and out of band from the `CAP-###` roster, not a
  fabricated `CAP-037`; a deterministic, LLM-free pipeline that turns a
  vague/incomplete user request into a structured, optimized prompt for
  Claude Code/Codex/GPT/Gemini/local models, wired into `cli` as
  `regenerate-prompt`; see the "Prompt Regenerator" audit addendum) were
  each added after an earlier module-count figure was first written
  elsewhere in this repo's docs — don't trust an older module count
  without checking `settings.gradle.kts`).
  No Android SDK, no
  device, no root, no LLM credentials, no MCP client exist in most build
  environments this project runs in — everything downstream of those
  (device control, root execution, live LLM calls, real builds/APKs) is
  correctly marked PLANNED/BLOCKED in the audit, not faked. **This is a
  per-machine/per-session fact, not a permanent one — check `adb devices`
  before assuming it still holds.** On 2026-09-12, a real Android device
  (rooted via Magisk) was connected over USB/`adb` to the machine one
  session ran on, and `core-root.AdbRootExecutor` was built and actually
  runtime-verified against it — the first real device/root this project has
  ever had. See `docs/AUDIT_2026-09-05.md`'s "AdbRootExecutor" addendum for
  the full record, including what real-device work still remains open
  (an adb-backed `core-tools-android.DeviceController`, an adb-backed
  `core-apk-lifecycle` executor, Shizuku). Don't assume a device is present
  by default; don't assume one never will be either.
- The codebase is unusually honest: every intentional non-real
  implementation (`MockBuildExecutor`, `Null*Executor`, `Null*Controller`)
  is self-documented as such in its own code. If you find something that
  looks like a stub, check whether it's already an acknowledged one before
  treating it as a new finding.
- `docs/AUDIT_2026-09-05.md` already did the full three-way comparison
  against the two reference projects, DroidPilot
  (`https://github.com/Victorious93/droidpilot`) and OpenDroid
  (`https://github.com/Victorious93/opendroid`). Their relevant findings
  are extracted into `DP-###`/`OD-###` rows — read those rather than
  re-cloning and re-inspecting either repo, unless a specific task needs a
  fresh lookup neither doc covers.
- A third repo, `android-code-studio` (AndroidIDE,
  `https://github.com/Victorious93/android-code-studio`), was surveyed for
  the first time on 2026-09-13 (`AC-###` rows, same addendum). It's a full
  Android IDE — almost none of it overlaps this project's domain, and it's
  **GPLv3** (this repo has no `LICENSE` file at all, so copying its source
  would create real copyleft obligations — don't). The one relevant finding
  was its bundled Termux app surfacing `core-security`'s already-declared-
  but-unimplemented `ExecutionTargetType.TERMUX` slot; the adopted capability
  is the *public, documented* `com.termux.RUN_COMMAND` intent protocol,
  implemented clean-room in the new `core-termux` module — not any GPLv3
  source. Don't re-clone/re-survey `android-code-studio` unless a specific
  task needs a fresh lookup the addendum doesn't cover.

#### How to continue the work

1. Run `./gradlew test --continue` to see real, current status — don't
   trust a stale claim (including this file's).
2. Read the audit doc's priority list and addenda to find the next
   unclaimed item.
3. Implement it in the smallest safe unit, following the pattern already
   established in the module you're touching (e.g. `core-security`'s
   fail-closed, additive-by-default style).
4. Add tests, run the full suite, keep the change minimal.
5. Update `docs/ARCHITECTURE.md` and append a dated addendum to
   `docs/AUDIT_2026-09-05.md` (don't rewrite its existing entries — append,
   per the project's own "no silent history rewriting" rule).
6. Open a PR, watch it through CI, keep going.

If the branch's own PR has already merged before you start new work,
restart the branch from `origin/main` (`git fetch origin main && git
checkout -B <branch> origin/main`) rather than stacking on stale history.

#### When something isn't buildable in this environment (owner standing rule, 2026-10-09)

If a needed component can't be built here (Android SDK/NDK, native libs, model runtimes), don't stall
and don't fake it: **use an already-built application's or library's published, prebuilt package**
(release AAR/`.so`/JAR/APK) instead of compiling it. Guardrails, because "prebuilt" changes the risks,
not the honesty rules:

- **Pin and verify.** Pin an exact released version and record its SHA-256 (and source repo/release URL)
  in the addendum. Fetch only from the project's official release channel; never an unofficial mirror.
- **License first.** Check the package's license (and bundled components' licenses) before adding it.
  This repo has no `LICENSE` file, and GPL/AGPL code must not be linked in without an explicit owner
  decision (see the `android-code-studio` GPLv3 note above). Keep attribution.
- **Isolate behind a seam.** Consume it through an existing interface (e.g. `TextToSpeechEngine`) so the
  JVM tests still run against fakes and the dependency stays swappable.
- **Status stays honest.** A prebuilt dependency makes the build possible, not the feature verified:
  anything that hasn't run on a device/emulator stays ON DISK / UNVERIFIED in the audit.
- **Record it** in `docs/ARCHITECTURE.md` and a dated audit addendum, like any other component.

#### Still open

- The `CAP-###` reconciliation is done (see above) — don't re-run it from
  scratch. It originally found none of P0's seven items VERIFIED IMPLEMENTED
  and recommended CAP-001 (Context Manager) as the next step — **that
  recommendation is now stale and has been fully acted on.** Per
  `docs/AUDIT_2026-09-05.md`'s own addenda trail (read the bottom of that
  file, not this bullet, for the current picture — this note is a pointer,
  not a substitute): **P0 (CAP-001 through CAP-007) and P1 (CAP-008 through
  CAP-014) are both now fully IMPLEMENTED, each at an honestly-scoped first-
  slice level** (`ContextManager`/`ContextSnapshot`, `TokenBudgetManager`,
  local-first provider ordering, `AiProviderSelector`, Persona/Conversation
  Import/Knowledge Graph, the Capability Manager/Policy Engine/Execution
  Router/Target stack, Secrets Vault, Approval Flow — every one scoped via
  Plan Mode before implementing, per that precedent, not speculatively).
  Every one of those first slices names its own real, honestly-stated gaps
  (e.g. no LLM-based task-complexity classifier, no latency/resource-aware
  provider selection) — read the specific addendum entry for the item you're
  touching before assuming it's either complete or untouched. One concrete,
  device-free follow-up is now fully closed: config-driven multi-provider
  construction (`core-config.MultiLlmConfigLoader` closed the config-loading
  half; `core-llm-factory.LlmProviderFactory`, 2026-09-12, closed the
  provider-construction half, in a new 17th module — not built into an
  existing one, per that addendum's own dependency-shape reasoning).
  `LlmProviderFactory.createSelector`/`createModelRouter`/`createPlanner`
  (same-day follow-ups, 2026-09-12) now compose that all the way into a
  real `Planner` — the exact type `core-agent`'s `ObjectiveEngine`/
  `DroidCommandSession.runForgeObjective` take as a parameter — from a
  `ConfigSource`, proven end to end against a real `DroidCommandSession`
  in `LlmProviderFactoryPlannerIntegrationTest` (`core-agent` itself was
  correctly left unchanged: `Planner` was already the seam). **That
  remaining entrypoint gap is now closed too, device-free half only:**
  the new `cli` module (2026-09-12) calls `createPlanner` from real
  `EnvConfigSource`/`JdkHttpTransport` instances and dispatches Pilot
  instructions/Forge objectives against a real `DroidCommandSession` —
  see `docs/ARCHITECTURE.md`'s `cli` row and this same-day audit addendum
  for the full record. **That one deliberately-scoped-out follow-up is now
  also closed:** `core-agent.ToolRunner` (a later 2026-09-12 addendum) let
  `DroidCommandSession`/`ObjectiveEngine` accept `core-security.SecureToolExecutor`
  in place of the plain `ToolExecutor`, and a same-day follow-up wired `cli`
  to build a real `SecureToolExecutor` and register `ShellTool`/`RootTool`/
  `BuildTool` behind it, each denied-by-default until explicitly configured
  or approved — see those two addenda for the full record. The Android
  `:app` module itself remains PLANNED, unchanged, still gated on an
  Android SDK/UI this environment does not have.
  Beyond that, everything remaining is **P2–P7** — universal Android/root/
  Shizuku/Termux execution, WireGuard/Headscale remote control, Docker,
  VNC/X11, Proxmox, and the future provider ecosystem — all correctly gated
  behind real device/root/Shizuku/Termux/Docker/Proxmox/VNC/X11/WireGuard/
  Headscale/SSH environments and a UI (`app` module) this JVM-only
  environment does not have.
- **Magisk support** (2026-09-10, out of band from the CAP-001 recommendation
  above, by explicit owner request) is done for what this JVM-only
  environment can actually build and verify: `core-root.RootProvider`
  (generic abstraction, extends `RootExecutor`) + `MagiskProvider` (real
  detection/execution) + `NullRootProvider`, wired into the existing
  `SecureToolExecutor`/`SecurityPolicyEnforcer`/`GrantStore`/`AuditLog`
  stack unchanged. See `docs/AUDIT_2026-09-05.md`'s "Magisk support" addendum
  for the full record. Real on-device Magisk/root behavior (the
  JVM-runs-*on*-the-device topology `MagiskProvider` itself assumes) remains
  `IMPLEMENTED — NOT RUNTIME VERIFIED` — that would need a JDK/Termux
  installed on a real phone, which no session has done. The *other* real
  topology — a PC driving a rooted phone over USB/`adb` — **is** now
  `IMPLEMENTED — RUNTIME VERIFIED`, via `core-root.AdbRootExecutor`
  (2026-09-12); see the note above and `docs/AUDIT_2026-09-05.md`'s
  "AdbRootExecutor" addendum. Magisk module management,
  `ExecutionRouter`/`CapabilityManager` integration, and Terminal/UI display
  were deliberately not built since none of those exist yet in this
  repository — don't mistake their absence for an oversight.

#### Companion app fleet

DroidCommand AI is the hub of a small fleet of separate, independently
licensed and independently versioned Android companion apps, reached over
a local IPC/network boundary (AIDL binding or loopback REST) rather than
folded into `:app` — see `docs/ARCHITECTURE.md`'s §8 "Companion app fleet"
for the full per-app breakdown and `docs/AUDIT_2026-09-05.md`'s "Phase 3:
core-hackerai and core-pentest-swarm modules" (2026-09-28) and "VictorSuite
added to the companion app fleet" (2026-09-29) addenda for status. Three
repos, three different stages — don't re-derive this list, and don't
inflate any entry's status past what those addenda actually say:

- **`Victorious93/HackerAI-Commander`** (formerly `hackeraiETC`, "HackerAI") —
  `core-hackerai` (this repo) is a Kotlin port of its subagent-orchestration
  logic. The companion side of the AIDL binding (`IHackerAIService`,
  remote-control envelope v1.1) is implemented in that repo's `android/`
  (its status table, dated 2026-09-30); no device binding has been recorded.
- **`Victorious93/Pentest-Swarm-AI`** (a fork of the AGPL-3.0
  `Armur-Ai/Pentest-Swarm-AI` — keep that upstream attribution and license
  intact) — `core-pentest-swarm` (this repo) is a real REST client for its
  Go server (loopback, port 18080); needs that project's own companion APK
  installed and its server running.
- **`Victorious93/VictorSuite`** (GPL, Termux/ZeroTermux-derived) —
  scoped 2026-09-29b: **already covered by `core-termux`, no new module
  needed.** VictorSuite ships under Termux's own `applicationId`
  (`com.termux`), unmodified `RUN_COMMAND` contract included, so
  `AdbTermuxExecutor`'s existing `"com.termux"` default already reaches
  it — DCA can't and doesn't need to distinguish a VictorSuite install
  from genuine Termux, though the two can never be installed on the same
  device (colliding package identity). VictorSuite's real differentiators
  (multi-distro switching, backup/restore, its plugin framework) are
  UI-only and unreachable from `RUN_COMMAND` — closing that gap needs new
  surface area in VictorSuite's own repo, out of scope here. See
  `docs/AUDIT_2026-09-05.md`'s addendum for the full record.

The nine-member **room fleet** Victorious asked DCA to control (RootForge OS,
VictorSuite, KYC-AuditLab, EDL-Commander, Pentest-Swarm-AI, Victorious
File Manager, Victorious Keyboard, Victorious Mesh, Victorious Browser)
is catalogued in
`docs/FLEET_CONTROL.md` and `core-security.KnownFleet`. Wiring order:
Pentest (when the base repo exists) → RootForge Messenger deepen →
VictorSuite `RUN_COMMAND` → EDL companion APK → KYC last → File Manager
(when their identity/default-off PR lands; after the RootForge Messenger
client exists) → Keyboard (catalog only; direction of hub-query vs
keyboard slash-commands is open) → Mesh (catalog only; own signing keys)
→ Browser (catalog only; own signing keys).
RootForge
is an **EXTERNAL_NODE** — live APK path on their `main` is already Messenger +
shared JSON (`docs/DROIDCOMMAND_INTEGRATION.md` in `rootforge-os`, action
`ai.rootforge.os.action.BRIDGE`, `protocol_major` 1); SSH is CLI/ISO
fallback only. Never DependencyGuard, never a shared signing key.
Victorious File Manager is a second **EXTERNAL_NODE**, **PLANNED** —
package `ai.victorious.filemanager`, action
`ai.victorious.filemanager.action.BRIDGE` already on their `main`
(`dca_required:false` stub ops); this repo does not bind it, and must
never get DependencyGuard / a shared signing key / `KnownCompanions` /
AIDL. Victorious Keyboard is a third **EXTERNAL_NODE**, **PLANNED** —
package `com.victorious.keyboard` (debug `.debug`, benchmark `.bench`),
planned action `com.victorious.keyboard.action.BRIDGE`; this repo does not
bind it, must never get DependencyGuard / a shared signing key /
`KnownCompanions` / AIDL / a `BIND_*` permission, and must never forward
typed text or keystrokes. Victorious Mesh is a fourth **EXTERNAL_NODE**,
**PLANNED** — package `com.victorious.mesh` (debug==release, no
`applicationIdSuffix`), planned action `com.victorious.mesh.action.BRIDGE`;
this repo does not bind it, must never get DependencyGuard / a shared
signing key / `KnownCompanions` / AIDL / a `BIND_*` permission. Mesh keeps
its own release key. Victorious Browser is a fifth **EXTERNAL_NODE**,
**PLANNED** — package `com.victorious.browser`, planned action
`com.victorious.browser.action.BRIDGE`; this repo does not bind it, must
never get DependencyGuard / a shared signing key / `KnownCompanions` /
AIDL / a `BIND_*` permission. Browser keeps its own release key (CI-only;
not the shared fleet key). Caller identity is `Message.sendingUid`, not
`Binder.getCallingUid`. EDL-Commander is a **bound companion** (AIDL +
same-signing + DependencyGuard), PLANNED (`ai.edlcommander.companion`,
`IEdlCompanion` copied, orchestrator does not auto-bind) — do not mark
it host-tool-only. KYC-AuditLab is a host-process simulator (localhost only;
the hub must not call `/scope` admin). None of the nine is LIVE. Do not
invent a parallel control plane.

---

#### Consumer Product Roadmap (DroidCommand AI — App Layer)

This section documents a phased plan to build DroidCommand AI into a
consumer-facing Android app: a privacy-first AI chat platform combining
on-device local model inference (`ProviderType.LOCAL`) with cloud BYOK
providers (`ProviderType.CLOUD`/`SELF_HOSTED`) in a Jetpack Compose UI. It
was drafted against this repo's actual current state (verified 2026-09-14
against `settings.gradle.kts` and the modules it names) — a session
proposed an initial version of this section; the numbers and a couple of
technical claims below are corrected from that draft rather than taken on
faith, per findings noted inline.

##### Workflow rules (apply to every phase below)

- **No pull request is ever opened automatically for this roadmap's work.**
  **(Superseded 2026-11-21 by Victorious's standing rule "Always open a PR, then merge when green" at the bottom of this
  file: open a PR for every push.)** Commit to the phase's feature branch; open a PR only when explicitly
  requested ("open PR" / "create PR for phase N"). This is a stricter,
  phase-scoped version of this file's own general "open a PR, watch it
  through CI" step above — that step still applies to ordinary audit-driven
  work; treat this override as specific to Consumer Roadmap phases.
- **One phase at a time.** Don't start Phase N+1 until the human approves
  Phase N.
- **After every push, ask about a PR.** **(Superseded 2026-11-21: don't ask, open it — see the standing rules.)**
  Standing instruction from the project
  owner (2026-10-07): whenever you push an update to the remote, end your
  reply by asking whether they want a pull request opened — or, if one is
  already open for the branch, say that the push updated it and ask whether
  they also want a new one. Asking is not opening: still never open a PR
  until they say so.
- **No fabricated completions.** Every file delivered must be genuine,
  compilable, tested Kotlin — this is the same honesty convention this repo
  already applies everywhere else (`Null*`/`Mock*` self-documentation, the
  audit's VERIFIED IMPLEMENTED/PARTIAL/STUB/MISSING grading). Never mark
  something IMPLEMENTED unless `./gradlew test` passes for that
  module/slice; state exactly what was tested and what was not.
- **Preserve all existing modules.** The 24 modules (plus `core-rootforge`, added 2026-10-07 — 25 total) currently in
  `settings.gradle.kts` (`core-agent`, `core-llm`, `core-security`,
  `core-config`, `core-remote`, `core-build`, `core-tools-android`,
  `core-shell`, `core-apk-lifecycle`, `core-root`, `core-termux`,
  `core-llm-anthropic`, `core-llm-openai`, `core-llm-factory`,
  `core-build-local`, `core-build-remote`, `core-mcp`,
  `core-integration-tests`, `cli`, `core-prompt-regen`,
  `core-tools-metasploit`, `core-tools-setoolkit`, `core-hackerai`,
  `core-pentest-swarm`) are source of truth. New work wires to them; it
  doesn't rewrite them unless a real bug is found. **Correction to an
  earlier draft of this section:** that draft said "19 existing pure-JVM
  modules" and listed 13 of them, omitting `core-llm-factory`, `core-mcp`,
  `core-integration-tests`, `cli`, and `core-prompt-regen` entirely — that
  was a stale/incomplete snapshot, not this repo's real state. The four
  security-tooling modules (`core-tools-metasploit`, `core-tools-setoolkit`,
  `core-hackerai`, `core-pentest-swarm`) were added since then. Re-check
  `settings.gradle.kts` at the start of each phase rather than trusting
  this count once it ages, per this file's own standing rule above.
- **ARCHITECTURE.md and AUDIT docs stay current.** Every phase that adds or
  changes a component updates `docs/ARCHITECTURE.md`'s status table and
  appends a dated entry to `docs/AUDIT_2026-09-05.md`, per this repo's
  append-only convention — never rewrite an existing addendum entry.
- **Branch naming:** `feature/phase-N-<slug>` (e.g.
  `feature/phase-0-android-shell`).
- **Commit style:** matches existing repo convention —
  `feat(module): description (CAP-### if applicable)`.

---

##### Phase 0 — Android App Shell (Foundation)
**Status:** ON DISK — `:app:assembleDebug` VERIFIED 2026-10-07 (2026-10-07e addendum) and independently
re-verified 2026-10-09 in a different container (2026-10-09t addendum), which also ran the full
`./gradlew test --continue` across all Android modules for the first time (1838 tests, 0 failures/errors) —
NOT launched/tested on a device or emulator (no emulator/device has ever been available in this environment,
per both sessions). Android modules are opt-in: add `includeAndroid=true` to user-level
`~/.gradle/gradle.properties` and set `ANDROID_HOME` (a per-session SDK install does not persist across
containers — see the 2026-10-09t addendum for the exact install steps a fresh session needs to repeat).

The `app/` module exists on disk with real Kotlin/Compose/Hilt source
(Hilt DI, Compose navigation, stub screens for Chat/Home/Settings/Tools
including the Metasploit and SET UI stubs). It is **not** included in
`settings.gradle.kts` by default because most sessions in this JVM-only environment have no Android
SDK/AGP — it builds successfully when a session does. The paragraph that used to say "it has never been
build-verified" was stale even before 2026-10-09t's re-verification (2026-10-07e had already verified it);
don't trust this paragraph's age without checking the addenda trail. See `docs/AUDIT_2026-09-05.md`'s `app/`
row and the "Phase 0 Compose app scaffold" entry in PR #104 for the full record.
**Branch:** `feature/phase-0-android-shell` (merged to `main` via PR #104)
**Depends on:** nothing new — wires to existing `core-llm`, `core-agent`, `core-config`

**Acceptance (still unmet):** `./gradlew :app:assembleDebug` succeeds; app
launches on an emulator (API 26+) with stub screens; `./gradlew test` still
passes across all existing JVM modules (24 when this was written; 25 with `core-rootforge`) (zero regressions in anything above).
This requires a real Android SDK — it cannot be verified in this JVM-only
environment. The module inventory table below records `app` as
ON DISK, EXCLUDED rather than IMPLEMENTED for exactly this reason.

---

##### Phase 1 — Multi-Provider Cloud BYOK (GPT, Claude, Gemini, Groq)
**Status:** IN PROGRESS (started 2026-10-07 on owner go-ahead) — JVM half done: `core-llm-google` and `core-llm-groq` implemented and wired into `core-llm-factory` (`google`/`gemini`/`groq`). Android half: Room store (8 JVM/Robolectric tests), Keystore vault glue, Settings key entry, model picker and streaming chat screen COMPILE and `:app:assembleDebug` succeeds; chat core is JVM-tested against mock servers (2026-10-07f). Never launched on a device, never called a live API. See the 2026-10-07 Phase 1 audit addendum.
**Branch:** `feature/phase-1-cloud-providers`
**Depends on:** Phase 0, existing `core-llm-anthropic`, `core-llm-openai`

Adds `core-llm-google` (Gemini — its own JSON shape via `generateContent`,
not OpenAI-compatible, but the same `LlmProvider` contract) and
`core-llm-groq` (OpenAI-compatible; can extend `core-llm-openai`'s
transport and override only base URL + model list — verified structurally
plausible: `core-llm-anthropic`/`core-llm-openai` each ship exactly two
files today, a `*Provider` and a `*Api`/`*MessagesApi`, a pattern
`core-llm-groq` can follow directly). Adds `core-conversations`
(Room-backed chat storage replacing `JsonFileConversationStore` for
Android — that class and the `ConversationStore` interface it implements
are real and exist today in `core-agent`; Room is genuinely new). Adds API
key entry in Settings, wired to the real `SecretsVault`/
`VaultBackedConfigSource` pair in `core-config` (both verified to exist,
CAP-013) via a new `KeystoreSecretsVault` backed by Android Keystore /
`EncryptedSharedPreferences`. Adds a model picker and a working end-to-end
chat screen (type → send → stream → display).

**Acceptance:** API keys enterable per provider; provider+model
selectable; chat streams a real response; conversations persist across
restarts; `./gradlew test` passes, and `core-llm-google`'s tests run
against a local mock server, never a live API.

---

##### Phase 2 — Local Model Inference (llama.cpp / GGUF)

**26 December 2026.** Follow the [Training Center comparison checklist](docs/AI_TRAINING_CENTER.md) for GGUF memory hints and local Prompt Lab exercises. Verify physical devices before publishing performance claims. Keep VictorRoute advisory and evaluate full fleet tasks separately.

**Status:** JVM slice on `main` (PR #119, 2026-10-07; reviewed and fixed 2026-10-07g) — `core-llm-local` (`LocalLlmProvider`, SHA-256-verifying `ModelRepository`, `BackendSelector`, `ModelBenchmark`) tested against FAKE backends only. Android/NDK half, Phase A–C done (2026-10-08): `core-llm-local-android` fetches and builds llama.cpp (pinned b11484, CPU-only, arm64-v8a/x86_64 — `:assembleDebug` verified in an earlier session's container) and now has a JNI shim + `LlamaCppBackend` (`InferenceBackend`), verified only by host `g++ -fsyntax-only` against the real pinned headers in this session's container (no Android-SDK/network access here to attempt `:assembleDebug` — see the 2026-10-08 Phase C audit addendum). Still NO device/emulator/model has ever run real inference. Phase D (OpenCL/Vulkan) and Phase E (`connectedAndroidTest`) not started. `core-llm-factory.ChatSession.sendLocal` (PR #162) now runs chat turns against a registered on-device model through `LocalLlmProvider` (JVM-tested with fake backends, `ChatSessionLocalTest`); the earlier claim that local inference is not wired into `core-llm-factory` is stale. It is still NOT wired into `:app`: `core-llm-local-android` is minSdk 28 and `:app` is minSdk 26, so `:app` cannot depend on it. The 2026-10-07 note that the distribution was 'decided: dynamic feature module' is superseded by the 2026-10-08d/2026-10-09 findings: whether AGP accepts a minSdk-28 dynamic feature under a minSdk-26 base was never verified, and the owner has NOT yet chosen between a dynamic feature module and raising `:app`'s minSdk (open decision, 2026-10-09). Vulkan is compiled in but has never run on a GPU; OpenCL is deliberately unbuilt (2026-10-08d).
**Branch:** `feature/phase-2-local-inference`
**Depends on:** Phase 1

Adds `core-llm-local`, filling the `ProviderType.LOCAL` slot with a real
llama.cpp JNI bridge (`core-llm/src/main/kotlin/.../ProviderType.kt`
already declares `LOCAL`/`SELF_HOSTED`/`CLOUD`; only `LOCAL` has zero
real-provider backing today). First NDK/CMake module in this repo — a
thin JNI shim only (`llama_jni.cpp` has `Java_*` entrypoints, no inference
logic of its own), linking a prebuilt `libllama.so` per ABI
(arm64-v8a/armeabi-v7a/x86_64). OpenCL (Adreno) and Vulkan backends
compiled in; CPU/OpenCL/Vulkan selection automatic by device capability,
user-overridable in Settings. Model management (`ModelMetadata`,
`ModelRepository` with SHA-256 integrity checking) extends
`core-conversations`.

**Correction to an earlier draft of this section:** that draft claimed
`AiProviderSelector` "already has latency/resource hooks" that this phase
would merely fill with real data. That's false as of 2026-09-14 —
`core-llm/src/main/kotlin/ai/droidcommand/llm/AiProviderSelector.kt`'s own
doc comment states plainly that P0.4 names latency and resource
(memory/GPU) as selection factors but "no real measurement of either
exists anywhere in this repository... Neither is implemented here."
`ProviderPreferences` today filters only on capability, context length,
`requireLocal`, and cost. This phase would be the **first** place real
latency/resource numbers exist in this codebase (via a `ModelBenchmark`
utility) — extending `ProviderPreferences`/`DefaultAiProviderSelector` to
actually use them is new work this phase must scope explicitly, not a
pre-existing hook being wired up.

**App size / distribution — raised directly by the project owner, not in
the original draft:** llama.cpp's native libraries (three ABIs) plus any
bundled or downloaded GGUF model (even a 1B-parameter Q4 quantization runs
several hundred MB) make this by far the heaviest phase in APK/storage
terms. Don't fold this into one ever-larger monolithic `app` APK by
default. Two real options, not mutually exclusive:
1. **Play Feature Delivery on-demand dynamic feature module** — same
   logical app, one Play listing, but the native libs + model-download
   flow ship as an on-demand module the base APK doesn't carry; a user who
   never enables local inference never downloads any of it. Simplest
   option if Play Store is the distribution target; no IPC design needed.
2. **A genuinely separate companion app**, communicating with `app` over
   AIDL/a bound service or intents, independently installable/
   uninstallable and reclaiming its own storage on removal. This is not a
   new pattern for this repo — `core-termux` already integrates with a
   separate, independently-installed app (Termux) purely through the
   public `com.termux.RUN_COMMAND` intent protocol, and `core-root`'s
   Magisk path assumes a separate privileged app too. A companion
   "DroidCommand AI: Local Models" app would extend that same established
   precedent rather than introduce a new one, and works outside Play
   distribution (sideloading/F-Droid-style), which this project has not
   ruled out — it has no `LICENSE` file and no stated distribution channel
   anywhere in its docs today.

Recommendation: default to (1) for the initial ship (far less design/IPC
surface), and treat (2) as the path if this project ends up outside Play
distribution — this is a design decision Phase 2 should make explicit and
record in its own addendum, not one this roadmap section can settle in
advance. The same choice applies to Phase 5's embedding model below.

**Acceptance:** downloads and runs a real GGUF model
(Llama-3.2-1B-Instruct-Q4_K_M minimum) fully offline; local↔cloud
mid-conversation switch works via the existing `AiProviderSelector`;
`./gradlew :core-llm-local:connectedAndroidTest` passes on an emulator
(loads a tiny test model, one inference call, non-empty output); every
downloaded model SHA-256-checked before load.

**Update 2026-11-11 (read the audit addendum of that date before trusting the Phase 2 status line above):** local
inference **is** wired into `:app` (Models → Chat, `LocalModelRuntime`), `:app` is minSdk 28, and the JNI shim was
changed (prompt decoded in `n_batch` pieces — a prompt over 512 tokens aborted the process —, stop, trained-context
clamp, load-error detail). The app's real import → chat chain was run on a Linux host against the real llama.cpp
(`core-llm-local-android/scripts/host-chat-flow.sh`); it has still never run on a device. Device steps:
`docs/ON_DEVICE_GGUF_CHECKLIST.md`.

---

##### Phase 3 — Prompt Templates + Skill Builder
**Status:** IN PROGRESS — JVM half `core-templates` and Room storage `core-templates-android` done (9 Robolectric tests; never run on a device). Pickers, fill-in form and chat-screen skill application NOT STARTED (need `:app` UI). `Skill` kept separate from `Persona` (see addenda).
**Branch:** `feature/phase-3-templates-skills`
**Depends on:** Phase 1

Adds a user-facing prompt template library (`PromptTemplate`: named
`{{variable}}`-slotted reusable prompts, ~20 bundled across
coding/writing/analysis/creative categories) and a "Skill" concept
(`Skill`: name, description, system prompt, optional preferred
provider/model, ~5 bundled — Code Expert, Concise Assistant, Socratic
Teacher, Creative Writer, Research Analyst), both Room-backed, both
surfaced as bottom-sheet pickers in chat.

**Flag on the "Skill" entity, not in the original draft:** this repo
already ships a real, IMPLEMENTED `Persona`/`StyleProfile`/`PersonaManager`
stack (CAP-005, `core-agent`/`core-llm`) whose whole job is "a named,
reusable behavioral/style profile that contributes to
`LlmRequest.systemPrompt`" — the same job the proposed `Skill` entity
describes, down to the "system prompt + optional provider/model
preference" shape. Shipping `Skill` as a brand-new, parallel Room entity
risks exactly the "second, competing model manager concept" this
codebase's own doc comments (`ModelRouter`, `AiProviderSelector`) already
name and avoid elsewhere. Phase 3 should scope, up front, whether `Skill`
is genuinely a new concept (e.g. it needs Room persistence + a picker UI
`Persona` doesn't have today) or whether it's better built as **the UI/
Room-backed surface for the existing `Persona` type**, extended with the
two fields it's missing (`preferredProviderType`, `preferredModel`) rather
than a duplicate type with its own storage and its own drift risk from
`Persona` over time. This is a real design decision for that phase, not
one this section resolves.

**Acceptance:** bundled templates/skills seeded on first launch;
`{{var}}` slots expand to a fill-in form before send; user-created
templates/skills persist; an applied skill injects its system prompt on
every request; `./gradlew test` passes with no regressions.

---

##### Phase 4 — Voice Input/Output + Web Search
**Status:** ON DISK — web search (`core-websearch`, `ChatSession` toggle) and voice logic (`core-voice`) JVM-tested; `core-voice-android` wrappers and `:app` toolbar/mic/speak/Settings glue UNBUILT (no Android SDK) and never run on a device. See the 2026-10-09b/c audit addenda.
**Branch:** `feature/phase-4-voice-websearch`
**Depends on:** Phase 2, Phase 3

New `core-voice` module: `SpeechRecognizer`-based STT (on-device, works
offline with a local model active) and `TextToSpeech`-based TTS
(auto-speak/tap-to-speak/off, system voices only — no voice cloning; see
Out of scope). Optional, off-by-default web search: a chat-toolbar
toggle sends the query to a search API (Brave Search primary, SerpAPI
fallback), injecting the top results as system context before the LLM
call, reusing `core-remote`'s existing `JdkHttpTransport` rather than a
new HTTP client, with the API key stored in the same `SecretsVault` as LLM
keys.

**Acceptance:** mic button transcribes into the input field; responses
can be spoken aloud; web search is verified against a mock search server
in tests (same pattern as this repo's existing provider tests, never a
live API); every voice feature degrades to silent/no-crash on permission
denial.

---

##### Phase 5 — Document Q&A (RAG)
**Status:** IN PROGRESS — JVM slice `core-rag` (chunker, cosine store, `FileVectorStore`, `DocumentRetriever`, strict plain-text loader, `ChatSession` `documents` param) and the `LocalEmbedder` seam are JVM-tested with FAKE embedders only (2026-10-09i–k). `LlamaCppEmbeddingBackend` (JNI, `core-llm-local-android`): the native shim is RUNTIME VERIFIED on a host with a real model (nomic-embed-text-v1.5 Q4_K_M, 768-dim, 2026-10-09o); the Kotlin wrapper was also compiled unmodified with the project's Kotlin compiler and run on the host (it uses no Android API; 2026-10-09q), but the Android library build and any device run are unverified. Retrieval was measured with the real model on 8 documents / 50 questions (2026-10-09u, harness in `core-llm-local-android/scripts/host-rag-eval/`; it corrects the smaller 2026-10-09r check): roughly tied with a word-overlap baseline at 128/256-word chunks, worse at the 512-word default, and the default `minScore` of 0.2 filters nothing with this model. PDF text: the platform `PdfRenderer` exposes `getTextContents()` only on newer Android (present in the Android 15 framework build, absent in Android 14; device/extension availability unverified, 2026-10-09s). Since then (PR #162/#163): `core-rag-android` (opt-in, minSdk 26) adds `RoomVectorStore` (Room, schema v1 exported) and `PdfBoxTextExtractor` (pdfbox-android 2.0.27.0, Apache-2.0; text only, no OCR, encrypted PDFs refused), 10 Robolectric tests; PDF extraction was exercised only on a synthetic PDF. `:app` has `DocumentRuntime` and an Attach button wired in `ChatScreen`/`ChatViewModel`, `:app:assembleDebug` verified, and `:app` is minSdk 28 since PR #166, so it can depend on the embedder module. The embedder download flow is now built (2026-10-11, see the 2026-10-09za addendum): `ModelRepository.install` + pinned `EmbeddingModelCatalog` entry (nomic-embed-text-v1.5 Q4_K_M, ~84 MB, not the ~270 MB the roadmap guessed) in `core-llm-local`, `DocumentRuntime` loading the verified model into `LocalEmbedder`, and a Download button on the chat screen. It COMPILES and the JVM parts are tested, but the native model load inside the app and the whole flow have never run on a device. Still missing: a real embedder inside `:app`, a grounded-answer test with a real chat model plus embedder, real-world/scanned PDFs, any device run. See the 2026-10-09m reconciliation and the 2026-10-09n review fixes (use-after-free, model-own pooling, nomic query/document prefixes).
**Branch:** `feature/phase-5-document-rag`
**Depends on:** Phase 2

Drop a PDF/plain-text/Markdown file into a conversation and ask questions
about it: fixed-size chunking (512 tokens, 64 overlap), on-device
embedding via a small dedicated model (e.g. `nomic-embed-text` GGUF,
~270MB, loaded separately from the chat model), Room storage with a float
blob column and Kotlin-side cosine similarity (no SQLite vector extension
needed at this scale). PDF via Android's built-in `PdfRenderer` (no
third-party lib); DOCX/EPUB explicitly deferred (would need Apache POI or
similar, +5MB+). **Same app-size consideration as Phase 2's embedding
model applies here** — see that phase's note; the two downloadable-model
concerns (chat model, embedding model) should share one download/storage
strategy rather than each phase inventing its own.

**Acceptance:** a PDF can be attached; answers are grounded in its
content, verified against a known document + known Q&A pairs; the
embedding model downloads independently of chat models.

---

##### Phase 6 — Subscription Accounts (BYOK Alternative)
**Decision (2026-10-08):** Option A, standalone — a Play subscription unlocks a "Pro" tier on top of BYOK (local-model downloads, document RAG, extended templates/skills). No key substitution, no backend. JVM slice `core-billing` done; Play Billing Library glue + UI NOT STARTED.
**Status:** IN PROGRESS (JVM slice only) — scoping requested by the owner 2026-10-08
(off the Social-Engineer Toolkit/Settings screenshots asking for "login for
subscriptions, not just API keys"); no code written for this phase.
**Branch:** `feature/phase-6-subscriptions` (not yet created)
**Depends on:** Phase 1 (cloud providers — a subscription is a second,
parallel way to reach the same `LlmProvider` call sites Phase 1 already
wires)

**Note on numbering:** this is the Consumer Product Roadmap's own Phase 6,
unrelated to `docs/ARCHITECTURE.md` §8's "Phase 3 / Phase 4 / Phase 6" label
for the companion-APK work — that numbering comes from a different, older
phase scheme for the companion app fleet. Don't conflate the two.

Today `core-config.SecretsVault`/`SettingsScreen` only support BYOK: the user
supplies their own Anthropic/OpenAI/Google/Groq key, stored in
`KeystoreSecretsVault`. "Login for subscriptions" means an account the user
signs into that entitles them to use the app without supplying their own
key, metered against a paid plan — a different model entirely. **This is new
product infrastructure, not a UI change**: nothing resembling an account
system, payment processor, or token-proxy server exists anywhere in this
25-module codebase today. An earlier draft of this roadmap named exactly
this ("Subscription / proxy backend") as out of scope — see the correction
to that table below.

Two real shapes, not mutually exclusive, with very different engineering
cost:

**Option A — Google Play Billing only.** Subscriptions sold entirely through
the Play Store; entitlement checked on-device via the Play Billing Library
(`purchaseState`, `acknowledgePurchase`). No login, no payment processor of
our own — Google is both the identity provider (the signed-in Play account)
and the processor. A new `core-billing` module would query entitlement and,
if granted, substitute a server-held key for the user's own BYOK key — which
immediately raises the problem this option alone doesn't solve: **a
server-held key still has to live somewhere the client can reach it**,
meaning either (a) a backend anyway, purely as a key-vending/LLM-proxy
endpoint (so a raw provider key is never embedded in or fetched
unauthenticated into the APK), or (b) accepting a shared production key
baked into the client, which is not a real security posture. Option A alone
avoids building our own login/identity system (Play already provides that);
it does not by itself avoid needing a backend if the product promise is
"subscribe and the app just works without your own key."

**Option B — Full account system + LLM-proxy backend.** Email/password or
OAuth (Google/Apple Sign-In) login against a server we run; that server
holds the real provider API keys, meters usage per account/plan, and proxies
chat requests (`LlmProvider`'s existing request/response shapes could be
reused as the wire format, since the client already speaks them). Payment
via Play Billing (mobile) and/or Stripe (if a web account-management surface
is ever wanted). This is the only option that actually delivers "log in, no
API key needed, works across devices" — and it is real, multi-week
infrastructure: an auth provider, an accounts/entitlements database, a
metering/rate-limit layer, and a proxy service deployed and operated
somewhere with its own on-call/security surface (it would hold every
subscriber's effective LLM spend behind one set of provider keys — a
meaningfully higher-value attack target than today's per-user BYOK vault).
None of this exists in `core-*` today; it would not live in this Gradle
project at all except for the client-side login/billing UI and the
proxy-aware `LlmProvider` implementation that talks to it.

**Recommendation:** don't start Option A's entitlement-check code until one
explicit decision is made up front — either (i) ship Option A standalone,
gating something Play Billing alone can gate with no key substitution at all
(e.g. a usage ceiling raise on BYOK, or Phase 2's heavier local-model
downloads), or (ii) commit to also building Option B's proxy backend, with
Option A's entitlement check becoming one input to it. Discovering "where
does the server key live" only after Option A ships is the failure mode to
avoid. This is a product/business decision this roadmap can describe but not
make.

**Acceptance:** not yet defined — to be written against whichever option is
chosen, per this roadmap's own precedent of scoping each phase against the
actual codebase before implementing, not in advance of that choice.

---

##### Out of scope (explicitly excluded)

| Feature | Reason |
|---|---|
| Character cards / roleplay personas | Different product identity; not this app |
| Voice cloning | Needs a separate ML pipeline with no hook in this stack today |
| On-device image generation | Separate diffusion runtime; scope creep |
| Benchmark leaderboard UI | Not relevant to this project's scope |
| NPU-specific kernels beyond OpenCL/Vulkan | Needs vendor-specific SDKs; deferred |
| PR auto-generation for this roadmap's phases | Disabled — see Workflow rules above |

**Correction (2026-10-08):** "Subscription / proxy backend" was listed here
as out of scope in an earlier draft. It has since been scoped as **Phase 6**
above, at the owner's request — removed from this table because it is no
longer excluded, only not-yet-started pending the Option A/B decision that
phase describes. Don't re-add it here without re-removing Phase 6.

**Note on this table, not in the original draft:** the earlier version of
this section named specific third-party products in a couple of these
rows (a roleplay-persona app, a named voice-cloning project, a
benchmark-leaderboard project) that appear nowhere else in this repo's
docs or history — there's no way to verify from this codebase whether
those were actually evaluated and rejected for this project, or carried
over from an unrelated template. The exclusions themselves are harmless
either way (excluding an unverified feature is a safe default), so they're
kept above in genericized form; don't cite the removed product names as if
this project had specifically evaluated them.

---

##### Current module inventory (originally verified 2026-09-29; **stale — see 2026-10-15 banner at top**)

The table below is kept for historical orientation. Do not treat its module
count or `:app` status as current. Re-read `settings.gradle.kts` and the
2026-10-15 banner. Android modules are opt-in via `includeAndroid=true`
(CI APK/emulator workflows pass `-PincludeAndroid=true`).

| Module | Type | Status |
|---|---|---|
| core-agent | JVM | IMPLEMENTED |
| core-llm | JVM | IMPLEMENTED |
| core-security | JVM | IMPLEMENTED |
| core-config | JVM | IMPLEMENTED |
| core-remote | JVM | IMPLEMENTED |
| core-build | JVM | IMPLEMENTED |
| core-tools-android | JVM | IMPLEMENTED (stubs) |
| core-shell | JVM | IMPLEMENTED |
| core-apk-lifecycle | JVM | IMPLEMENTED (stubs) |
| core-root | JVM | IMPLEMENTED (stubs) |
| core-termux | JVM | IMPLEMENTED |
| core-llm-anthropic | JVM | IMPLEMENTED |
| core-llm-openai | JVM | IMPLEMENTED |
| core-llm-factory | JVM | IMPLEMENTED |
| core-build-local | JVM | IMPLEMENTED |
| core-build-remote | JVM | IMPLEMENTED |
| core-mcp | JVM | IMPLEMENTED |
| core-integration-tests | JVM (test-only) | IMPLEMENTED |
| cli | JVM | IMPLEMENTED |
| core-prompt-regen | JVM | IMPLEMENTED |
| core-tools-metasploit | JVM | IMPLEMENTED |
| core-tools-setoolkit | JVM | IMPLEMENTED |
| core-hackerai | JVM | IMPLEMENTED |
| core-pentest-swarm | JVM | IMPLEMENTED |
| core-rootforge | JVM | IMPLEMENTED (passive operations only; 2026-10-07) |
| app | Android | ON DISK, opt-in via includeAndroid (assembleDebug verified 2026-10-07, re-verified 2026-10-09t with a clean full `test` run across all Android modules; never run on a device) |
| core-llm-google | JVM | IMPLEMENTED (mock-tested, not live-verified) |
| core-llm-groq | JVM | IMPLEMENTED (mock-tested, not live-verified) |
| core-conversations | Android (Room) | ON DISK, opt-in (8 Robolectric tests pass; never run on a device) |
| core-llm-local | JVM (backend seam) | IMPLEMENTED (JVM slice, fake-backend tested; no llama.cpp/JNI/NDK) |
| core-voice | Android | PLANNED (Phase 4) |

**Correction to earlier drafts of this table:** the 2026-09-14 draft
labeled itself "current" while omitting five modules that existed then
(`core-llm-factory`, `core-mcp`, `core-integration-tests`, `cli`,
`core-prompt-regen`). Its corrected form was then itself left to age. The
table above (2026-09-29) adds the four security-tooling modules built since
(`core-tools-metasploit`, `core-tools-setoolkit`, `core-hackerai`,
`core-pentest-swarm`, all in `settings.gradle.kts`) and re-classifies `app`
from PLANNED to ON DISK, EXCLUDED — it now holds real Kotlin/Compose/Hilt
source but is still not in the build and has never been build-verified here.
Re-verify against `settings.gradle.kts` before trusting this table further
into the future, per this file's own standing rule.

---

#### RootForge OS (external node — NOT a companion)

`core-rootforge` (2026-10-07) lets DCA optionally ask an independently installed RootForge
OS machine questions (capabilities, attached adb/fastboot devices). RootForge is an
independent product: it is **exempt from the companion `DependencyGuard`** and from
the AIDL/signature-permission / shared-signing-key model — never add any of those
to it. Live APK path on *their* `main` is already Messenger + shared JSON
(`docs/DROIDCOMMAND_INTEGRATION.md` in `rootforge-os`, action
`ai.rootforge.os.action.BRIDGE`, `protocol_major` 1). This repo still only
speaks the SSH fallback. Read `docs/ROOTFORGE_INTEGRATION.md` and
`docs/FLEET_CONTROL.md` before touching the module. Only passive reads exist
here; flashing, restore, builds, jobs and terminals are deliberately absent
until RootForge repairs the gates listed there.

#### Companion APK Integration

DCA integrates with companion APKs via Android Bound Services:

- **HackerAI companion** (`HackerAI-Commander/android/`) — exposes HackerAI's agent
  orchestration, skill catalog, and finding validation via `IHackerAIService`
- **Pentest-Swarm companion** (`Pentest-Swarm-AI/android/`) — exposes the Go
  pentestswarm binary's campaign/chain/playbook capabilities via
  `IPentestSwarmService`
- **EDL-Commander companion** (`Victorious93/EDL-Commander`, PLANNED) —
  Sahara/Firehose over AIDL + same-signing + DependencyGuard. Package
  `ai.edlcommander.companion`. AIDL is `IEdlCompanion` under
  `ai.edlcommander.companion.aidl`;
  bind action `ai.edlcommander.companion.BIND`; hub `uses-permission`
  `ai.edlcommander.companion.permission.BIND_COMPANION`. Do not invent
  `IEDLCommanderService`. Not a host tool. Never device-verified.

**For session orientation on the full integration protocol**, read
`COMPANION_PROTOCOL.md` at the repo root before modifying AIDL contracts,
adding companion capabilities, or working on the modules below.

**Modules involved (all verified 2026-09-29):**

| Module | Location | Type | Status |
|---|---|---|---|
| `core-hackerai` | `droidcommand-AI/core-hackerai/` | JVM | IMPLEMENTED |
| `core-pentest-swarm` | `droidcommand-AI/core-pentest-swarm/` | JVM | IMPLEMENTED |
| `core-companion` | `droidcommand-AI/core-companion/` | Android (excluded from build) | IMPLEMENTED (source only) |
| HackerAI companion APK | `HackerAI-Commander/android/` | Android standalone | IMPLEMENTED (source only) |
| Pentest-Swarm companion APK | `Pentest-Swarm-AI/android/` | Android standalone | IMPLEMENTED (source only) |
| EDL-Commander companion APK | `Victorious93/EDL-Commander` | Android standalone | PLANNED (`applicationId` `ai.edlcommander.companion`; `IEdlCompanion` AIDL copied here; never device-bound) |

**Critical rule — AIDL sync**: The AIDL files in each companion repo are
copies of the canonical files in `core-companion/src/main/aidl/`. A diverged
copy causes a `RemoteException: Binder interface mismatch` at runtime with no
compile-time warning. Always update all three locations together. Details in
`COMPANION_PROTOCOL.md` § "AIDL Contract Sync Rule".

#### Victorious's standing rules (apply to every change)
- Work on a branch and open a PR. Never push to `main`.
- Never merge a PR, and never ask to merge one, until every test/check on the PR passes.
- **Always open a PR, then merge when green (Victorious, 2026-11-21):** open a PR for every push ("Always open pr") — don't ask
  first — watch it, and merge it yourself as soon as every check on its head commit has passed — don't ask again. If
  any check is failing, pending, cancelled or missing, don't merge; say which one (a job skipped by its own `if:`, such as
  the release-only jobs, is not a failure, but confirm that from the workflow). Nothing is pushed to `main` directly.
  This replaces the older "open a PR only when asked" wording in the Consumer Roadmap workflow rules below.
- Never commit secrets (API keys, tokens, keystore passwords, `.env` files, credentials).
- Don't claim something works unless it was actually tested; say what was and wasn't run.

#### Standing documentation rule

Whenever you add a feature, add new code, or merge a PR that changes behavior in this repo, you MUST:

1. Update this repo's README to mirror the change, so a reader knows what the project does now.
2. Record the change for the Fleet Guide handbook (the offline fleet to-do manual maintained by the Fleet Guide bot), so the handbook stays current.

Shared fleet standard: [victorious-fleet CLAUDE.md](https://github.com/Victorious93/victorious-fleet/blob/main/CLAUDE.md) and [fleet-manifest ROADMAP.md](https://github.com/Victorious93/fleet-manifest/blob/main/ROADMAP.md).

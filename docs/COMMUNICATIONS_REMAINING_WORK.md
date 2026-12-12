# Victorious Framework — communications remaining work

Updated 2026-11-30. Maintainer: Victorious. This is a cross-repository handoff, not a claim of release readiness. Read [integration report](COMMUNICATIONS_INTEGRATION_REPORT.md) and [companion protocol](COMPANION_COMMS.md) first; inspect current main and open PRs before starting any item.

## Existing baseline

- DroidCommand-AI #369/#371: conversation-specific grants and draft review queue; #376/#383: reviewed media handoff and authorized nested folders.
- VictorSMS #48 and subsequent MMS work: native owner-reviewed carrier MMS drafts; VictorBots #22/#23: scoped folder navigation and attachment selection. Historical merge reports should be checked against GitHub before relying on them.
- Current integration report records 196 communications and 93 fleet-messenger tests passing at b0c3a08a; not rerun for this document.
- Synthetic scheduler tests already covered 20/50/100 conversations with isolated memory and ordering. Real model and device load remain unverified.
- Existing media handoff accepts one bounded attachment (128 KiB, JPEG/PNG/GIF/AMR/MP3/MP4 audio); no confirmed carrier delivery. Voice messages require an existing audio file.

## Remaining implementation checklist (priority order)

### P0 — isolated archive-draft acceptance

**NOT RUN (2026-12-12).** The [VictorBots acceptance runbook](https://github.com/Victorious93/VictorBots/blob/main/docs/FLEET_NO_SEND_SMOKE.md) is the controlling test procedure. It uses a synthetic saved archive, not live SMS or VictorSMS #70. The existing `fleetHostedTest` flavor compiles the shared application; excluding Shizuku and selecting x86_64 does not make that output eligible.

- [ ] Separate the actual post-#409 archive-draft path from the broad build before assembling anything. Start at `CompanionCommsService` (inbound caller identity), the grant and receipt checks in `CommsBroker`, and `VictorSmsCommsBackend` (outbound archive handoff). Preserve the existing package, certificate and owner-pairing checks on both channels. Do not replace the broker with a simulated success response.
- [ ] Limit the VictorBots-facing fixture to the [manual archive chooser](https://github.com/Victorious93/VictorBots/blob/b46e31ea343277d6bcf6cf5757dffd9a09684b47/app/src/main/java/com/victorious/bots/MoreScreens.java#L778-L797) and the [explicit draft submission and separate status lookup](https://github.com/Victorious93/VictorBots/blob/b46e31ea343277d6bcf6cf5757dffd9a09684b47/app/src/main/java/com/victorious/bots/TextReviewRequest.java#L27-L77): discovery, `communications.list_conversations`, `communications.create_draft` and `communications.get_delivery_status`. **Write without AI** does not call transcript read, search, or AI. It doesn't use a generic broker `receipt` task for draft submission or status. The list screen's [follow-up helper](https://github.com/Victorious93/VictorBots/blob/b46e31ea343277d6bcf6cf5757dffd9a09684b47/app/src/main/java/com/victorious/bots/CommsFollowUp.java#L20-L40) would ask for a receipt only if the list reported `running`; verify that the isolated list remains synchronous rather than exposing a general receipt route.
- [ ] Keep [VictorSMS's real probe, archive list and draft routes](https://github.com/Victorious93/droidcommand-AI/blob/fe7c74307320b4494d53876c70dc86cf6770480f/core-communications/src/main/kotlin/ai/droidcommand/communications/VictorSmsBackend.kt#L23-L38) as the receiver-facing boundary: `comms.capabilities`, `comms.conversations.list`, `message.draft.from_archive` and `message.draft.status`. Keep the existing owner pairing and read grant for cached status. Do not carry `communications.send_sms` into the fixture just because the broad backend currently routes it through the same handoff helper.
- **Extracted on this branch:** `ArchiveDraftReceipt.java` contains production draft-ID matching and review state translation with only a Java standard-library dependency. The existing backend delegates to it without changing wire fields or authorization. The standalone `ArchiveDraftReceiptChecks` ran 18 cases; this does not build the Kotlin broker, include the app transport, or establish package isolation. Next narrow the archive handoff and consent adapters before any Android fixture build.
- **Route table tested in isolation:** `DraftOnlyArchiveRoute` maps the exact VictorBots discovery/list/stage/status requests to the four receiver operations above and refuses all other requests. The standalone JVM check covers missing, malformed and out-of-scope names. This is not yet a transport or authorization decision; the isolated entry point must call it after verifying the caller and before invoking the narrow, consent-checked transport.
- **Narrow dispatch seam tested:** `DraftOnlyArchiveDispatch` exposes only these four port methods. For each supported request it passes the same immutable arguments to a fresh grant check and to at most one port method; a refusal leaves the port uncalled. The 13 JVM checks use synthetic callbacks and exercise a revocation between requests. The production identity, grant store, and real VictorSMS transport are not bound to this seam yet.
- **Shared grant matcher extracted on this branch:** the existing `Authorizer` delegates caller, bot, target, expiry, revocation, and one-time-use checks to dependency-free `OwnerGrantScope`. Its tests cover the exact expiry boundary and a target outside the grant. It does not select operation permissions, change discovery behavior, or grant access. The isolated status adapter still has to resolve a draft to its exact target before evaluating a scoped read grant.
- **Exact review target tested:** `DraftOnlyReviewTarget` reserves one draft per isolated run, retains only the caller, draft ID and opaque conversation scope, and unlocks status only after the trusted receiver returns the exact `received` receipt. The tested dispatch denies status when the caller keeps a grant to a different conversation. An uncertain stage consumes its slot rather than retrying. No Android binder, on-device consent check or real receiver was run.
- **Inbound pairing gate tested:** `DraftOnlyPairedCaller` accepts only the sole VictorBots package resolved from the framework-provided UID and its one current installed signer. The enabled owner pairing is checked on every request before the separate operation grant. Confirmed in 13 standalone JVM checks, including changed signer and revoked pairing. The installed-package and owner-pairing adapters are still synthetic in this check, not an Android entry point.
- [ ] The existing Gradle packages are not the isolation boundary: `:core-communications` depends on the agent and security projects, the mixed capability catalogue includes send, and `:core-fleet-messenger` brings a wider project transitively. Extract only the shared, required draft, consent and identity logic into a narrow dependency set, then connect it to a separate limited Android entry point. Do not inherit the regular app sources, package the generic operation catalogue, include privileged control or real send backends, or rely on a flag to disable them at runtime.
- [ ] Before any device run, prove the exact artifact’s merged manifest, packaged classes/dependencies and allowed operations match the narrow set. Keep package and signer verification intact; a new suffix or signer is not a workaround. Bind the evidence to one exact CI commit, run and digest. Any signer plan must use already authorized test identity or stop for owner review.
- [ ] Using only the reviewed synthetic archive, verify one draft, exact correlated `owner_declined`, explicit `delivery_confirmed: false`, zero delivery callbacks and denial after revocation. Do not start the separate hosted emulator or reopen its declined file picker. A source audit, simulated wire test or launch is not this acceptance result.

### P0 — generated audio (DroidCommand-AI, VictorSMS, VictorBots)
- [ ] Inspect existing system/neural TTS and policy routing. Add a bounded synthesis-to-file/bytes path, using supported audio encoding and explicit provider selection; never silently send private text to a cloud service.
- [ ] Bind generated audio, transcript, conversation, actor and recipient to a review request. Preview/play, decline, regenerate and approve; changes invalidate approval.
  - **Update 2026-12-08:** #402 added the bounded, listen-only `LocalVoicePreview` (on-device neural voice, 128 KiB cap, no fallback to system or network voice). The voice preview review screen (branch `feat/voice-preview-review-screen`) connects it: from Advanced → Communications → a pending reply draft → **Review voice preview**. It plays the preview and offers Decline, Regenerate and Approve. The preview is bound to draft id, transcript, conversation, actor and recipient (recipient only when VictorSMS verifies it); a change to any of them, or a regenerate, clears the decision. **Approve is a local note only: nothing is sent and the draft stays a draft.** JVM unit tests cover the review state. Not tried on a device. Still open: attaching an approved voice preview to the reviewed MMS draft path (WAV is deliberately not accepted by the existing MMS handoff), expiry, and the revocation/duplicate-request tests below.
- [ ] Reuse reviewed MMS draft transport; enforce actual format/size validation, expiry, cancellation and cleanup. VictorSMS resolves recipient and SIM and requires owner submission. Never claim delivery from draft creation.
- [ ] Add tests for revocation during synthesis, invalid audio, oversize, provider failure, changed recipient, duplicate request and rejected approval.
  - **Progress 2026-12-11 (`auto/voice-review-failure-tests`):** `VoicePreviewReviewFailureTest` (core-voice, JVM, synthetic) covers every `Rejected` reason leaving no preview/approval, an approval tapped mid-generation not surviving, cancellation after approval, duplicate approve/decline, decline-then-regenerate, and changed recipient/draft id. Builder-level invalid audio, oversize, cancel and thrown synthesis were already in `LocalVoicePreviewTest`. Still open: revocation of the conversation grant during synthesis (needs the app/ViewModel layer), the MMS draft path, and expiry. Test-only; no behaviour changed; not run on a device. The box stays unchecked.

### P0 — durable recovery and scoped media (DroidCommand-AI, VictorBots, File-Manager)
- [ ] Inspect existing receipt/outbox persistence; close restart gaps in attachment requests and reconcile uncertain acknowledgements without duplicate sends.
- [ ] Complete File-Manager external-node integration with owner-picked SAF references, exact conversation/bot scopes, metadata-only navigation, preview and revocation. Do not widen Android storage permissions or expose raw paths.
- [ ] Verify grant expiry/release, shared URI ownership, nested-folder containment, recipient changes and process death. Avoid releasing grants owned by unrelated features.
- [ ] Keep attachment payloads private; no public hosting workaround.

### P1 — reliable conversation management
- [ ] Connect live incoming events to the existing draft scheduler where not already wired; bounded queues, debounce, per-conversation ordering, isolated context, cancellation, backpressure and emergency stop.
- [ ] Verify persistent deduplication, restart recovery, rate limits, audit records and uncertain outcomes. No automatic outbound sending.
- [ ] Run real-model load tests for at least 20 concurrent conversations; measure latency, memory, battery and fairness; retain synthetic 20/50/100 regression coverage.

### P1 — supported providers and unified inbox (VictorSMS)
- [ ] Audit native SMS/MMS, email and supported provider capabilities; implement missing official integrations with account-specific permissions, secure credentials and review.
- [ ] Add import/handoff workflow for unsupported services. TextNow live automation is not supported without an authorized API; obtain a redacted export for parser testing.
- [ ] Review provider-specific size limits, multi-SIM behavior, delivery status and retry rules; never bypass provider controls.

### P1 — VictorLinux coordination
- [ ] Inspect VictorLinux separately; integrate paired node discovery, conversation/draft queue status, policy-aware local/PC inference and optional TTS.
- [ ] Provide centralized dashboard, per-device capability/permission visibility, cancellation, offline recovery and audit. Owner approval remains enforced at the sending device.
- [ ] Test disconnection, stale permissions, duplicate requests and cross-device isolation.

### P2 — additional gaps to audit against current code
- [ ] Semantic archive retrieval, follow-up reminders, important-message flags, at-rest protection, style profile preview/backup, per-bot model/voice selection, scheduling and translation.
- [ ] Calls and media understanding: document platform limitations; do not claim interactive cellular AI calling without a supported audio route.
- [ ] Update manuals, screenshots and fleet guide after verified implementation.

## Release gates
- [ ] Pair real Android devices and exercise discovery, grants, folder selection, preview, draft approval/decline, emergency stop and revocation.
- [ ] Test actual carrier MMS with a consenting test recipient, default SMS role, multi-SIM and failure/recovery; distinguish draft receipt from delivery.
- [ ] Test real models and VictorLinux connectivity; record device/OS/build, test commands, logs and limitations.
- [ ] Build and verify APKs, signing and checksums; record exact tested commits.

## Contributor rules
Central DroidCommand-AI policy, individually revocable grants, explicit outbound review, fail-closed authorization, audit-before-act, no unattended sending, no unofficial provider bypasses. Preserve existing functionality. Inspect actual code and repository instructions, avoid duplicate PRs, use feature branches and regression tests. Merge only exact mergeable heads with applicable CI green and documented release-only skips. Never force push or bypass checks. Update this checklist with PR links and evidence; distinguish implemented, built, synthetic-tested and physical-device-verified. Do not mark the overall project complete until all required gates pass.

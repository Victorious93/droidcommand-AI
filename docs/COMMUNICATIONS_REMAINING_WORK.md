# Victorious Framework — communications remaining work

Updated 2026-12-12. Maintainer: Victorious. This is a cross-repository handoff, not a claim of release readiness. Read [integration report](COMMUNICATIONS_INTEGRATION_REPORT.md) and [companion protocol](COMPANION_COMMS.md) first; inspect current main and open PRs before starting any item.

## Existing baseline

- DroidCommand-AI #369/#371: conversation-specific grants and draft review queue; #376/#383: reviewed media handoff and authorized nested folders.
- VictorSMS #48 and subsequent MMS work: native owner-reviewed carrier MMS drafts; VictorBots #22/#23: scoped folder navigation and attachment selection. Historical merge reports should be checked against GitHub before relying on them.
- Current integration report records 196 communications and 93 fleet-messenger tests passing at b0c3a08a; not rerun for this document.
- Synthetic scheduler tests already covered 20/50/100 conversations with isolated memory and ordering. Real model and device load remain unverified.
- Existing media handoff accepts one bounded attachment (128 KiB, JPEG/PNG/GIF/AMR/MP3/MP4 audio); no confirmed carrier delivery. Voice messages require an existing audio file.

## Remaining implementation checklist (priority order)

### P0 — generated audio (DroidCommand-AI, VictorSMS, VictorBots)
- [ ] Inspect existing system/neural TTS and policy routing. Add a bounded synthesis-to-file/bytes path, using supported audio encoding and explicit provider selection; never silently send private text to a cloud service.
- [ ] Bind generated audio, transcript, conversation, actor and recipient to a review request. Preview/play, decline, regenerate and approve; changes invalidate approval.
  - **Update 2026-12-08:** #402 added the bounded, listen-only `LocalVoicePreview` (on-device neural voice, 128 KiB cap, no fallback to system or network voice). The voice preview review screen (branch `feat/voice-preview-review-screen`) connects it: from Advanced → Communications → a pending reply draft → **Review voice preview**. It plays the preview and offers Decline, Regenerate and Approve. The preview is bound to draft id, transcript, conversation, actor and recipient (recipient only when VictorSMS verifies it); a change to any of them, or a regenerate, clears the decision. **Approve is a local note only: nothing is sent and the draft stays a draft.** JVM unit tests cover the review state. Not tried on a device. Still open: attaching an approved voice preview to the reviewed MMS draft path (WAV is deliberately not accepted by the existing MMS handoff). Expiry and revocation during synthesis are covered by the 2026-12-12 update below.
- [ ] Reuse reviewed MMS draft transport; enforce actual format/size validation, expiry, cancellation and cleanup. VictorSMS resolves recipient and SIM and requires owner submission. Never claim delivery from draft creation.
- [ ] Add tests for revocation during synthesis, invalid audio, oversize, provider failure, changed recipient, duplicate request and rejected approval.
  - **Progress 2026-12-11 (`auto/voice-review-failure-tests`):** `VoicePreviewReviewFailureTest` (core-voice, JVM, synthetic) covers every `Rejected` reason leaving no preview/approval, an approval tapped mid-generation not surviving, cancellation after approval, duplicate approve/decline, decline-then-regenerate, and changed recipient/draft id. Builder-level invalid audio, oversize, cancel and thrown synthesis were already in `LocalVoicePreviewTest`. Still open: revocation of the conversation grant during synthesis (needs the app/ViewModel layer), the MMS draft path, and expiry.
  - **Update 2026-12-12 (branch `feat/voice-preview-expiry`):** Expiry: a generated voice preview, and any approval of it, now expires 5 minutes after it was generated (the longest lifetime a communications request may carry). The clock is injectable for tests; at and after the limit the preview is dropped, playback refuses it, approve is refused with a plain message, and the review screen shows it as expired. Regenerate makes a fresh preview with a fresh expiry. Revocation: `VoicePreviewReviewSession` (app, used by `VoicePreviewReviewViewModel`) now checks that the draft is still pending and that drafts are still switched on for its conversation before generating, when generation finishes, and before approve, play or the once-a-second refresh. A preview that finishes after drafts were switched off is discarded with its decision and cannot be approved or played; switching drafts back on does not restore it, only a new generation does. A draft edited or a recipient changed while the voice was working is also dropped. `VoicePreviewReviewExpiryTest` (core-voice) and `VoicePreviewReviewSessionTest` (app) cover this on the JVM with synthetic data. Not run on a device. Still open: attaching an approved voice preview to the reviewed MMS draft path. The checkbox stays unchecked because that MMS item is part of it. Test-only; no behaviour changed; not run on a device. The box stays unchecked.

### P0 — durable recovery and scoped media (DroidCommand-AI, VictorBots, File-Manager)
- [ ] Inspect existing receipt/outbox persistence; close restart gaps in attachment requests and reconcile uncertain acknowledgements without duplicate sends.
  - State file durability (2026-12-14, branch `auto/comms-draft-file-durability`): grants, approvals and receipts were renamed into place without being flushed, so a power cut could keep the rename and lose the contents. The temp file is now synced first (the directory entry is not). An unreadable `drafts.json` was read as empty and then overwritten; it is now moved aside like the other state files, and drafting reads as off. JVM-tested; the flush itself is not testable there and no power cut was tried. Not device-verified.
  - Attachment/MMS/voice review drafts (2026-12-12, after #417): an unknown reservation now stores the deterministic VictorSMS media draft id (`dca-media-…`). A later same-request attempt or receipt lookup asks `message.draft.status` and reports what VictorSMS has. It does not create another review draft and never sends. If the lookup fails, or VictorSMS has no record, the receipt stays `unknown` and the hand-off is not retried. JVM-tested (`MediaDraftRecoveryTest`); **not device-verified**. Approval is still consumed before the reservation is written: a crash in that gap still returns `approval_used` for the same request. `CommsBroker.local()` still mints a new request id on every call (a new request is a new media draft id). Text SMS unknown receipts are not looked up in VictorSMS.
  - Approved send, receipt store unusable (2026-12-15, branch `auto/comms-approved-send-store-failure`): `ApprovedSendStoreFailureTest` pins that a full or unwritable receipt store after owner approval sends nothing and that the same request id then reads `approval_used`; the owner must approve again under a new request id. Tests only, no behaviour change; JVM-tested, not device-verified.
- [ ] Complete File-Manager external-node integration with owner-picked SAF references, exact conversation/bot scopes, metadata-only navigation, preview and revocation. Do not widen Android storage permissions or expose raw paths.
- [ ] Verify grant expiry/release, shared URI ownership, nested-folder containment, recipient changes and process death. Avoid releasing grants owned by unrelated features.
- [ ] Keep attachment payloads private; no public hosting workaround.

### P1 — reliable conversation management
- [ ] Connect live incoming events to the existing draft scheduler where not already wired; bounded queues, debounce, per-conversation ordering, isolated context, cancellation, backpressure and emergency stop.
- [ ] Verify persistent deduplication, restart recovery, rate limits, audit records and uncertain outcomes. No automatic outbound sending.
  - Rate limits (2026-12-12, branch `auto/comms-rate-limit-restart`): the broker's per-minute limit on sends and calls was memory-only, so a restart reset it. It is now restored from the last minute of send/call receipts. Read, draft, write and admin limits are still memory-only. JVM-tested; not device-verified. The rest of this item is still open.
  - Rate limits (2026-12-13, branch `auto/comms-all-rate-limits-restart`): the other limits (read, draft, write, admin, safe) are now restored the same way, from the last minute of non-refused receipts. JVM-tested; not device-verified.
  - Draft inbox retention (2026-12-12, branch `auto/comms-draft-dedup-eviction`): the handled-message list was capped at 5,000 across all conversations, so busy threads could push out a quiet thread's entries and its old messages would be drafted again. The cap is now 1,000 per conversation, and dismissed drafts are dropped before waiting ones. JVM-tested; not device-verified.
  - Approval retention (2026-12-13, branch `auto/comms-approval-retention`): `approvals.json` was never pruned, so every approval request and its summary stayed on disk and the file grew for ever. Items are now forgotten 24 hours after they expire; a forgotten item authorises nothing, and receipts still record what ran. Not device-verified.
  - Receipt store lockout (2026-12-14, branch `auto/comms-read-receipt-retention`): `receipts.json` holds 5,000 entries, reads counted, and nothing was ever removed, so ordinary use would end with every broker request refused for good. When full, read receipts older than 10 minutes are now forgotten; all others are kept. Still open: 5,000 non-read receipts still stop the bridge and no screen resets it (owner decision: how long send/call evidence is kept). JVM-tested; not device-verified.
  - Failed writes (2026-12-14, branch `auto/comms-failed-write-no-authority`): a grant or approval whose save failed stayed live in memory although the call failed, and a release of the emergency stop took effect even when it could not be stored. All three now leave authority as it was. Revoking, denying and engaging still take effect in memory when unsaved; a restart would then read the older file. JVM-tested; not device-verified.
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

# Victorious Fleet — remaining build and verification work

> **Status snapshot:** 2026-11-30. This document tracks the **VictorLinux ↔ DroidCommand-AI ↔ VictorSuite / VictorTasker** workstream, **not every repository in Victorious Framework**.
>
> **Status definitions:** `MERGED` means the named GitHub PR landed; `IMPLEMENTED / UNVERIFIED` means code exists but no cited physical-device result; `TO BUILD` is not implemented or not demonstrated; `VERIFY` requires an actual test. A green CI check is **not** proof that a phone, live ISO, or signed release works.

## Known merged foundations (do not rebuild)

| Component | State | Evidence |
|---|---|---|
| VictorTasker in DroidCommand-AI: saved, ordered, consent-gated workflows and Tasker review trigger | MERGED | [DroidCommand-AI #372](https://github.com/Victorious93/droidcommand-AI/pull/372); [VICTORTASKER.md](VICTORTASKER.md) |
| VictorTasker hourly/daily **review reminders** (not unattended execution) | IMPLEMENTED; device behavior unverified | [VICTORTASKER.md](VICTORTASKER.md) |
| VictorLinux live terminal relay through DroidCommand and VictorSuite's AIDL broker | MERGED; emulator end-to-end check in CI (below); hardware unverified | [DroidCommand-AI #380](https://github.com/Victorious93/droidcommand-AI/pull/380), [FLEET_LIVE_TERMINAL.md](FLEET_LIVE_TERMINAL.md) |
| Phone-side read-only **Check VictorSuite connection** diagnostic | MERGED; device behavior unverified | [DroidCommand-AI #387](https://github.com/Victorious93/droidcommand-AI/pull/387) |
| VictorSuite scoped, caller-aware broker capability reporting | MERGED | [VictorSuite #123](https://github.com/Victorious93/VictorSuite/pull/123) |
| VictorLinux read-only `victor-fleet doctor` | MERGED | [VictorLinux #61](https://github.com/Victorious93/VictorLinux/pull/61) |
| VictorSuite companion manager: verified release lookup, Check All, stable/prerelease selection, interactive install/uninstall, signer pinning | MERGED; release/device behavior unverified | [VictorSuite #119](https://github.com/Victorious93/VictorSuite/pull/119), [#120](https://github.com/Victorious93/VictorSuite/pull/120), [#121](https://github.com/Victorious93/VictorSuite/pull/121), [#122](https://github.com/Victorious93/VictorSuite/pull/122), [#125](https://github.com/Victorious93/VictorSuite/pull/125) |

### Emulator end-to-end check (2026-12-16)

`android-emulator.yml` now builds VictorSuite's debug APK from a pinned commit (job `victorsuite-apk`; no VictorSuite release has the shell broker yet, the newest, v0.118.3.65, predates it) and runs `VictorSuiteLiveShellTest` as step 4 of `scripts/ci/emulator-smoke.sh` on the API 28 x86_64 emulator. It is a mandatory gate. The test:

1. asks VictorSuite's broker before the owner has done anything and expects a refusal with nothing shown or run;
2. turns on **Remote shell access** and trusts DroidCommand AI in VictorSuite's own screen (UiAutomator taps; the screen is opened with a root `am start` because it is not exported);
3. sends a coordinator `terminal_open` one-shot through the real fleet worker (`LiveFeatures`) and `VictorSuiteBrokerClient`, waits for VictorSuite's approval screen, checks it shows the exact command and that nothing ran yet, taps **Allow**, and expects `open` with the approval binding, the output, exit status 0 and `closed`. The command prints `/system/bin/id -u`, which must equal VictorSuite's uid, so it ran inside VictorSuite;
4. sends a second one-shot, taps **Deny**, and expects `denied` with no output and no relay traffic.

Real in this check: both APKs, the binder, VictorSuite's package + certificate pin, owner switch, approval screen and executor. Simulated: the VictorLinux coordinator (an in-test relay) and the owner's taps. This moves the relay to **CI-TESTED (emulator)**. It is **not** HARDWARE-VERIFIED: the P0 phone run below is still the acceptance test.

## Prioritized backlog

### P0 — Finish end-to-end validation on a **real Android phone** (VERIFY; blocker for “done”)

**Run sheet:** [FLEET_PHONE_TEST_CHECKLIST.md](FLEET_PHONE_TEST_CHECKLIST.md) turns this section into numbered steps with a PASS / FAIL / BLOCKED table and a safe-log guide. Checklist written (docs only); **no hardware result yet**.

- [ ] Record the exact VictorLinux commit/build, DroidCommand APK version + SHA-256, VictorSuite APK version + SHA-256, Android API level, device model, signing key/fingerprint and connection type (LAN/VPN).
- [ ] Verify VictorSuite → **Remote shell access** owner switch, **DroidCommand caller certificate pin**, and distinct **Terminal / One-shot** grants; verify the app displays permission-needed on wrong/missing scopes, and that root remains separately disabled unless intentionally granted.
- [ ] Pair DroidCommand's worker to a locally running VictorLinux coordinator; compare the complete TLS fingerprint before confirming. Enable the worker explicitly and run `victor-fleet doctor --device DEVICE_ID`.
- [ ] Execute a harmless command via `victor-fleet exec DEVICE_ID --shell 'printf hello'`; observe a real **on-device approval** dialog, then capture stdout, stderr, real exit status, and the audit trail. Repeat with a nonzero exit status.
- [ ] Test denial, timeout, disconnect/reconnect, app force-stop, service restart, unpair, revoked trust, wrong certificate, disabled worker, and missing/outdated VictorSuite. Confirm **no success without execution or approval**, no fallback to raw `RUN_COMMAND`, no stale “ready” capabilities, and session closure on revoke.
- [ ] Test multiple paired phones / concurrent sessions on supported equipment; ensure session and device IDs cannot be confused.
- [ ] Attach sanitized logs and a compact test matrix (PASS / FAIL / BLOCKED) to the integration issue or PR. **Never commit credentials, pairing secrets, private keys, full personal screen captures or private log contents.**

**Acceptance:** at least one fully traced, owner-approved phone command with verified output/exit code and the negative-path matrix; do not call the system “hardware verified” before this.

### P1 — Companion fork APKs, compatibility and releases (TO BUILD / VERIFY)

**Repository discovery on 2026-11-30:** these seven repos are now *accessible* under `Victorious93`; **their existence does not prove compatible APKs or releases**.

| Fork | Upstream | Remaining verification |
|---|---|---|
| [VictorX11](https://github.com/Victorious93/VictorX11) | termux/termux-x11 | Build/install X11 app, architecture and signature; test desktop session |
| [VictorGUI](https://github.com/Victorious93/VictorGUI) | termux/termux-gui | Android GUI bridge, package/shared-user rules, runtime test |
| [VictorFloat](https://github.com/Victorious93/VictorFloat) | termux/termux-float | Floating terminal, overlay consent, signature compatibility |
| [VictorWidget](https://github.com/Victorious93/VictorWidget) | termux/termux-widget | Shortcut execution, permission boundaries, compatibility |
| [VictorBoot](https://github.com/Victorious93/VictorBoot) | termux/termux-boot | Owner-enabled boot scripts, reboot and battery tests |
| [VictorStyling](https://github.com/Victorious93/VictorStyling) | termux/termux-styling | Fonts/themes, signature and package compatibility |
| [VictorAPI](https://github.com/Victorious93/VictorAPI) | termux/termux-api | **Audit overlap** with bundled VictorSuite API before integration |

- [ ] Audit every fork's actual source, licenses, upstream changes, app ID / `sharedUserId`, target SDK, Android component exports and dependency supply chain.
- [ ] Establish a compatible signing and distribution policy; shared-UID Termux plugins require compatible app signatures. **Do not reuse a mismatched key or disable Android verification.**
- [ ] Add reproducible CI with unit/security checks and produce signed, architecture-appropriate APK(s); publish checksum, provenance and independently verifiable signing certificate fingerprint.
- [ ] Verify VictorSuite's companion manager discovers those **real** GitHub releases and rejects unsigned, incorrect package, unsupported ABI, incomplete, modified and signer-mismatched APKs.
- [ ] Test clean install, upgrade, downgrade refusal, cancellation, uninstall/reinstall pin persistence, split-APK handling where needed, and user confirmation.
- [ ] Add durable/resumable downloads and update-all **only after** release trust and signing are validated. No silent install.

**Acceptance:** at least one companion repo produces a repeatably built, correctly signed, device-tested release compatible with the installed VictorSuite; expand one companion at a time.

### P1 — VictorTasker functionality (TO BUILD; review scheduling already exists)

- [x] Manual 1–32 step workflows and per-step secure executor approvals.
- [x] Opt-in external Tasker/Locale **review request**, never direct command execution.
- [x] Optional hourly/daily WorkManager **reminders** that queue review, **not** unattended actions.
- [x] Workflow edit/reorder and import/export with strict schema/version validation and safe secret handling. **IMPLEMENTED / CI-TESTED** (JVM unit tests; not hardware-verified). See [VICTORTASKER.md](VICTORTASKER.md#edit-reorder-import-and-export).
- [x] Conditions, branches and bounded retries; enforce cancellation, timeouts, idempotency and audit records across every step. **IMPLEMENTED / CI-TESTED** (JVM unit tests; not hardware-verified). See [VICTORTASKER.md](VICTORTASKER.md#conditions-branches-retries-time-limits-and-audit).
- [ ] Decide/implement **separately scoped, owner-allowlisted unattended** operations *if required*; keep shell, root, SMS and external plug-in broadcasts behind stronger approval requirements. Avoid unrestricted string-command triggers.
- [x] Integrate optional VictorLinux workflow dispatch, capability constraints and coordinator result hand-off; clarify which side owns scheduling (VictorLinux for fleet jobs, Android WorkManager for local review reminders). **IMPLEMENTED / CI-TESTED** on the phone side (JVM unit tests; not hardware-verified). Off by default; the owner approves every run and every step. The VictorLinux coordinator side is built and tested with simulated phones ([VictorLinux #173](https://github.com/Victorious93/VictorLinux/pull/173)); not yet run end to end on a real phone. See [VICTORTASKER.md](VICTORTASKER.md#victorlinux-workflow-requests-optional-off-by-default).
- [ ] Test official Tasker behavior, WorkManager under Doze/battery saver, notification-denied fallback, reboot, version upgrades and cancellation on real phones.

### P2 — VictorLinux coordinator and UX (IMPROVE / VERIFY)

- [x] Coordinator, pairing, capability-aware queue, approvals, artifact transport and `victor-fleet doctor` exist in repo; see [VictorLinux fleet docs](https://github.com/Victorious93/VictorLinux/blob/main/fleet/docs/FLEET.md).
- [ ] Physical LAN/VPN, actual multi-phone scheduling and reconnect tests; verify revoked devices cannot submit work or receive sessions.
- [ ] Real bootable USB and installed-OS acceptance testing on representative PCs; verify persistence with the selected SSD/HDD/USB configuration and no data leakage in live-only mode.
- [ ] Test Control Center GUI accessibility, terminal/phone status, stop/cancel, approval/error surfaces and returned stdout/exit status on actual hardware.
- [ ] Keep RustDeskV/remote-PC access an independent, explicitly trusted channel; avoid implicit privileged shell sharing.

### P2 — Root provider detection in the app (TO BUILD)

- [x] `core-root` `SuClientDetector` tells Magisk, KernelSU (and KernelSU Next) and APatch apart from `su -v` ([#535](https://github.com/Victorious93/droidcommand-AI/pull/535), ported from Victorious93/VictorRoot). JVM-tested with fake `su` scripts only.
- **2026-12-24 (branch `auto/next-1224`):** `core-root` `DetectRootClientTool` (`detect_root_client`) exposes the detector as a read-only tool behind the existing root gate (`requiresRoot`, ROOT level, so it is denied unless root is switched on and the owner approves each run; takes no input). Not registered in the CLI or the app yet, and no screen. 8 JVM tests with fake `su` scripts, including the real `SecureToolExecutor` gate (root off, owner denial: `su` never runs). Not run on a device. The two items below stay open.
- **2026-12-25 (branch `auto/cli-detect-root-client`):** `detect_root_client` is registered in the CLI session (`cli` `Main.kt`). The CLI never grants the ROOT category, so the tool is refused before any approval prompt and `su` is never run (2 JVM tests, `DetectRootClientWiringTest`; `MainTest`'s exact tool list updated). Still not registered in `:app` and no screen. Not run on a device.
- [ ] Hook it into a screen or tool: show the detected root manager in the app's root/device diagnostics on an explicit tap, and/or expose it as a read-only tool behind the existing root gate. It must never run from an automatic health check, because `su` can show the manager's prompt.
- [ ] Verify on a rooted phone with each manager available to the owner (Magisk, KernelSU, APatch).

## Cross-repository handoffs and ownership

| System | Owns | Must not do |
|---|---|---|
| **VictorLinux** | Coordinator identity, queues, job leases, routing, artifact/retry/reporting | Bypass Android permission/owner approval; hold unrestricted Android shell |
| **DroidCommand-AI** | Paired phone worker, live capability probes, scoped routing, policy/audit, VictorTasker | Trust unauthenticated Tasker broadcasts as commands |
| **VictorSuite** | Shell process, local command approval, Binder UID/signature/scopes, companion APK trust | Silent install/root/shell approval |
| **Companion forks** | Their own package builds, permissions, releases and attribution | Assume a forked app automatically shares VictorSuite's signature |

## Contribution workflow / definition of done

1. Start with a scoped issue/PR identifying **repository, owner, accepted behavior, tests, security model and dependencies**.
2. Record state as **PROPOSED → IMPLEMENTED → BUILT → CI-TESTED → HARDWARE-VERIFIED → RELEASED**; do not skip stages.
3. Preserve existing features. Run affected unit/security tests, Android builds, integration tests and signing checks on the **latest** commit; never merge red/pending CI.
4. Put command transcripts, test versions, expected vs. actual outputs, negative cases and platform limitations in the PR.
5. Update this document when a milestone changes. For repo-specific details, prefer the current source and local docs over older chat descriptions.

**Known blockers:** access to physical paired Android/PC test hardware through this GitHub-only workflow; verified signed companion releases and compatible plugin certificates; final release acceptance testing. **No hardware results are claimed here.**

## Mobile AI comparisons · 26 December 2026

The [Training Center checklist](AI_TRAINING_CENTER.md) tracks RAM guards, session results and on-phone validation. Use the [shared comparison protocol](https://github.com/Victorious93/fleet-manifest/blob/main/docs/specs/MOBILE_AI.md) for task quality and failure counts. Compare warm runs with warm runs. Keep generated text out of evidence and retain owner control over model selection. No physical results or automatic VictorRoute promotion yet.

## Victorious Continuity

Planned under the [shared fleet roadmap](https://github.com/Victorious93/fleet-manifest/blob/main/ROADMAP.md#victorious-continuity). Phase numbers follow the fleet plan.

- [ ] **Phase 1.** Build a “Who shares what” view for simultaneous phone and PC sessions. Distinguish paired, reachable and authorized. Start sharing off. Enforce peer, direction, capability and expiry at the source, with immediate revocation and redacted audit records.
- [ ] **Phases 2–3.** Filter notifications by app and destination. Offer one target for document, link or pending automation handoff. Check request identity, expiry and duplicate delivery before dispatch. Require fresh approval on the receiving device for privileged actions.
- [ ] **Phases 5–6.** Show VictorRoute recommendations and exclusions, allow model selection within policy and distinguish discovery, network, trust and permission failures.

Pair two phones and a PC. Revoke one peer with a request pending. Verify reconnect cannot replay it, the other grants survive and direct phone sharing works with the PC off.

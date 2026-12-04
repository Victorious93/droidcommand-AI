# Kai + AndroidHarness fleet integration — development handoff (2026-12-03)

Owner requested continuation of both upstream capability integrations.
Preserve the original Kai phase gates and all existing security/approval
policies. This is an incremental development workstream, not a claim
that the upstream features are already available on a device.

## First increment
- VictorSuite [PR #136](https://github.com/Victorious93/VictorSuite/pull/136)
  adds the read-only Android SDK inventory CLI and regression fixtures.
- This branch adds a bounded schema-v1 parser to existing core-build,
  with regression tests. It is an advisory report only: never a successful
  build receipt, permission, or execution target. No live IPC wiring yet.
- Do not merge until CI is green. Device verification remains outstanding.

## Dependency-ordered remaining work
1. Verify native ARM64 tooling, explicit pinned install, JDK/AGP/Gradle/NDK
   versions, and real APK smoke builds. Package the VictorSuite CLI and
   add owner-authorized existing TERMUX_IPC adapter; authenticate and bind
   reports to the selected device and build request. Do not trust a report
   as a security boundary.
2. Extend existing core-build/core-build-remote and Forge rather than
   introduce a second executor. Preserve approval, cancellation, quotas,
   workspace isolation, artifact digest and result validation.
3. Add repository maps/symbol indexing and bounded context compression
   after checking existing code and VictorSuite vstoken; use local
   workspace-scoped indexes, secret exclusions and incremental refresh.
4. Add reviewable diff, checkpoint and rollback; explicit approved Git
   writes and pushes. File-Manager remains optional, standalone.
5. Delegate parallel coding jobs through the existing VictorLinux
   coordinator and paired Android/Linux workers; preserve leases/fencing,
   authorization and artifact handoff; avoid another scheduler.
6. Add browser previews and approved browser testing in Victorious Browser.
7. Reconcile [Kai capability map](KAI_INTEGRATION.md) and
   [phase plan](KAI_INTEGRATION_PLAN.md) with current code. Finish memory
   taxonomy/persona and provider attempt visibility; reuse existing MCP.
   Continue SKILL.md, heartbeat, LiteRT and bounded interactive UI in their
   approved dependency order. Use existing VictorBots routines; keep
   background automation and cloud transfer opt-in.
8. Record per-repo CI and actual phone/PC acceptance separately in
   fleet-manifest; no LIVE status from unit tests alone.

References: https://github.com/Sanuu7/AndroidHarness and
https://github.com/SimonSchubert/Kai. No upstream code copied in this
increment. Review dependency licenses and pin revisions before reuse.

## Second increment (2026-12-03)

- Initial VictorSuite #136 and DroidCommand #399 merged after successful PR CI.
- VictorSuite [#137](https://github.com/Victorious93/VictorSuite/pull/137) packages the inventory helper into the owner-installed AI Coding Agents pack.
- This branch registers `victorsuite_build_readiness` in the app and CLI via the existing Termux executor and confirmation-required terminal tool policy. It accepts only `api` and `buildTools`, runs a fixed argument vector, rejects malformed and inconsistent reports, and never treats presence as execution proof. Requires the matching installed pack and authorized RUN_COMMAND transport.
- Remaining: both PR CI checks, physical-device execution, Forge automatic preflight and pinned SDK provisioning, approved smoke build and verified APK output. The new tool is not an automatic Forge build executor.

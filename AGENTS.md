# Agent guidance

Rules for any coding agent (Codex, ChatGPT, Claude, Cursor and others) working in this repo.

## Standing documentation rule

Whenever you add a feature, add new code, or merge a PR that changes behavior in this repo, you MUST:

1. Update this repo's README to mirror the change, so a reader knows what the project does now.
2. Record the change for the Fleet Guide handbook (the offline fleet to-do manual maintained by the Fleet Guide bot), so the handbook stays current.

Shared fleet standard: [victorious-fleet CLAUDE.md](https://github.com/Victorious93/victorious-fleet/blob/main/CLAUDE.md) and [fleet-manifest ROADMAP.md](https://github.com/Victorious93/fleet-manifest/blob/main/ROADMAP.md).

## Open tasks

Concrete work an agent can pick up. Re-check the default branch, open pull requests, and these sources before starting, because another agent may already be on the item.

- Record the exact VictorLinux commit/build, DroidCommand APK version + SHA-256, VictorSuite APK version + SHA-256, Android API level, device model, signing key/fingerprint and connection type (LAN/VPN). (from `docs/FLEET_REMAINING_WORK.md`)
- Verify VictorSuite → Remote shell access owner switch, DroidCommand caller certificate pin, and distinct Terminal / One-shot grants; verify the app displays permission-needed on wrong/missing scopes, and that root remains separately disabled unless intentio... (from `docs/FLEET_REMAINING_WORK.md`)
- Pair DroidCommand's worker to a locally running VictorLinux coordinator; compare the complete TLS fingerprint before confirming. Enable the worker explicitly and run `victor-fleet doctor --device DEVICE_ID`. (from `docs/FLEET_REMAINING_WORK.md`)
- Execute a harmless command via `victor-fleet exec DEVICE_ID --shell 'printf hello'`; observe a real on-device approval dialog, then capture stdout, stderr, real exit status, and the audit trail. Repeat with a nonzero exit status. (from `docs/FLEET_REMAINING_WORK.md`)
- Test denial, timeout, disconnect/reconnect, app force-stop, service restart, unpair, revoked trust, wrong certificate, disabled worker, and missing/outdated VictorSuite. Confirm no success without execution or approval, no fallback to raw `RUN_COMMAND`, no... (from `docs/FLEET_REMAINING_WORK.md`)

## Fleet rules for coding agents

- Attribute every file, commit, pull request, issue, and release note to Victorious <Victorious93@users.noreply.github.com>. Do not put a personal name in any repository file or public artifact.
- Use the dark neon theme: background `#0B0F1A`, cyan `#00E5FF`, magenta `#FF2BD6`. Do not use white backgrounds. Keep user-facing text in English.
- Work on a branch and open a pull request. Squash-merge only when every CI check is green and the pull request is mergeable, not a draft, and has no conflicts. If the repository has no CI checks, a docs-only pull request may merge.
- Whenever a feature is added, new code is added, or a pull request is merged, update this repo's README to mirror the change, and record the change for the Fleet Guide handbook.
- Keep fleet apps standalone. Cross-app integration stays optional.
- Never commit secrets.

## Report-back format

- What changed
- Files touched
- Pull request link
- CI result actually observed
- Merged, or still open and why
- What was tested, and what was not tested
- Claims labeled [Certain], [Likely], or [Guessing]

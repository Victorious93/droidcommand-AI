# VictorTasker — DroidCommand-AI Automation Center

VictorTasker is an integrated DroidCommand-AI feature, **not** a separate APK or a termux-tasker fork.

## Implemented
- Existing Automation screen now includes manual, ordered, multi-step workflows.
- A workflow contains references to already-saved automation keys; it cannot inject unapproved arbitrary commands.
- Versioned workflow codec, validation (1–32 steps), atomic private storage, and fail-closed handling of missing keys.
- Existing AutomationRunner and SecureToolExecutor apply allowlist and approval checks on each step; a failed step stops the workflow.
- New workflow editor, manual run/delete actions and status reporting; unit tests cover persistence and authorization.

## Not implemented
- Periodic scheduling, Android event triggers, Tasker third-party plugin protocol, branches, retries, parallel workflows, full import/export, VictorLinux orchestration.
- Emulator/physical-device verification is pending CI and device availability.

Do not expose a broad exported trigger that runs shell strings. Any future Tasker integration requires a verified official plugin protocol, caller authentication, explicit pairing/authorization and the same per-step approval policy.

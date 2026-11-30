# VictorTasker — DroidCommand-AI Automation Center

VictorTasker is an integrated DroidCommand-AI feature, **not** a separate APK or a termux-tasker fork.

## Implemented
- Existing Automation screen now includes manual, ordered, multi-step workflows.
- A workflow contains references to already-saved automation keys; it cannot inject unapproved arbitrary commands.
- Versioned workflow codec, validation (1–32 steps), atomic private storage, and fail-closed handling of missing keys.
- Existing AutomationRunner and SecureToolExecutor apply allowlist and approval checks on each step; a failed step stops the workflow.
- New workflow editor, manual run/delete actions and status reporting; unit tests cover persistence and authorization.

## Tasker/Locale plugin integration (review-only)
- DroidCommand-AI itself exports the standard Locale/Tasker EDIT_SETTING activity and FIRE_SETTING receiver; there is no separate APK.
- In VictorTasker, turn on **Allow Tasker review requests** (off by default).
- In the Tasker app, add a Plugin action for VictorTasker, select one of your saved workflows, and save it.
- When Tasker fires the action, DroidCommand saves a pending workflow request and shows a notification (if Android notification permission is granted). Tap the notification to open VictorTasker, then **Review and run** to execute through existing allowlist and per-step approval.
- This plugin is **not an unattended executor**. The Locale broadcast can be spoofed on some Android versions; it is deliberately restricted to asking for user review. Workflow IDs are opaque references, not command strings or capabilities.
- Each external request is rate-limited. Revoking external requests disables further processing.
- Verification on a real Tasker installation remains pending. References: Locale plugin API and current Tasker plugin documentation.

## Scheduled review reminders

VictorTasker supports per-workflow **hourly** or **daily** reminder scheduling through Android WorkManager. WorkManager handles persistence across normal app restarts and reboots; timing is **not exact** and may be delayed by Doze, battery saver, or other system restrictions. All schedules are off by default.

- Open **Automation Center → Workflows**, choose **Hourly** or **Daily** under a saved workflow.
- At the next eligible interval, the worker verifies that the schedule remains enabled and the workflow still exists. It saves an app-private pending review and, if Android notification permission is granted, posts a notification to open Automation Center.
- From **Scheduled reviews**, choose **Review and run** or **Dismiss**. The first choice still uses existing allowlists and explicit per-step approvals.
- Choose **Off** to cancel future reminders. Deleting a workflow cancels its schedule and removes its pending reminders. Up to 20 distinct workflow reviews may be pending; repeats do not overwrite pending requests.
- With notifications disabled, requests remain available through **Refresh review requests** in Automation Center. The Worker itself never runs commands, contacts external AI providers, opens a terminal or grants permissions.

## Not implemented
- Unattended scheduled execution, autonomous Android event-triggered execution, branches, automatic retries, parallel workflows, full import/export, and direct VictorLinux workflow orchestration.
- Physical-device verification is still needed for WorkManager timing, notification permissions, Doze and real Tasker integration. CI cannot prove these behaviors on a user's phone.

Do not expose a broad exported trigger that runs shell strings. Any future Tasker integration requires a verified official plugin protocol, caller authentication, explicit pairing/authorization and the same per-step approval policy.

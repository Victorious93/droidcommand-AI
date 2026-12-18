# VictorTasker — DroidCommand-AI Automation Center

VictorTasker is an integrated DroidCommand-AI feature, **not** a separate APK or a termux-tasker fork.

## Implemented
- Existing Automation screen now includes manual, ordered, multi-step workflows.
- A workflow contains references to already-saved automation keys; it cannot inject unapproved arbitrary commands.
- Versioned workflow codec, validation (1–32 steps), atomic private storage, and fail-closed handling of missing keys.
- Existing AutomationRunner and SecureToolExecutor apply allowlist and approval checks on each step; a failed step stops the workflow.
- New workflow editor, manual run/delete actions and status reporting; unit tests cover persistence and authorization.

## Edit, reorder, import and export

- **Edit**: under a saved workflow tap **Edit** to rename it, add steps, move steps **Up**/**Down**, or **Remove** a step. The workflow keeps its id, so its review reminder and pending reviews still point at it. Every step must still be a saved key (1–32 steps).
- **Delete** (workflow or key) asks for confirmation first.
- **Export** (one workflow, or **Export all workflows**) produces JSON you can select or share. It contains workflow names and each step's label plus either the shell executable/arguments or the AI provider id/prompt. It **never** contains API keys, vault ids, the allowed-executables list, reminders, pending reviews or internal ids. If any step looks like it holds a password, token or API key, the export is refused.
- **Import**: paste the JSON and tap **Check import**. The whole file is rejected if it is over 128 KB, has more than 50 workflows, is not `"format": "victortasker.workflows"` with `"version"` 1 or 2 (a newer version asks you to update the app), has any unknown field, any action other than `shell` or `ai`, an unknown AI provider, a workflow with fewer than 1 or more than 32 steps, over-long or multi-line names, an executable containing spaces, or anything that looks like a credential.
- After a successful check you see what would be added. A name that matches an existing workflow gives two choices: **Import as copies** (adds "… (imported)") or **Replace existing**, which asks again before overwriting and turns off the replaced workflow's reminder.
- Importing **never runs anything**, never turns on a reminder, and never adds executables to the allowlist. Shell steps whose executable is not allowed are listed and stay refused until you allow them; every run still asks for approval per step.

File shape (version 2; step-control fields are optional):

```json
{
  "format": "victortasker.workflows",
  "version": 2,
  "workflows": [
    {
      "label": "Morning",
      "steps": [
        { "label": "List", "action": "shell", "executable": "ls", "args": "-la" },
        { "label": "Ask", "action": "ai", "provider": "anthropic", "prompt": "Summarise my day" }
      ]
    }
  ]
}
```

## Conditions, branches, retries, time limits and audit

Open a workflow's editor and tap **Step N options**. Defaults behave exactly like before: always run, one try, 5-minute step limit, stop on failure.

- **Run this step**: Always, **If previous worked**, **If previous failed**, or only if the previous step's output contains some text. "Previous" means the last step that actually ran; skipped steps do not count. The first step always runs.
- **If it works**: go to the next step or **End workflow**. **If it fails**: **Stop**, **Continue**, or jump to a **later** step number. Jumps only go forward, so a workflow can never loop and each step runs at most once per run.
- **Tries** (shell steps only): 1–3, hard-capped at 3. Every try goes back through the approval dialog. A denied approval, an executable that is not allowed, a policy refusal, a time-out or a cancellation is never retried. AI steps always run once (a retry would be another paid request).
- **Time limits**: each step has its own limit (30 s – 15 min, including time spent waiting for your approval), and the whole workflow has one too (5–60 min). A step that passes its limit stops the run and is not retried. If you approve after the limit, the command still does not start: the secure executor checks for cancellation after approval and before running the tool.
- **Cancel run**: while a workflow runs, **Last run → Cancel run** stops it before the next step. An approval dialog that is already open will not start its command when answered.
- **Idempotency**: each step of each run is keyed `runId:stepNumber` in an app-private ledger (`victortasker-run-ledger.txt`, last 1,000 keys). Re-running the same run id skips steps that already succeeded and refuses steps that may already have run (started, timed out or cancelled), so a re-delivered request cannot run a step twice. A normal tap on **Run workflow** is a new run.
- **Audit**: every step start, success, failure, refusal, retry, skip, time-out, cancellation and the end of the run is written to an app-private audit file (`victortasker-audit.txt`, last 500 records) with time, run id, workflow id, step number, label and try number. Records hold a short reason only, never successful command output. If the start record cannot be written, the step does not run.
- These settings are saved with the workflow and included in export version 2 (`when`, `outputContains`, `maxAttempts`, `timeoutSeconds`, `onSuccess`, `onFailure`, `totalTimeoutSeconds`). Version 1 files still import; option fields in a version 1 file are rejected.

## Tasker/Locale plugin integration (review-only)
- DroidCommand-AI itself exports the standard Locale/Tasker EDIT_SETTING activity and FIRE_SETTING receiver; there is no separate APK.
- In VictorTasker, turn on **Allow Tasker review requests** (off by default).
- In the Tasker app, add a Plugin action for VictorTasker, select one of your saved workflows, and save it.
- When Tasker fires the action, DroidCommand saves a pending workflow request and shows a notification (if Android notification permission is granted). Tap the notification to open VictorTasker, then **Review and run** to execute through existing allowlist and per-step approval.
- This plugin is **not an unattended executor**. The Locale broadcast can be spoofed on some Android versions; it is deliberately restricted to asking for user review. Workflow IDs are opaque references, not command strings or capabilities.
- Each external request is rate-limited. Revoking external requests disables further processing.
- Verification on a real Tasker installation remains pending. References: Locale plugin API and current Tasker plugin documentation.

## VictorLinux workflow requests (optional, off by default)

A paired VictorLinux coordinator can ask this phone to run a workflow the owner has offered. It can only **ask**: the owner approves every run on the phone, and every step still asks again.

**Turning it on**
- In **Automation Center → VictorLinux requests**, turn on **Allow VictorLinux to request workflows**. A confirmation dialog explains what this allows. It is off on a fresh install.
- Under each workflow, choose **Offer to VictorLinux**. Only offered workflows can be requested; **Stop offering to VictorLinux** withdraws one. Deleting a workflow, or replacing it through import, withdraws it automatically.
- The fleet worker must be paired with the coordinator (full certificate fingerprint compared, certificate pinned) and enabled. An unpaired, disabled, paused or revoked worker gets no jobs. With the switch off or nothing offered, the phone reports the operation as unavailable (`permission_needed`) and refuses any job for it (fails closed).

**What happens on a request**
1. The worker checks capabilities again before the job. The operation is only available while the switch is on and at least one offered workflow is valid.
2. The arguments are checked: exactly `{"workflow_id": "<id>"}`. Unknown fields, steps, commands, prompts or options are refused. The id must be offered, still exist and still be valid.
3. The phone asks the owner directly: *"VictorLinux asks to run the VictorTasker workflow '…'"*. This question is asked by the operation itself, not by the policy layer, so batch approval and auto-approval settings cannot skip it.
4. After the answer the checks run again, in case the owner turned the route off or edited the workflow while the dialog was open. A coordinator cancel at this point stops the run before anything starts.
5. The workflow runs with the normal runner (conditions, retries, time limits, audit records). Steps can reach only the two automation-key tools (saved shell keys and saved AI prompts), through the app's secure executor, with the executable allowlist and a **separate approval for every step**. Nothing else in the app's tool registry is reachable, and UI actions and external control stay off.
6. The coordinator job id becomes the run id (`fleet:<job id>`). If the coordinator delivers or retries the same job again, finished steps are skipped and steps that may have run are not repeated.

**Contract (operation `victortasker_workflow`)**

| | |
|---|---|
| Arguments | `{"workflow_id": "<id>"}` only. The id uses letters, digits and `-`, up to 128 characters. |
| Success result | `{"workflow_id", "run_id", "succeeded": true, "summary"}`. The summary is the step trail (up to 2000 characters), with no command output. |
| Switch off, or no valid workflow offered | `executor_unavailable`, no side effects (from the capability check before the job) |
| Not offered, missing, invalid or extra arguments | `bad_request`, no side effects |
| Owner declined, cancelled before start, or route turned off during the question | `permission_denied`, no side effects |
| Started and then failed, timed out or was cancelled | failure with side effects possible |
| Batching | never batched; one job per run |

**Who schedules what**
- **VictorLinux** schedules and queues fleet jobs, including these workflow requests. It owns leases, routing and retries.
- **Android WorkManager** only schedules this phone's local review reminders (see below). A reminder never runs anything by itself.
- The phone never runs a workflow unattended. Unattended or allowlisted runs (P1 item 5) are **not built**.

**Limits**
- The VictorLinux coordinator side is built: `victor-fleet workflow tasker --device ID --workflow-id ID` proposes one job pinned to one phone, and the coordinator refuses any other arguments ([VictorLinux FLEET.md](https://github.com/Victorious93/VictorLinux/blob/main/fleet/docs/FLEET.md#built-in-workflows), [VictorLinux #173](https://github.com/Victorious93/VictorLinux/pull/173)). It is tested with simulated phones only; the two sides have not been run together on a real phone.
- The coordinator keeps a job's lease alive while the phone sends heartbeats, so a workflow longer than the lease is fine as long as the phone stays connected. A phone that goes silent mid-run leaves the job in `needs_review`; it is not re-sent.
- Per-step approvals follow the app's approval policy, exactly as for runs started on the phone. The run-level question is always asked.
- Not tested on a real phone.

## Scheduled review reminders

VictorTasker supports per-workflow **hourly** or **daily** reminder scheduling through Android WorkManager. WorkManager handles persistence across normal app restarts and reboots; timing is **not exact** and may be delayed by Doze, battery saver, or other system restrictions. All schedules are off by default.

- Open **Automation Center → Workflows**, choose **Hourly** or **Daily** under a saved workflow.
- At the next eligible interval, the worker verifies that the schedule remains enabled and the workflow still exists. It saves an app-private pending review and, if Android notification permission is granted, posts a notification to open Automation Center.
- From **Scheduled reviews**, choose **Review and run** or **Dismiss**. The first choice still uses existing allowlists and explicit per-step approvals.
- Choose **Off** to cancel future reminders. Deleting a workflow cancels its schedule and removes its pending reminders. Up to 20 distinct workflow reviews may be pending; repeats do not overwrite pending requests.
- With notifications disabled, requests remain available through **Refresh review requests** in Automation Center. The Worker itself never runs commands, contacts external AI providers, opens a terminal or grants permissions.

## Planned: routine preview

Organize the current editor as **When this happens → Only if → Do this**. Show unsupported triggers as unavailable and review-only triggers as review-only. An explicit **Preview** shows proposed steps, known conditions, unknown outcomes and required approvals without executing a step. A saved screen replay can link to [its separate first-step match check](RECORD_AND_REPLAY.md#planned-can-this-replay-start-here); do not read the screen simply because the routine editor is open.

Acceptance: inspect a synthetic routine with a condition and a step that may be skipped. Confirm preview produces no shell command, provider call, permission grant, schedule change or external action. Existing approval and audit rules are unchanged.

## Not implemented
- Unattended scheduled execution, autonomous Android event-triggered execution, parallel workflows, loops (jumps are forward-only), and unattended or allowlisted runs requested by VictorLinux.
- Import/export by file picker (paste and share only for now).
- Physical-device verification is still needed for WorkManager timing, notification permissions, Doze and real Tasker integration. CI cannot prove these behaviors on a user's phone.

Do not expose a broad exported trigger that runs shell strings. Any future Tasker integration requires a verified official plugin protocol, caller authentication, explicit pairing/authorization and the same per-step approval policy.

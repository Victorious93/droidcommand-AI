# Pilot roadmap

2026-12-24 · Planned · [OpenUltron review](https://github.com/codeWithNitish01/OpenUltron/tree/81de965a08a1bfbfb7838745d6d1d7ab04ad233a)

The comparison included upstream source inspection. This plan describes desired behavior. Implement with existing DroidCommand components and tests. No upstream code is included.

Start with PilotController, SecureToolExecutor and SupervisedRun. Preserve approval, audit, cancellation, verified field checks, repeated-scroll protection and step limits. Apply checks to supervised MCP actions as well as local runs.

## P0 — Stop reliably and verify outcomes

- [ ] **1. Emergency stop.** Route an opt-in double Volume Down gesture during active runs, notification Stop, floating Stop and an optional local voice stop through one cancellation path. Expose unavailable key capture clearly. Keep an accessible on-screen fallback. Cancel model calls, approvals and queued actions. Recheck the run ID just before dispatch and discard late replies. Report outstanding remote work until acknowledged. Record the stop reason without screen text.
- [ ] **2. Verify results.** Separate attempted, executed, verified, unverified, failed and cancelled. Verify a claimed value against a fresh reading of the relevant field and unit. For launches check package and profile, for settings read back state, for installs check package/version, for transfers and downloads check destination and expected size or digest. Require a matching delivery receipt for delivery claims. Missing proof stays unverified. Never retry a side effect just to obtain evidence.
- [ ] **3. Stop stalled runs.** Extend repeated-scroll checks to repeated actions on the same target with unchanged relevant state. Pause after three unsuccessful attempts at a reversible step. Detect alternating screens within the step budget. Hand control back immediately on ambiguous sends or purchases. Ignore unrelated clock changes and reset on genuine progress.
  - **2026-12-25 (partial):** `SupervisedRun` now hands the run back when the same step (same tap target, text, scroll direction, app or Back/Home, ignoring the model's reason wording) has run three times in a row on a screen whose app and labelled elements are unchanged. A changed screen or a new run resets the count. Still open: wording "unsuccessful" beyond an unchanged screen (the verified-outcome work in item 2), ignoring unrelated clock text, the MCP-driven path's own counter, and any device run. JVM-tested only.
  - **2026-12-26 (partial):** `SupervisedRun` also hands the run back when the screens of the last five steps plus the current screen alternate A, B, A, B, A, B (two different screens, app plus labelled elements), whatever the steps were. Five alternating readings, a third screen in the sequence, or a new run do not trigger it. JVM-tested only; not run on a device.
- [x] **Protect model inputs.** Exclude password fields, tokens, one-time codes and financial details before dispatch or logging. Omit unsafe screenshots. Test synthetic secrets with a recording backend, including fallback.
  - **2026-12-26:** Always-on `ModelInputGuard` / `SecretRedaction` / `SensitiveContentClassifier.redactSecrets` strip password values, API/auth tokens, labelled OTPs and financial details from prompts, tool-approval display, audit lines and model-facing screen labels before any primary or fallback provider is called. Unsafe screenshots (password field, OTP/verification, payment/financial) are dropped with a plain-English notice instead of being sent or stored. No new user switch. JVM-tested with synthetic secrets and a recording backend (including fallback). Not run on a phone.

Test stopping while approval is open, while offline and just before dispatch. Require no further actions after cancellation. Verify a wrong storage figure, a stale screen, a delayed receipt and a successful tap with no state change. Confirm normal volume behavior outside Pilot on a physical device.

## P1 — Reduce repeated requests without widening access

- [ ] **4. Bounded action batches.** Start with a calculator keypad. Re-read package, window, profile, target identity and allowed state before each step. Invalidate the batch on a dialog, layout change, ambiguity, cancellation or new approval requirement. Compare model calls, tokens, elapsed time and wrong taps with single steps on identical tasks. Require zero stale taps.
- [ ] **5. Model selection.** Use [VictorRoute preview](https://github.com/Victorious93/VictorLinux/pull/212) through existing selectors and [inference policy](INFERENCE_POLICY.md). Explain unavailable choices, honor pins and never send a private prompt to competing providers for timing.
- [ ] **6. Visible controls.** Show current app, next action, approve once, deny and stop. Bind decisions to the current step and expire stale approvals. Use the notification or app if the floating panel is unavailable. Resolve ambiguous names through [VictorLaunch](https://github.com/Victorious93/victorlaunch/pull/225) with explicit profile choice.

## P2 — Paired sessions and evaluation

- [ ] **7. Voice handoff.** Connect one phone to one paired VictorLinux desktop. Show which device is listening and acting. Confirm the target and show the desktop cursor. Test mute, disconnect and takeover on both ends. Never resume queued input on reconnect.
- [ ] **8. Evaluation.** Share minimal outcome states with [VictorBots](https://github.com/Victorious93/VictorBots/pull/170) and align message evidence with [VictorSMS](https://github.com/Victorious93/victorsms/pull/202). Follow the [Training Center plan](AI_TRAINING_CENTER.md) for opt-in Night School evaluation. Keep training and deployment separate from operational history.

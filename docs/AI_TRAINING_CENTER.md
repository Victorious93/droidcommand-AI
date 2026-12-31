# Victorious AI Training Center

The phone is the control panel, not the trainer. Start with one owner, one paired
PC, and one reviewed local training job. Keep the existing Models tab and
inference policy. This preview opens from **Models → On this phone** and reuses the
current model card and the existing on-device benchmark, including the RAM
estimate shown before a test and the measured engine / speed / peak memory after
an owner-started run. Check requests a synthetic training receipt from the paired PC. Opening a saved report does not query the coordinator. Neither action changes settings or routing.

| Section | Source of truth | What the phone should eventually do |
| --- | --- | --- |
| Model Library | DroidCommand Models and the approved PC model list | Clearly distinguish on-device from PC-hosted models. Reuse existing imports and explicit selection; no automatic downloads or switch. |
| Persona Studio | DroidCommand persona storage, separately scoped from model IDs | Edit a persona without changing the model or granting permissions. |
| Teach Mode | VictorSMS owner-reviewed examples | The owner can open the local progress screen in updated VictorSMS using a package-scoped action with no extras or result. Counts, review and export stay inside VictorSMS. VictorSMS keeps the raw examples and authorization. No inbox scan or automatic import. |
| Night School | VictorLinux training job lifecycle and the PC persona trainer | Propose, approve, start, monitor, and cancel a bounded local run from the phone. |
| Model Advisor | VictorRoute placement preview and the VictorSMS local comparison tool | Compare candidates on the same task and rubric. Recommendation is not activation. |
| Performance Dashboard | Exact model/runtime/dataset version and reports | Distinguish latency, memory, test quality, and training progress. Missing data stays unknown; do not compare phone measurements to PC runs as if identical. |
| Fleet Training | The existing VictorLinux coordinator | Show which authorized worker will run the job and why. Do not give all paired devices training access. |

## Paired CPU demo

Night School can start or cancel a confirmed synthetic CPU demo on an explicitly enabled VictorLinux PC. Set `training_demo_device` to this phone's enrolled ID in the PC coordinator's config.json, unset `training_receipt_path` and restart. Tap Check, then Start CPU demo and confirm. Check again for progress or confirm cancellation. The PC fits a line to generated numbers for 30 steps. No messages or model weights leave the phone. A lost reply requires Check before retrying. The phone keeps the pending ID in memory while the view model lives. Physical device verification remains open.

## First end-to-end milestone

On a test phone, use the paired-PC transport to show a read-only synthetic
training receipt, including a disconnect and reconnect. Built 30 Dec 2026, not yet
run on a phone: the Night School row's Check button reads `GET /v1/training/receipt`
from the paired coordinator ([VictorLinux #288](https://github.com/Victorious93/VictorLinux/pull/288))
and keeps the last status, labeled, when the PC can't be reached. Then, behind a
separate owner approval, start and cancel one synthetic CPU run. Only connect
real owner-reviewed examples after the synthetic lifecycle passes. Training
must never send or edit an SMS. A manual approval and rollback are required
to select a finished model; inference remains on the currently selected model
until that happens.

The future phone requests should be typed operations: list/status, propose a
job for a named PC, cancel an owned run, and separately select a candidate.
Neither the phone nor a model supplies shell commands, URLs, file paths, or
permissions to a training worker. Use the existing authenticated pairing
and coordinator; no second scheduler, public listener, cloud fallback, or
general-purpose gateway execution. Keep request identifiers stable so retrying a
lost response cannot start a second job. The PC owns its job states and persists
the last receipt through an app restart; the phone labels stale data explicitly.
No raw replies, training examples, prompt text, or secrets in status receipts.

Before promotion, compare an unchanged baseline and the candidate on an
unseen reviewed set using the same task and settings. Record failed inputs,
quality and resource use separately. Only show a deployable candidate after
required checks; no automatic promotion or implicit change to a persona.

## Pilot evidence for Night School (2026-12-24, planned)

- [ ] After [Pilot verification](PILOT_ROADMAP.md), let the owner preview, approve or delete individual de-identified evaluation records. Default to excluded. Show task family, model revision, evidence type, outcome and elapsed time only.
- [ ] Count missing proof separately. Reject duplicate, revoked and self-reported successes. Keep raw messages, prompts, screens and audio out of receipts. Evaluation consent does not authorize training.
- [ ] Check a synthetic retry and revocation against the [VictorLinux plan](https://github.com/Victorious93/VictorLinux/pull/212). Require no duplicate examples, no holdout leakage and no automatic activation.

## Mobile AI comparison plan · 26 December 2026

Use Models → On this phone as the entry point. Keep benchmark runs explicit and local. Record failures alongside successes. Never promote a model from speed alone.

- [ ] Check cold start, warm generation, cancel, unload and retry on a lower-memory phone and a second chipset. Record device, build, engine, model digest, quantization and context. Test a truncated file and a model over the RAM limit without requesting a remote fallback.
- [x] Guard oversized estimates and keep cache dimensions for new GGUF imports ([#575](https://github.com/Victorious93/droidcommand-AI/pull/575), [#576](https://github.com/Victorious93/droidcommand-AI/pull/576)). Reimport older entries to capture the hint.
- [x] Label missing cache dimensions as a lower bound in the phone benchmark. Preview the largest shorter context among 4096, 2048, 1024 and 512 tokens that passes the comfortable RAM check. Skip previews for loaded models, unknown cache sizes and missing headroom. No profile edits or automatic retry.
- [ ] Verify the preview on physical phones and add an owner-confirmed temporary context override for a retry.
- [x] Add Prompt Lab under Performance Dashboard. After a local GGUF reply, select Last word or Quantity. Compare up to ten recent attempts across models in this session. Matching is case-sensitive after trimming whitespace. No sample and stopped attempts are distinct. The lab keeps no answer text and never replaces saved speed tests.
- [ ] On two phones verify both prompts, model switching, cancellation, unavailable models, clearing results and session reset. Compare the [six fleet tasks](https://github.com/Victorious93/fleet-manifest/blob/main/docs/specs/MOBILE_AI.md) independently. The short exercises do not certify offline isolation or tool accuracy. Record first-token latency, decode rate, peak process memory, thermal state, task completion and incorrect tool use separately. Exclude warm-up from timings, keep failed attempts in the completion rate.
- [ ] Pass task-specific evidence to VictorRoute only after provider policy checks. Keep manual overrides and distinguish phone-only, trusted PC and approved cloud results. Refuse a forbidden destination even if it benchmarks faster.
- [ ] Publish anonymized measurements with reproduction steps and a list of unsupported tasks. Never export prompts, conversations, file paths, device identifiers or tokens.

## Night School status file

On the PC, use the VictorSMS trainer with the idle module from [#251](https://github.com/Victorious93/victorsms/pull/251).
With the trainer environment active in pc/ and VPE_ROOT set to the private registry, run

```bash
umask 077
python -m persona.idle --root "$VPE_ROOT" status > night-school-status.json
```

Transfer the status file privately. In Models → On this phone → Victorious AI Training Center → Night School, open the report.
Do not select the training JSONL or a chat export. The viewer accepts at most 64 KiB and 200 versions.
It shows the active adapter at export, training and exam counts, and each version's baseline and adapter loss.
Reports are unverified snapshots. They do not prove task quality, current activity or approval.
Clear the report or leave the panel to discard its in-memory copy. The source file remains on disk.
The paired Check button reads a separate synthetic run. The two sources are independent and neither can start or cancel a job.

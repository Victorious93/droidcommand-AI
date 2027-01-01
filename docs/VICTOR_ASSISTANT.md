# Victor Assistant and the personal AI plan

Victorious · 2027-01-01

Victor is the assistant the owner teaches. Its identity belongs to the owner and survives a change of model. Keep the existing Android assistant inside DroidCommand AI. Reserve VictorOS for a future experience across the fleet. Each app still runs independently.

## First milestone · Memory Vault

Open Victor Assistant from the Android assistant gesture and select **Memory Vault**. Choose **About me**, **Response preferences**, **Current project** or **Lessons learned**. Enter one short note per topic, review it and tap **Save note**. Opening a topic only reads that topic. A saved note can be edited or removed with **Forget this note** and **Delete note**. Backing out discards unsaved edits.

To use a note, first select an imported on-device model in the assistant. Open the saved topic, review its contents, type one question and tap **Ask locally with this note**. Choose a different local model in the assistant to compare its answer to the same question. No saved note is automatically attached to a normal question.

- The four notes have stable keys in the existing encrypted phone vault. Each allows 480 UTF-16 code units. No storage key depends on a model, PC, account, bot or chat.
- At use time the app checks the saved note again. A stale value or unreadable record blocks reuse. The current local inference policy still applies. No routed model or fallback receives the note through this feature.
- The private question and answer stay in that editor. Leaving the editor drops them. Pausing the panel closes the vault. The ordinary Chat graph and the three-turn assistant history are separate. Neither imports these notes.
- Saving a lesson changes text only. It gives no grants, queues no jobs, and trains no weights. No tool calls, microphone, speech output or automatic conversation capture are available in the editor. Do not enter credentials. Deleting a stored note cannot retract an already submitted local request.
- The vault is device-local. A reinstall or loss of the device may lose the profile. Encrypted transfer and export need the owner controls below before release.

## Apprentice Mode

This first version accepts typed demonstrations. It does not watch the screen, record voice, import messages or copy the Memory Vault. The owner provides the steps and teaches a decision rule. The result is a reusable guide for one local practice question at a time.

1. Open **Victor Assistant → Apprentice Mode**. Choose **Teach a task** for a blank form or **Try a pull request example** for an editable demonstration. No model is needed to write or review a lesson.
2. Name the task. Describe the starting information and enter up to eight steps, one per line. Explain the expected outcome, when Victor must ask you and what access the real task would need. Type **None** for no permissions. The form asks for missing details and rejects common placeholders. Use **Stop and discard** to exit without saving.
3. Choose **Review lesson**. Inspect the ordered steps, stop rule and access description. **Edit draft** returns to the form. **Reject and discard** removes the pending change and preserves any prior lesson. Only the save button commits the reviewed version.
4. To rehearse, select an imported on-device model in the main panel before opening the saved lesson. Try a fictional example such as “The change is at commit B but CI ran on A.” Tap **Practice locally**. Victor should flag the mismatch, ask for current results and stop. Evaluate the answer yourself. The model receives one user turn with the saved example and practice case, with no action tools. There is no PC or cloud fallback.
5. Use **Correct lesson** to revise a step or decision. Recheck the preview and **Save correction**. The revision number increases and the current text replaces the previous version. To remove the current version select **Remove lesson**, then **Delete lesson**. **Keep lesson** cancels deletion.

### Boundaries and verification

- Keep up to 12 reviewed lessons in an encrypted on-device record, independent of the model and the four personal notes. Each step allows 180 characters, with 960 across all steps. The access description cannot grant permission, start a VictorTasker workflow, publish a review or send a command to the fleet.
- Backgrounding the panel closes Apprentice Mode. Uncommitted drafts, practice examples and replies remain transient. A submitted local request may finish after dismissal. The secret filter catches recognized patterns only. Use synthetic examples and omit private data.
- Local practice uses the model selected on this phone. The owner checks the stop rule, correctness and missing information. No automatic scoring, weight changes, cross-device transfer, passive observation, revision rollback or autonomous execution is included.
- The emulator smoke test exercises the example, rejection, saving, correction and removal. JVM tests cover capacity, storage failures, stale reads and the tool-free request. On physical hardware test lock and resume, rotation, two local models, offline use, an incomplete example and refusal to send a stale lesson. Check that ordinary requests contain no rehearsal material.

## Approved direction and acceptance tests

The remaining work extends the local memory and typed teaching flows. An implementation needs its own test and evidence before it can be treated as available.

1. **Memory Vault and Personality Studio.** Add reviewed, editable memories with provenance, expiry and per-device scope. Let the owner preview exactly which facts and style settings a request would include. Keep tools and permissions out of profile data. Test a model swap, a correction and deletion, including caches and indexes.
2. **Apprentice Mode.** Typed demonstrations and local rehearsal are the first step. Before adding optional observation, mark the capture boundary, add a persistent stop control, exclude private screens and secrets, and require review of every proposed step. Test ambiguous decisions and corrections across several demonstrations.
3. **Skill Library.** Use existing VictorTasker workflows where possible. Version skills, rehearse on fixtures, keep a failure log, and require separate owner approval for actions. For a pull request review, first summarize changes and checks, compare with the owner's judgment and stop before posting or merging. Test a failing check, outdated head, missing permission and cancellation.
4. **Dream Mode.** An owner-started review can propose duplicate removals, corrections or new skills from selected examples. Show the evidence and proposed difference. A scheduled review needs explicit opt-in. No silent changes to memories, skills, models or grants.
5. **Training Center and Night School.** Reuse the [training plan](AI_TRAINING_CENTER.md) and VictorLinux coordinator. Use only approved, redacted training examples. Hold back an independent evaluation set. Compare accuracy, permission failures, latency and memory with the current model. Require a human decision before activation. Keep the prior version for rollback. The synthetic CPU demo does not train the assistant.
6. **Continuity.** Add owner-authorized encrypted export, previewed restore and selective transfer between paired devices. Require conflict review, revocation, deletion propagation and fresh device-local grants. Verify offline edits, lost devices and restore on a second model. Never export a private key or assume a phone is trusted because it sits in the rack.

## Who does what

| Component | Responsibility |
|---|---|
| Victor Assistant | Personal interface, local notes, reviewed corrections and feedback |
| DroidCommand AI | On-device reasoning, policy, approvals and permitted execution |
| PyraClaw | Physical command center, rack status and approved hardware commands |
| VictorLinux | Sole fleet work scheduler, PC model hosting and approved training jobs |
| VictorBots | Optional specialists with only the context the owner selects |
| VictorSuite | Optional terminal and execution environment with its own grants |
| VictorLaunch | Home screen, shortcuts and approved media controls |

A fleet connection never grants access to the personal profile. Hardware actions require their own confirmation. A docked phone is a worker, not a replica of the owner's private assistant.

## Verification checklist

- Run the core-config tests for restart, editing, deletion, unavailable records, stale input and durability errors. Run PanelRequestTest for the one-question boundary.
- Exercise the Android assistant gesture and confirm that caller-provided text cannot enter the vault. Try a locked phone, pause and resume, an empty model list, and an unavailable Keystore.
- With a disposable note, verify save, app restart, edit, cancel deletion, confirmed deletion and a second restart. Ask locally, switch to Chat policy, and confirm the private question and answer never appear in that provider's captured request. Repeat with another imported model. Check existing dictation, playback, music controls and ordinary Chat.
- Record emulator and physical-device results independently. A successful build alone establishes neither.

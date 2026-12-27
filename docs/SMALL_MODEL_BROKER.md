# Small-model broker (Phase 2)

Groundwork so phones with 3 to 4 GB of RAM can run small task models without hurting RAM
stability, with VictorSMS always first.

Code: `core-llm-local/src/main/kotlin/ai/droidcommand/llm/local/broker/`
- `ModelBroker.kt`: the broker contract, jobs, results and snapshot.
- `SimulatedModelBroker.kt`: a pure-JVM simulation. Time only moves when `advanceTo` is called.
- `AdvancedModelSettings.kt`: the Advanced settings data model, with safe defaults and `reset()`.

Screen: Models, then **Advanced** (`app/.../ui/models/AdvancedModelsPanel.kt`). It shows the
settings, lets the VictorSMS priority lock and thermal back-off be switched, and has a
**Reset to defaults** button. It is a preview: choices are not saved and are not connected to
real model runs.

## Rules in the simulation

| Rule | Behaviour |
|---|---|
| One resident base model | The base model loads once. Tasks switch by hot-swapping a LoRA adapter. |
| RAM budget | About 1.2 GB on 4 GB phones, about 800 MB on 3 GB phones, with 20% headroom kept free. The phone's free RAM also caps use. |
| Heavy models | At most 1. |
| Idle unload | The base model unloads after 90 s with no work. |
| Thermal | Warm: heavy jobs run reduced. Hot: all jobs reduced, heavy general jobs held until they cool or reach their deadline. Critical: template fallback. |
| Step-down | Full, then reduced, then template fallback. |
| VictorSMS lane | Priority lock on by default: waiting SMS jobs run before other jobs once the running job ends. |
| Interrupt allow-list | Empty by default, so nothing interrupts a running job. The owner will define it later. The SMS lane is never interrupted. |
| Deadlines | Hard about 2 min, Soon about 15 min, Can wait about 2 h, Scheduled (due at its time, then the Hard window). |
| Scheduling | Earliest deadline first. |
| Watchdog | A job that runs past its watchdog limit stops and gets a template fallback. |
| Fallback | Missed deadlines, RAM shortage and critical heat give a template or draft fallback. |
| PC offload | Off until a PC is paired, then big jobs only. If the PC is unavailable the job stays on the phone. SMS jobs never go to the PC. |
| Replies | Drafts for approval. Every result has `needsApproval = true` and `sent = false`. |

The shared base model (Qwen3 0.6B or 0.8B) stays unset until a phone test picks one.

## Not done

- The broker is not wired to llama.cpp, LiteRT-LM or the real model runtime.
- `inference.run` is not enabled, and no auto-send is wired.
- Memory numbers are simulated budgets, not measurements.
- Not tested on a phone or emulator.

Tests: `core-llm-local/src/test/.../broker/ModelBrokerStressTest.kt` (16 tests) and
`app/src/test/.../models/AdvancedModelSettingsTextTest.kt` (2 tests).

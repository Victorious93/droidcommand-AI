# Screen-control benchmark (`dca-screen-v1`)

A repeatable score for supervised phone control: how many short phone tasks a model completes through DroidCommand's
own safety gate. Added 2026-12-15 for the best-of-kind goal ("make best of its kind a number").

**What the score is.** Each task in `BenchmarkSuite.V1` (`core-benchmark`) starts the phone in a known state, gives
the goal to the real `SupervisedRun` (same prompt, planner parser, hand-back rules, blocked buttons and step limit as
the app), and lets the model propose one step at a time. The harness presses Approve in place of the owner. A task
**passes only if the phone's end state matches** (the right app in front, the right tab, the text in the box), never
because the model said it was done. Tasks whose app is not installed are skipped and do not count.

**What it is not.** It is not AndroidWorld and the numbers are not comparable with AndroidWorld results published for
Droidrun, Gemini or others. It is DroidCommand's own yardstick, useful for comparing models and catching regressions.
The harness lives only in the test APK (`androidTestImplementation(project(":core-benchmark"))`): the shipped app
still has no auto-approve.

## Tasks (v1)

| Id | Goal | Passes when |
|---|---|---|
| `open_contacts` | Open the Contacts app. | Contacts is in front |
| `open_clock` | Open the Clock app. | Clock is in front |
| `open_calendar` | Open the Calendar app. | Calendar is in front |
| `home_from_contacts` | Go back to the home screen. | The launcher is in front |
| `back_out_of_contacts` | Leave Contacts with Back. | The launcher is in front |
| `clock_timer_tab` | Open Clock and switch to Timer. | A `timer_setup` element is on screen |
| `contacts_new_name` | Start a new contact, type Ada, don't save. | A Contacts text box holds "Ada" |

Settings tasks are left out on purpose: supervised control hands system settings back to the owner.

## Planners

| `benchmark_planner` | What answers each step | Cost |
|---|---|---|
| `oracle` (default) | A scripted list of steps per task. Proves the harness and the screen backend. **Not an AI score.** | Free. CI runs this on every `:app` PR (emulator-smoke step 1c). |
| `pc` | Any OpenAI-compatible server, for example Ollama on your PC. | Free; your PC does the work. |
| `app` | The model Chat is set to on that phone: a cloud provider whose API key is saved in Settings, or the phone's own model. | A cloud key is billed per request: one request per step, at most about 56 for the full suite. |

CI never calls a model and never uses an API key.

## Run it

Use an emulator or a phone you are happy to have tapped. The run turns DroidCommand screen control on through the
shell, puts your previous accessibility setting back afterwards, and ends on the home screen. `contacts_new_name`
never saves the contact.

1. Build and install the app and the test APK (Android SDK needed):
   ```
   ./gradlew -PincludeAndroid=true :app:assembleDebug :app:assembleDebugAndroidTest
   adb install -r -t app/build/outputs/apk/debug/app-debug.apk
   adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
   ```
2. PC-hosted model (Ollama). On the PC, make Ollama listen on your network and pull a model, then point the phone at
   the PC's LAN or VPN address:
   ```
   OLLAMA_HOST=0.0.0.0 ollama serve
   ollama pull qwen2.5:14b
   adb shell am instrument -w \
     -e class ai.droidcommand.app.supervised.ScreenBenchmarkTest \
     -e benchmark_planner pc \
     -e benchmark_base_url http://192.168.1.50:11434 \
     -e benchmark_model qwen2.5:14b \
     ai.droidcommand.app.test/androidx.test.runner.AndroidJUnitRunner
   ```
   The model name is only an example; any model your PC can run works. `benchmark_key` is accepted for a server that
   needs one; it is passed on the adb command line, so it can end up in your shell history.
3. Paid API key. In the app, save the key in Settings and pick that provider and model on the Chat screen. Then run
   the same command with `-e benchmark_planner app` and no URL or model.
4. Only some tasks: add `-e benchmark_tasks open_clock,clock_timer_tab`.
5. Get the report:
   ```
   adb pull /sdcard/Android/data/ai.droidcommand.app/files/benchmark/ .
   ```
   Each run writes `report-<planner>-<time>.md` (a table with result, steps, model calls, seconds and why each task
   ended) and the same data as `.json`. Logcat tag `DCABENCH` shows the same lines while it runs.

## Status

Harness and suite: JVM-tested (`BenchmarkRunnerTest`, 9 tests on a pretend phone, including that a model saying "done"
without doing the work fails, that payment screens are still handed back, and that unusable replies end the task).
Oracle run on the CI emulator: see the PR and `emulator-evidence` → `benchmark-oracle-report.md`. **No model score
has been recorded yet**; the first one needs the owner's PC or key.

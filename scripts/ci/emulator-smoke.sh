#!/usr/bin/env bash
# Called from android-emulator.yml: script: bash scripts/ci/emulator-smoke.sh
#
# MANDATORY behavioural validation (a failure here fails the job, and therefore the release):
#   1. every required instrumented test below must PASS, judged by verify-instrumentation.py from the runner's raw
#      status stream. adb's exit status and a grep for "FAILURES!!!" are NOT used as evidence: adb returns 0 for a
#      crashed process, a runner that never started, and a run of zero tests (docs/CRASH_REPAIR_REPORT.md).
#   2. scripts/qa/startup-matrix.sh: cold starts with other fleet apps' ContentProviders absent, throwing, returning
#      null / malformed rows, or blocking; the app must stay alive with MainActivity resumed.
#   3. the screenshot walk (PrimaryScreensScreenshotTest, both tests; also the README images). It gates since 2026-11-25: it had
#      failed 11 of its steps unnoticed for days while the job stayed green, and the failures were test bugs a gate would have
#      shown at once. Judged by the same strict verifier. Screenshots and FAILED-<step>.png/.txt are pulled BEFORE the verdict,
#      so a red walk still leaves its evidence.
#
# Evidence kept in $OUT: raw runner logs, verdict summaries, sanitized crash/ANR logcat on failure, validation-summary.md.
set -euo pipefail

ROOT="${GITHUB_WORKSPACE:-$(pwd)}"
OUT="$ROOT/emulator-logs"
mkdir -p "$OUT"
# APP_APK / TEST_APK override the defaults (a local machine can hold a stale APK of another ABI under outputs/).
APP_APK="${APP_APK:-app/build/outputs/apk/debug/app-debug.apk}"
TEST_APK="${TEST_APK:-app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk}"
[[ -f "$APP_APK" ]] || APP_APK=app/build/intermediates/apk/debug/app-debug.apk
[[ -f "$TEST_APK" ]] || TEST_APK=app/build/intermediates/apk/androidTest/debug/app-debug-androidTest.apk
RUNNER=ai.droidcommand.app.test/androidx.test.runner.AndroidJUnitRunner
STARTS="${MATRIX_COLD_STARTS:-2}"

# One entry per mandatory test. Adding a test to the gate means adding it here; the count check then follows.
REQUIRED=(
  "ai.droidcommand.app.AssistantPanelTest#opensWithoutCallerTextAndCloses"
  "ai.droidcommand.app.MainActivityLaunchTest#launchesToResumedWithoutCrashing"
  "ai.droidcommand.app.ui.share.SharedImageDecoderTest#decodesOnlyMatchingBytesAndRefusesCancelledPreview"
  "ai.droidcommand.app.ui.share.SharedImageIntentTest#recognizesOnlyMatchingTemporaryContentUriOffer"
  "ai.droidcommand.app.ui.share.SharedTextIntentTest#acceptsOnlyMatchingFrameworkTextClip"
  "ai.droidcommand.app.ui.share.SharedTextIntentTest#rejectsAttachmentsAndNestedIntentsWithoutOpeningThem"
  "ai.droidcommand.app.ui.share.SharedTextIntentTest#manifestKeepsThePreviewInItsOwnProcess"
  "ai.droidcommand.app.StartupResilienceTest#survivesCorruptPersistedState"
  "ai.droidcommand.app.StartupResilienceTest#survivesRecreationAndBackgroundResume"
  "ai.droidcommand.app.StartupResilienceTest#everyPrimaryTabOpensAndStaysUsable"
  "ai.droidcommand.app.StartupResilienceTest#inAppBackReturnsToPreviousScreenWithoutExitingAtRoot"
  "ai.droidcommand.app.StartupResilienceTest#noTrustHintCoversTheTabBarWithoutVictorLaunch"
  "ai.droidcommand.app.StartupResilienceTest#repeatedActivityLaunchesStayAlive"
)

# The screenshot walk: one entry per test in PrimaryScreensScreenshotTest. Same rule as above.
WALK_REQUIRED=(
  "ai.droidcommand.app.PrimaryScreensScreenshotTest#capturePrimaryScreens"
  "ai.droidcommand.app.PrimaryScreensScreenshotTest#captureToolApprovalAndSet"
)

# Crash / ANR evidence with obvious secrets masked. Kept only when something failed.
save_failure_logs() {
  adb logcat -b crash,main,system -d -v threadtime 2>/dev/null \
    | grep -E "FATAL EXCEPTION|AndroidRuntime|ANR in|Process: |Caused by|	at ai\.droidcommand|DEBUG +: |signal [0-9]+" \
    | sed -E 's/(sk-[A-Za-z0-9_-]{8})[A-Za-z0-9_-]+/\1.../g; s/([Bb]earer )[A-Za-z0-9._~+\/=-]+/\1.../g; s/([?&](key|token|api_key)=)[^& ]+/\1.../g' \
    > "$OUT/crash-logcat.txt" || true
  adb shell getprop > "$OUT/device-props.txt" 2>/dev/null || true
}

# Bound silent ADB stalls and preserve the failing stage in uploaded evidence.
stage() {
  echo "[$(date -u +%FT%TZ)] $*" | tee -a "$OUT/stages.log"
}
bounded() {
  local limit="$1"
  shift
  stage "Starting: $*"
  local rc=0
  timeout --kill-after=15s "$limit" "$@" || rc=$?
  if (( rc != 0 )); then
    stage "Failed (exit $rc): $*"
    timeout --kill-after=5s 30s adb devices -l >> "$OUT/stages.log" 2>&1 || true
    return "$rc"
  fi
  stage "Completed: $*"
}
bounded 120s adb wait-for-device
stage "Waiting for boot completion"
bounded 180s bash -c 'until [[ "$(timeout 15s adb shell getprop sys.boot_completed | tr -d "\r")" == "1" ]]; do sleep 2; done'

# Streamed adb install: Gradle's connected split-installer failed on the 208 MB x86_64 APK locally
# ("Failed to install-write all apks").
apk_digest() {
  if command -v sha256sum >/dev/null; then
    sha256sum < "$1" | awk '{print $1}'
  else
    shasum -a 256 < "$1" | awk '{print $1}'
  fi
}
tested_digest=$(apk_digest "$APP_APK")
[[ "$tested_digest" =~ ^[0-9a-f]{64}$ ]] || exit 1
printf '%s\n' "$tested_digest" > "$OUT/tested-apk.txt"
bounded 600s adb install -r -t -d --no-incremental "$APP_APK"
bounded 300s adb install -r -t -d --no-incremental "$TEST_APK"

# CI-only independent sender; before app instrumentation starts the normal process.
if [[ "${GITHUB_ACTIONS:-}" == true ]]; then
  bash scripts/ci/image-share-fixture/run.sh "$OUT/image-share-cross-uid.log"
fi

# ---- 1. mandatory instrumented tests ------------------------------------------------------------------------------
req_args=()
for t in "${REQUIRED[@]}"; do req_args+=(--require "$t"); done
class_list="$(IFS=,; echo "${REQUIRED[*]}")"

# adb's own status is recorded but never trusted: set +e keeps the verdict in the verifier's hands.
set +e
timeout --kill-after=15s 900s adb shell am instrument -w -r -e class "$class_list" "$RUNNER" 2>&1 | tee "$OUT/instrument.log"
adb_status=${PIPESTATUS[0]}
set -e
echo "adb shell am instrument exit status: $adb_status (informational only)"

set +e
python3 -I scripts/ci/verify-instrumentation.py "$OUT/instrument.log" \
  "${req_args[@]}" --expect-count "${#REQUIRED[@]}" --summary "$OUT/instrument-verdict.md"
verdict=$?
set -e
if [[ $verdict -ne 0 || $adb_status -eq 124 || $adb_status -eq 137 ]]; then
  echo "::error::mandatory instrumented tests did not pass (see emulator-logs/instrument.log)"
  save_failure_logs
  exit 1
fi

# ---- 1b. mandatory accessibility screen-control check ------------------------------------------------------------
# Its own instrumentation process: a UiAutomation connected with default flags in the batch above would suppress
# accessibility services for that process. The test turns DroidCommand screen control on through `settings put secure`
# and puts the old value back; the delete below is a backstop in case the process died before its @After ran.
# The second test is phone control for coding agents: an MCP client on 127.0.0.1 with DroidCommand's own Allow/Deny
# screen tapped by UiAutomator (session Allow, a denied step, an allowed open_app step). It needs screen control too.
A11Y_TEST="ai.droidcommand.app.supervised.AccessibilityScreenControlTest#readsTheScreenScrollsAndGoesHomeWithoutShizuku"
AGENT_TEST="ai.droidcommand.app.supervised.agent.PhoneAgentControlTest#ownerAllowsTheSessionDeniesAStepAndAllowsTheNextOne"
set +e
timeout --kill-after=15s 420s adb shell am instrument -w -r -e class "$A11Y_TEST,$AGENT_TEST" "$RUNNER" 2>&1 | tee "$OUT/a11y-instrument.log"
a11y_status=${PIPESTATUS[0]}
set -e
adb shell settings delete secure enabled_accessibility_services > /dev/null 2>&1 || true
adb logcat -d -s A11YCONTROL:I AGENTCONTROL:I > "$OUT/a11y-logcat.txt" 2>/dev/null || true
set +e
python3 -I scripts/ci/verify-instrumentation.py "$OUT/a11y-instrument.log" \
  --require "$A11Y_TEST" --require "$AGENT_TEST" --expect-count 2 --summary "$OUT/a11y-verdict.md"
a11y_verdict=$?
set -e
if [[ $a11y_verdict -ne 0 || $a11y_status -eq 124 || $a11y_status -eq 137 ]]; then
  echo "::error::accessibility screen-control test did not pass (see emulator-logs/a11y-instrument.log)"
  save_failure_logs
  exit 1
fi

# ---- 1c. mandatory screen-benchmark harness check (scripted oracle, no AI) ----------------------------------------
# Runs docs/SCREEN_BENCHMARK.md's task set with the scripted oracle planner through the real SupervisedRun and the
# accessibility backend. It proves the harness and the backend; it is not an AI score. Real scores need a model
# (`benchmark_planner=pc` or `app`), which CI never calls.
BENCH_TEST="ai.droidcommand.app.supervised.ScreenBenchmarkTest#runsTheScreenBenchmark"
# Environment setup, as AndroidWorld does: grant the stock apps their own runtime permissions so a first-run
# permission prompt (which supervised control rightly hands back) does not stand in front of every task.
for grant in \
  "com.android.contacts android.permission.READ_CONTACTS" "com.android.contacts android.permission.WRITE_CONTACTS" \
  "com.android.contacts android.permission.GET_ACCOUNTS" "com.android.contacts android.permission.READ_PHONE_STATE" \
  "com.android.contacts android.permission.CALL_PHONE" \
  "com.android.calendar android.permission.READ_CALENDAR" "com.android.calendar android.permission.WRITE_CALENDAR" \
  "com.android.calendar android.permission.READ_CONTACTS"; do
  adb shell pm grant $grant > /dev/null 2>&1 || true
done
set +e
timeout --kill-after=15s 600s adb shell am instrument -w -r -e class "$BENCH_TEST" -e benchmark_planner oracle "$RUNNER" 2>&1 | tee "$OUT/benchmark-instrument.log"
bench_status=${PIPESTATUS[0]}
set -e
adb shell settings delete secure enabled_accessibility_services > /dev/null 2>&1 || true
mkdir -p "$OUT/benchmark"
adb pull /sdcard/Android/data/ai.droidcommand.app/files/benchmark/. "$OUT/benchmark/" > /dev/null 2>&1 || true
for f in "$OUT"/benchmark/*.md; do [[ -f "$f" ]] && cp "$f" "$OUT/benchmark-oracle-report.md"; done
for f in "$OUT"/benchmark/*.json; do [[ -f "$f" ]] && cp "$f" "$OUT/benchmark-oracle-report.txt"; done
set +e
python3 -I scripts/ci/verify-instrumentation.py "$OUT/benchmark-instrument.log" \
  --require "$BENCH_TEST" --expect-count 1 --summary "$OUT/benchmark-verdict.md"
bench_verdict=$?
set -e
if [[ $bench_verdict -ne 0 || $bench_status -eq 124 || $bench_status -eq 137 ]]; then
  echo "::error::screen benchmark harness check did not pass (see emulator-logs/benchmark-instrument.log and benchmark-oracle-report.md)"
  save_failure_logs
  exit 1
fi

# ---- 2. mandatory cold-start fault matrix -------------------------------------------------------------------------
FAKES="$OUT/fake-providers"
mkdir -p "$FAKES"
for mode in throw_iae throw_ise throw_security null_cursor malformed blob slow; do
  bash scripts/qa/fake-provider/build.sh "$mode" com.victorious.launch.theme fake.victorlaunch "$FAKES" > /dev/null
done
# The My PC tile reads a second foreign authority; probe the same failure shapes there.
for mode in throw_iae null_cursor malformed; do
  bash scripts/qa/fake-provider/build.sh "$mode" com.termux.victor.pc fake.victorsuite "$FAKES" > /dev/null
done
set +e
bash scripts/qa/startup-matrix.sh "$FAKES" "$STARTS" 8 | tee "$OUT/startup-matrix.tsv"
matrix=${PIPESTATUS[0]}
set -e
if [[ $matrix -ne 0 ]] || ! grep -q $'\tPASS\t' "$OUT/startup-matrix.tsv"; then
  echo "::error::startup fault matrix failed (see emulator-logs/startup-matrix.tsv)"
  save_failure_logs
  exit 1
fi

# ---- 3. mandatory screenshot walk ---------------------------------------------------------------------------------
# Runs after the cheaper checks so their verdicts are already on disk. Screenshots (and the FAILED-* dumps a failed step
# writes) are pulled BEFORE the verdict is read, so a red walk still uploads its evidence.
walk_args=()
for t in "${WALK_REQUIRED[@]}"; do walk_args+=(--require "$t"); done
walk_class_list="$(IFS=,; echo "${WALK_REQUIRED[*]}")"

set +e
timeout --kill-after=15s 900s adb shell am instrument -w -r -e class "$walk_class_list" "$RUNNER" 2>&1 | tee "$OUT/screenshot-instrument.log"
walk_status=${PIPESTATUS[0]}
set -e
mkdir -p "$ROOT/emulator-screenshots"
adb pull /sdcard/Android/data/ai.droidcommand.app/files/screenshots/. "$ROOT/emulator-screenshots/" || true

set +e
python3 -I scripts/ci/verify-instrumentation.py "$OUT/screenshot-instrument.log" \
  "${walk_args[@]}" --expect-count "${#WALK_REQUIRED[@]}" --summary "$OUT/screenshot-verdict.md"
walk_verdict=$?
set -e
if [[ $walk_verdict -ne 0 || $walk_status -eq 124 || $walk_status -eq 137 ]]; then
  echo "::error::screenshot walk did not pass (see emulator-logs/screenshot-instrument.log and the FAILED-* files in the emulator-screenshots artifact)"
  save_failure_logs
  exit 1
fi

# ---- 4. mandatory live fleet check: DroidCommand AI -> the real VictorSuite shell broker -------------------------------
# Last on purpose: installing VictorSuite (package com.termux) adds the real fleet providers the startup matrix simulates,
# and this step switches adbd to root. The test drives VictorSuite's own owner screens (switch, trust, approval) with
# UiAutomator and stands in for the VictorLinux coordinator; see VictorSuiteLiveShellTest. VictorSuite's APK is built from a
# pinned commit by android-emulator.yml's victorsuite-apk job, because no VictorSuite release has the broker yet.
VICTORSUITE_APK="${VICTORSUITE_APK:-$ROOT/victorsuite-apk/victorsuite-x86_64-debug.apk}"
LIVE_TEST="ai.droidcommand.app.fleet.VictorSuiteLiveShellTest#oneShotRunsInsideVictorSuiteOnlyAfterTheOwnersAllow"
live_ran=false
if [[ -f "$VICTORSUITE_APK" ]]; then
  bounded 600s adb install -r -t -d --no-incremental "$VICTORSUITE_APK"
  # VictorSuite's settings screen is not exported; on a phone the owner opens it from VictorSuite's drawer.
  bounded 60s adb root
  bounded 120s adb wait-for-device
  bounded 120s bash -c 'until [[ "$(timeout 15s adb shell id -u 2>/dev/null | tr -d "\r")" == "0" ]]; do sleep 2; done'
  # The test's own shell commands are not root, so the screen is opened here; the test waits for it.
  { adb shell am start -W -n com.termux/com.termux.victor.shellbroker.android.ShellBrokerSettingsActivity 2>&1 || true; } | tee "$OUT/victorsuite-settings-start.log"
  grep -q "Status: ok" "$OUT/victorsuite-settings-start.log" || { echo "::error::could not open VictorSuite's Remote shell access screen as root"; save_failure_logs; exit 1; }
  set +e
  timeout --kill-after=15s 600s adb shell am instrument -w -r -e class "$LIVE_TEST" -e victorsuite_live 1 "$RUNNER" 2>&1 | tee "$OUT/victorsuite-live-instrument.log"
  live_status=${PIPESTATUS[0]}
  python3 -I scripts/ci/verify-instrumentation.py "$OUT/victorsuite-live-instrument.log" \
    --require "$LIVE_TEST" --expect-count 1 --summary "$OUT/victorsuite-live-verdict.md"
  live_verdict=$?
  set -e
  if [[ $live_verdict -ne 0 || $live_status -eq 124 || $live_status -eq 137 ]]; then
    echo "::error::live fleet check against VictorSuite did not pass (see emulator-logs/victorsuite-live-instrument.log)"
    adb logcat -d -v threadtime 2>/dev/null | grep -E "ShellBroker|VictorSuiteLiveShellTest|TestRunner" | tail -200 > "$OUT/victorsuite-live-logcat.txt" || true
    # Printed to the job log too: Actions artifacts are not always reachable for whoever reads the failure.
    echo "---- foreground activity"; adb shell dumpsys activity activities 2>/dev/null | grep -E "mResumedActivity|mFocusedActivity" | head -5 || true
    echo "---- crash buffer (com.termux / ai.droidcommand)"; adb logcat -b crash -d -v brief 2>/dev/null | grep -A25 -E "Process: (com.termux|ai.droidcommand)" | head -80 || true
    save_failure_logs
    exit 1
  fi
  live_ran=true
elif [[ "${GITHUB_ACTIONS:-}" == true ]]; then
  echo "::error::VictorSuite APK missing at $VICTORSUITE_APK; the live fleet check is mandatory in CI"
  exit 1
else
  echo "Skipping the live fleet check: set VICTORSUITE_APK to a VictorSuite x86_64 debug APK to run it."
fi

# ---- validation summary: what was ACTUALLY executed, for the release notes ----------------------------------------
{
  echo "Emulator validation for commit \`${GITHUB_SHA:-unknown}\` ($(adb shell getprop ro.product.cpu.abi | tr -d '\r'), API $(adb shell getprop ro.build.version.sdk | tr -d '\r')):"
  cat "$OUT/instrument-verdict.md"
  echo "- Cold-start fault matrix, ${STARTS} cold starts per scenario: $(grep -c $'\tPASS\t' "$OUT/startup-matrix.tsv") passed, $(grep -c $'\tFAIL\t' "$OUT/startup-matrix.tsv" || true) failed (scenarios: no companion, 7 VictorLaunch-theme provider fault shapes, 3 VictorSuite My PC provider fault shapes)."
  echo "- Accessibility screen control (read this app, scroll gesture, Home, read the launcher; no Shizuku) and phone control for coding agents (MCP on 127.0.0.1, owner Allow/Deny tapped):"
  cat "$OUT/a11y-verdict.md"
  echo "- Screen benchmark harness, scripted oracle (not an AI score):"
  cat "$OUT/benchmark-verdict.md"
  [[ -f "$OUT/benchmark-oracle-report.md" ]] && sed -n '3p' "$OUT/benchmark-oracle-report.md"
  echo "- Screenshot walk (every primary screen plus the approval and System Toolbox dialogs):"
  cat "$OUT/screenshot-verdict.md"
  if [[ "$live_ran" == true ]]; then
    echo "- Live fleet check, DroidCommand AI to VictorSuite's shell broker (VictorSuite commit \`$(cat "$ROOT/victorsuite-apk/REF" 2>/dev/null || echo local)\`; owner taps and the coordinator simulated):"
    cat "$OUT/victorsuite-live-verdict.md"
  fi
  [[ "$(apk_digest "$APP_APK")" == "$tested_digest" ]] || {
    echo "::error::APK changed during emulator validation" >&2
    exit 1
  }
  echo "- Tested debug APK SHA-256: $tested_digest"
} > "$OUT/validation-summary.md"
echo "VALIDATION PASSED"

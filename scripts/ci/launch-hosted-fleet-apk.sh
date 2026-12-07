#!/usr/bin/env bash
# Run only on a fresh CI emulator. No wireless debugging or phone actions.
set -euo pipefail
apk="${1:?APK path required}"
timeout 600 adb install -r -t --no-incremental "$apk"
adb shell pm path ai.droidcommand.app | grep '^package:'
result="$(timeout 120 adb shell am start -W -n ai.droidcommand.app/.MainActivity | tr -d '\r')"
printf '%s\n' "$result"
grep -Fx 'Status: ok' <<<"$result"

# Reject a crash or a launch into a different app, not just a successful ActivityManager call.
for _ in {1..20}; do
    activities="$(timeout 15 adb shell dumpsys activity activities)"
    if grep -Eq '(topResumedActivity|mResumedActivity).*ai\.droidcommand\.app/' <<<"$activities" &&
        adb shell pidof ai.droidcommand.app >/dev/null; then
        shizuku_state="$(adb shell pm list packages moe.shizuku.privileged.api | tr -d '\r')"
        if grep -Fxq 'package:moe.shizuku.privileged.api' <<<"$shizuku_state"; then
            echo "Unexpected Shizuku installation"; exit 1
        fi
        echo "DroidCommand opened in the foreground without bundled Shizuku"
        exit 0
    fi
    sleep 2
done
echo "DroidCommand never reached the foreground" >&2
exit 1

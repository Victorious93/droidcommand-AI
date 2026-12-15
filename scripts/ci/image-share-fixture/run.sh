#!/usr/bin/env bash
# Compiles a separate synthetic sender APK only for the GitHub Actions emulator.
set -euo pipefail
[[ "${GITHUB_ACTIONS:-}" == true && "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]
out="${1:?evidence log required}"
sdk="${ANDROID_SDK_ROOT:-${ANDROID_HOME:?Android SDK is required}}"
bt="$sdk/build-tools/36.0.0"
api="$sdk/platforms/android-36/android.jar"
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
work="$(mktemp -d)"
pkg=ai.droidcommand.fixture.imagesender
installed=false
cleanup() {
  if [[ "$installed" == true ]]; then timeout 15s adb uninstall "$pkg" >/dev/null 2>&1 || true; fi
  rm -rf "$work"
}
trap cleanup EXIT
mkdir "$work/classes" "$work/dex"
javac --release 8 -classpath "$api" -d "$work/classes" "$here"/FixtureImages.java "$here"/ShareImageSmoke.java
jar cf "$work/fixture.jar" -C "$work/classes" .
"$bt/d8" --lib "$api" --min-api 28 --output "$work/dex" "$work/fixture.jar"
"$bt/aapt2" link -I "$api" --manifest "$here/AndroidManifest.xml" -o "$work/unsigned.apk"
(cd "$work/dex"; zip -q -j "$work/unsigned.apk" classes.dex)
"$bt/zipalign" -f 4 "$work/unsigned.apk" "$work/aligned.apk"
keytool -genkeypair -keystore "$work/ci.p12" -storetype PKCS12 -storepass fixture-only \
  -alias fixture -keyalg RSA -keysize 2048 -validity 2 -dname 'CN=Ephemeral Android test fixture' >/dev/null 2>&1
"$bt/apksigner" sign --ks "$work/ci.p12" --ks-pass pass:fixture-only \
  --out "$work/sender.apk" "$work/aligned.apk"
timeout 45s adb install --no-incremental "$work/sender.apk"
installed=true
timeout --kill-after=5s 70s adb shell am instrument -w -r "$pkg/$pkg.ShareImageSmoke" \
  | tr -d '\r' | tee "$out"
[[ "$(grep -Fxc 'INSTRUMENTATION_RESULT: image_share_cross_uid=PASS' "$out")" == 1 ]]
[[ "$(grep -Fxc 'INSTRUMENTATION_RESULT: image_share_lifecycle=PASS' "$out")" == 1 ]]
[[ "$(grep -Fxc 'INSTRUMENTATION_CODE: -1' "$out")" == 1 ]]
! grep -Eq '^INSTRUMENTATION_(RESULT: image_share_cross_uid_failure|FAILED|ABORTED)' "$out"

#!/usr/bin/env bash
# Verify the public debug identity and hosted-emulator package before upload.
set -euo pipefail
apk="${1:?APK path required}"
sdk="${ANDROID_HOME:-/opt/android-sdk}"
bt="$(find "$sdk/build-tools" -mindepth 1 -maxdepth 1 -type d -print | sort -V | tail -1)"
[[ -x "$bt/aapt2" && -x "$bt/apksigner" ]]

badging="$("$bt/aapt2" dump badging "$apk")"
grep -Eq "^package: name='ai\.droidcommand\.app' .*versionName='[0-9.]+-fleet-hosted-test'" <<<"$badging"
entries="$(unzip -Z1 "$apk")"
abis="$(awk -F/ '$1 == "lib" && $3 ~ /[.]so$/ {print $2}' <<<"$entries" | sort -u)"
[[ "$abis" == x86_64 ]] || { echo "Expected x86_64 native libraries only"; exit 1; }
[[ "$(stat -c %s "$apk")" -le 300000000 ]] || { echo "APK exceeds 300 MB"; exit 1; }
if grep -Eiq '(^assets/shizuku/|(^|/)libshizuku[.]so$|[.]apk$)' <<<"$entries"; then
    echo "Unexpected bundled Shizuku payload or nested APK"; exit 1
fi
certs="$("$bt/apksigner" verify --print-certs "$apk")"
digests="$(grep 'certificate SHA-256 digest' <<<"$certs" | grep -oiE '[0-9a-f]{64}' | tr 'A-F' 'a-f' | sort -u)"
expected=880051a6d95d38dd8d81e1931e1705480387d593c30943539968e6ef11a0c84d
[[ "$digests" == "$expected" ]] || { echo "Unexpected debug signer"; exit 1; }
echo "Verified ai.droidcommand.app, hosted QA marker, x86_64, pinned debug signer, and no nested APK"

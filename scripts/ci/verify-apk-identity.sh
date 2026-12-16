#!/usr/bin/env bash
# Verifies the identity of an APK before it is published or handed over.
#   verify-apk-identity.sh <apk> [expected-tag]      e.g. verify-apk-identity.sh app-arm64-debug.apk v0.1.7
# Checks: package id, versionName == tag (when a tag is given), versionCode == major*10000+minor*100+patch (and > 1),
# the signer is the expected certificate and the only signer, native ABIs, and that
# every native library is 16 KB page aligned (Android 15+ devices may use 16 KB pages; a 4 KB emulator cannot show this).
# The expected signer is DroidCommand's pinned debug certificate (docs/SIGNING.md) unless EXPECTED_SIGNER_SHA256 is set;
# a release_tag run sets it to the release certificate (vars.RELEASE_CERT_SHA256), colons and case ignored.
# Prints one `key: value` line per fact, exits 1 on any mismatch.
set -euo pipefail
APK="${1:?apk}"; TAG="${2:-}"
SDK="${ANDROID_HOME:-/opt/android-sdk}"
BT="$(ls -d "$SDK"/build-tools/*/ | sort -V | tail -1)"
EXPECTED_PACKAGE=ai.droidcommand.app
# docs/SIGNING.md: DroidCommand's own debug identity (not a release key, not a fleet key).
DEBUG_CERT=880051a6d95d38dd8d81e1931e1705480387d593c30943539968e6ef11a0c84d
EXPECTED_CERT="$(tr -d ':[:space:]' <<<"${EXPECTED_SIGNER_SHA256:-$DEBUG_CERT}" | tr 'A-F' 'a-f')"
[[ "$EXPECTED_CERT" =~ ^[0-9a-f]{64}$ ]] || { echo "MISMATCH: EXPECTED_SIGNER_SHA256 is not a SHA-256 digest" >&2; exit 1; }
fail=0
bad() { echo "MISMATCH: $*" >&2; fail=1; }

badging="$("$BT"aapt2 dump badging "$APK" 2>/dev/null)"
pkg="$(sed -n "s/^package: name='\([^']*\)'.*/\1/p" <<<"$badging")"
vcode="$(sed -n "s/^package:.* versionCode='\([^']*\)'.*/\1/p" <<<"$badging")"
vname="$(sed -n "s/^package:.* versionName='\([^']*\)'.*/\1/p" <<<"$badging")"
abis="$(sed -n "s/^native-code: //p" <<<"$badging" | tr -d "'")"
echo "package: $pkg"; echo "versionName: $vname"; echo "versionCode: $vcode"; echo "native-code: $abis"
[[ "$pkg" == "$EXPECTED_PACKAGE" ]] || bad "package is '$pkg', expected $EXPECTED_PACKAGE"
[[ "$vcode" =~ ^[0-9]+$ ]] && (( vcode > 1 )) || bad "versionCode '$vcode' must be a number greater than 1 (every release up to v0.1.6 shipped 1)"
if [[ -n "$TAG" ]]; then
  [[ "$TAG" == "v$vname" ]] || bad "tag '$TAG' does not match versionName '$vname'"
fi
if [[ "$vname" =~ ^([0-9]+)\.([0-9]+)\.([0-9]+)$ ]]; then
  want=$(( BASH_REMATCH[1] * 10000 + BASH_REMATCH[2] * 100 + BASH_REMATCH[3] ))
  [[ "$vcode" == "$want" ]] || bad "versionCode $vcode does not follow major*10000+minor*100+patch ($want for $vname)"
else
  bad "versionName '$vname' is not x.y.z"
fi

# apksigner's wording differs between build-tools versions ("Signer #1 certificate SHA-256 digest: ..." and
# "Signer (minSdkVersion=28, maxSdkVersion=2147483647) certificate SHA-256 digest: ..."), so take the 64-hex digest
# from every line that mentions it instead of matching one prefix.
certs="$("$BT"apksigner verify --print-certs "$APK" 2>&1 | grep -v '^Picked up' || true)"
digests="$(grep 'certificate SHA-256 digest' <<<"$certs" | grep -oiE '[0-9a-f]{64}' | tr 'A-F' 'a-f' | sort -u)"
signers="$(grep -c . <<<"$digests" || true)"
echo "signer-sha256: ${digests:-none} (distinct signers: $signers)"
[[ "$signers" == "1" ]] || bad "expected exactly one signer, saw $signers"
[[ "$digests" == "$EXPECTED_CERT" ]] || bad "signing certificate '${digests:-none}' is not the expected certificate $EXPECTED_CERT"

# 16 KB pages: Android 15+ phones may use them, and only 64-bit ARM phones do. A 4 KB emulator cannot show this, so check
# the files. arm64-v8a is a hard requirement (the phone APK); other ABIs in a multi-ABI build are reported, not enforced.
if READELF="$(ls "$SDK"/ndk/*/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-readelf 2>/dev/null | head -1)" && [[ -n "$READELF" ]]; then
  tmp="$(mktemp -d)"; trap 'rm -rf "$tmp"' EXIT
  unzip -q -o "$APK" 'lib/*' -d "$tmp" 2>/dev/null || true
  checked=0
  while IFS= read -r so; do
    abi="$(basename "$(dirname "$so")")"
    align="$("$READELF" -lW "$so" | awk '/LOAD/ {print $NF}' | sort -u | tr '\n' ' ')"
    for a in $align; do
      if [[ "$a" != "0x4000" && "$a" != "0x10000" ]]; then
        if [[ "$abi" == "arm64-v8a" ]]; then bad "$abi/$(basename "$so") has LOAD alignment $a (needs 0x4000 or more for 16 KB pages)"
        else echo "note: $abi/$(basename "$so") has LOAD alignment $a (not enforced for $abi)"; fi
      fi
    done
    [[ "$abi" == "arm64-v8a" ]] && checked=$(( checked + 1 ))
  done < <(find "$tmp" -name '*.so')
  echo "native-alignment: checked $checked arm64-v8a libraries"
fi
exit $fail

#!/usr/bin/env bash
set -euo pipefail

if [[ $# -ne 1 || ! -d "$1" ]]; then
    printf 'Usage: bash %s /path/to/aosp/frameworks/base/core/java\n' "$0" >&2
    exit 2
fi
parser_dir=$(cd -- "$1" && pwd)
repo=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)
fixture="$repo/fleet-draft-fixture"
core="$repo/core-communications/src"
package_path=ai/droidcommand/communications
doubles="$fixture/host-checks/installed-peer"

python3 "$fixture/host-checks/check_source_manifest.py"
python3 "$fixture/host-checks/test_stage_fixture_sources.py"

# Accept only the five AOSP Android 14 parser source files reviewed for this suite.
# No SDK, dependency resolver, or network access is used by the runner.
(
    cd -- "$parser_dir"
    sha256sum --check --strict --status <<'AOSP_SHA256'
c5de3f4eebdab3aab6813f994eaf4d3539f782235c1bfc4cc5e35fe2332ac58f  android/util/JsonReader.java
39125e4a72edbdb184f811ea98259625a869e969d9c7fce47f9a6441c927e80e  android/util/JsonScope.java
05c100694db201b65d3daef4458a940fe47d6a89df86e4d45a739b37cf553cbf  android/util/JsonToken.java
94a997b990db2e9dbdf090fade094dd3470231b0322f0dc4bd054db2446f31ea  android/util/MalformedJsonException.java
887d7b8b3587bb0f808ebc989419300a170e126cf950f86889c5ed1b959a52e7  com/android/internal/util/StringPool.java
AOSP_SHA256
) || {
    printf 'AOSP parser sources are missing or do not match android-14.0.0_r1.\n' >&2
    exit 2
}

build=$(mktemp -d)
trap 'rm -rf -- "$build"' EXIT
mkdir "$build/out" "$build/no-implicit-sources"
python3 "$fixture/host-checks/stage_fixture_sources.py" "$repo" "$build/isolated"
main_src="$build/isolated/java"
core_checks=(ArchiveDraftReceipt OwnerGrantScope DraftOnlyArchiveRoute DraftOnlyArchiveDispatch
    DraftOnlyOwnerConsent DraftOnlyPairedCaller DraftOnlyReviewTarget DraftOnlyVictorSmsPeer)
fixture_checks=(DraftOnlyFixtureLauncherActivity DraftOnlyBotsFixtureService DraftOnlyBotsMessenger DraftOnlyArchiveSelection DraftOnlyBotsReply DraftOnlyBotsReplay DraftOnlyBotsRequest DraftOnlySmsArchivePreview DraftOnlyBotsPairingActivity DraftOnlyAndroidBotsPairingFile DraftOnlyAndroidBotsEnrollment DraftOnlyAndroidBotsPairing DraftOnlyAndroidGrantFile DraftOnlyAndroidSmsPairing DraftOnlySmsReceipt
    DraftOnlySmsReply DraftOnlySmsRequest DraftOnlySmsRoundTrip DraftOnlySmsMessengerFrames DraftOnlySmsAndroidExchange DraftOnlyAndroidSmsEntry)
sources=(
    "$parser_dir"/android/util/{JsonReader,JsonScope,JsonToken,MalformedJsonException}.java
    "$parser_dir"/com/android/internal/util/StringPool.java
    "$doubles"/android/content/{Context,SharedPreferences,ComponentName,Intent,ServiceConnection}.java
    "$doubles"/android/os/{Bundle,Handler,Message,Messenger,Looper,IBinder,RemoteException}.java
    "$doubles"/android/app/{Activity,Service}.java
    "$doubles"/android/view/View.java
    "$doubles"/android/widget/{Button,EditText,LinearLayout,ScrollView,TextView}.java
    "$doubles"/android/content/pm/{ApplicationInfo,PackageInfo,PackageManager,Signature,SigningInfo}.java
    "$main_src/$package_path/DraftOnlyInstalledSmsPeer.java"
    "$main_src/$package_path/DraftOnlySmsBindGate.java"
    "$main_src/$package_path/DraftOnlyAndroidCaller.java"
    "$doubles/$package_path/InstalledSmsPeerChecks.java"
)
for class in "${core_checks[@]}"; do
    sources+=("$main_src/$package_path/$class.java" "$core/test/java/$package_path/${class}Checks.java")
done
for class in "${fixture_checks[@]}"; do
    sources+=("$main_src/$package_path/$class.java" "$fixture/src/test/java/$package_path/${class}Checks.java")
done

# Empty class/source paths keep the host classpath and implicit app sources out.
java -m jdk.compiler/com.sun.tools.javac.Main -proc:none \
    -classpath "$build/out" -sourcepath "$build/no-implicit-sources" \
    -d "$build/out" "${sources[@]}"

# javac can compile against host JDK APIs absent from old Android. Check the
# compiled fixture classes for this known API-33-only String call.
bytecode=$(java -m jdk.jdeps/com.sun.tools.javap.Main -classpath "$build/out" -p -c \
    ai.droidcommand.communications.DraftOnlyReviewTarget \
    ai.droidcommand.communications.DraftOnlySmsReceipt)
if grep -q 'java/lang/String\.isBlank:' <<< "$bytecode"; then
    printf 'Android 9 compatibility check: fixture calls String.isBlank (API 33).\n' >&2
    exit 1
fi

for class in "${core_checks[@]}" "${fixture_checks[@]}"; do
    java -ea -cp "$build/out" "ai.droidcommand.communications.${class}Checks"
done
java -ea -cp "$build/out" "ai.droidcommand.communications.InstalledSmsPeerChecks"
printf 'All %d host suites passed. Android transport and the three-app acceptance test were not run.\n' \
    "$(( ${#core_checks[@]} + ${#fixture_checks[@]} + 1 ))"

# Hosted Fleet debug APK

For an isolated x86_64 hosted emulator where the standard APK's embedded Shizuku payload
can be mistaken for the app to install. The **Hosted Fleet debug APK** workflow outputs
`droidcommand-fleet-hosted-test-x86_64` after checking identity, signer, ABI, size,
absence of nested APKs, and a real Android launch as `ai.droidcommand.app`.

This build is debug-signed, still uses DroidCommand's package and debug certificate, and
has a `-fleet-hosted-test` version suffix. It omits the embedded Shizuku server and
native starter, not the companion communications code. The release and standard debug
workflows are unchanged; this option cannot build a release APK. Use a **fresh**
emulator, not an upgrade: existing app storage can still contain an extracted payload.
Do not enable root or wireless debugging for the Fleet message test.

Local equivalent (Android SDK and JDK 21):

```sh
./gradlew :app:assembleDebug -PincludeAndroid=true -PfleetHostedTest=true -Pandroid.injected.build.abi=x86_64
bash scripts/ci/verify-hosted-fleet-apk.sh app/build/fleet-hosted-test/outputs/apk/debug/app-debug.apk
```

A successful launch is not three-app acceptance. Next run the
[SIM-free draft acceptance](https://github.com/Victorious93/VictorBots/blob/main/docs/FLEET_NO_SEND_SMOKE.md)
with the synthetic fixture, no live accounts, and Decline only in VictorSMS.

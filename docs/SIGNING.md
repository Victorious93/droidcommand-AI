# Signing

## Debug

`signing/droidcommand-debug.keystore` is **DroidCommand AI's own debug signing identity**. It is not a secret, not a release key, and **not a shared fleet keystore**.

- Alias: `androiddebugkey`
- Store/key password: `android`
- Algorithm: RSA 2048
- Distinguished name: `CN=DroidCommand Debug`
- Certificate SHA-256: `88:00:51:A6:D9:5D:38:DD:8D:81:E1:93:1E:17:05:48:03:87:D5:93:C3:09:43:53:99:68:E6:EF:11:A0:C8:4D`

`:app`'s debug `signingConfig` points at this file (`app/build.gradle.kts`). Every CI debug APK and every local `./gradlew :app:assembleDebug` build should carry that fingerprint, so a new debug build installs over an older one instead of failing with **App not installed**.

**One-time uninstall:** debug APKs built before this keystore landed used the default Android debug key (a random per-CI-runner identity). Those cannot be updated in place. Uninstall the old `ai.droidcommand.app` debug APK once, then install a build signed with this key.

## Release

Release keys are **not** in this repository. They stay in CI secrets (or a private store) and are not configured in `app/build.gradle.kts`. Do not reuse this debug keystore — or any fleet companion key — for release builds.

**Published releases must not use the debug key.** The debug keystore and its password are public, so anyone can sign an APK with them that installs over a debug-signed release, keeps its data and permissions, and passes every check that pins the debug certificate. Releases v0.1.10 and earlier were debug-signed.

A `release_tag` run of `.github/workflows/android-apk.yml` now stops before building unless these are set in the repository's Actions settings, then re-signs both APKs with that key and verifies the result against `RELEASE_CERT_SHA256`:

| Name | Kind | Value |
|---|---|---|
| `RELEASE_KEYSTORE_BASE64` | secret | the release keystore file, base64-encoded |
| `RELEASE_KEYSTORE_PASSWORD` | secret | keystore password |
| `RELEASE_KEY_ALIAS` | secret | key alias |
| `RELEASE_KEY_PASSWORD` | secret | key password |
| `RELEASE_CERT_SHA256` | variable | the release certificate's SHA-256 (colons allowed); not secret |

The owner creates the key on their own computer and keeps a backup offline; losing it means users must uninstall to update. One way:

```sh
keytool -genkeypair -v -keystore droidcommand-release.keystore -alias droidcommand-release \
  -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=DroidCommand AI"
keytool -list -v -keystore droidcommand-release.keystore -alias droidcommand-release | grep SHA256
base64 -w0 droidcommand-release.keystore   # paste into RELEASE_KEYSTORE_BASE64
```

**Before the first release-signed release:**

- Phones with a debug-signed release installed cannot update in place to a release-signed one (Android shows **App not installed**). Uninstall once, or add a v3 signing-key rotation lineage from the debug key to the release key in a follow-up.
- Fleet apps that pin DroidCommand's debug certificate (`KnownNodeSigningCatalog.DROIDCOMMAND_AI_DEBUG_SHA256` here, VictorSuite's `PcConsumerPins`) will not recognise a release-signed build until the release certificate is added to them. Add it, and stop treating the debug certificate as enforceable for release builds, once the key exists.

The intended shared-fleet RELEASE SHA-256 (`9E:A7:B3:14:94:5B:0A:62:97:15:6F:F7:06:E7:0C:0A:B1:B7:24:DE:06:D5:09:9C:A5:12:8A:B4:43:F7:2D:8D`) is firsthand verified for **HackerAI-Commander only**. For DroidCommand-AI itself it remains **[planned/unverified]** — documented on `KnownNodeSigningCatalog.SHARED_FLEET_RELEASE_SHA256`, not wired into `ai.droidcommand.app`'s expected certs. See `docs/FLEET_CONTROL.md`.

# Android VictoriousOS resource telemetry

DroidCommand-AI's optional **Fleet worker mode** binds to a VictoriousOS system service on demand. If present and authorized, it queries the Binder resource endpoint and sends the versioned `vos_resources` object with Fleet hello and heartbeat. The report contains resource numbers, not prompts, chats or files.

- Stock Android: service is absent, bind fails and the resource extension is omitted.
- VictoriousOS: service must be installed; DroidCommand must hold ROM-granted `os.victorious.permission.BIND_SYSTEM` and pass the service's signing-certificate policy.
- Phone owner-enabled Fleet worker and security/approval policy remain authoritative. Disabling the worker unbinds.
- `core-victoriousos` is a pure JVM contract/utility module; Android side uses the ROM AIDL v1 contract.
- The Android Binder adapter now also serves the shared GGUF model pool through the merged admission interface (PRs #375 and #377). It does **not** create a second model loader.
- A stable `IVictoriousSystemListener` is registered before exposing the ROM client as available. When DroidCommand's process dies, the ROM's `RemoteCallbackList` can notify its governor to cancel unfinished load reservations (VictoriousOS PR #15). If listener registration fails, model loading falls back to stock Android's RamFit policy instead of starting an untracked ROM reservation.
- Unbinding explicitly unregisters the listener. Profile and pressure callbacks currently execute no actions; they do not confer or silently perform remote privileges.
- Host and Android application CI are separate from real ROM validation. Physical-device Binder connection, process-death cleanup, GGUF memory performance, and ROM flashing remain unverified.

CI: `./gradlew :core-victoriousos:test :core-fleet-worker:test`; Android opt-in build requires SDK and `-PincludeAndroid=true`.

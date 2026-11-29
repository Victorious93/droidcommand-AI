# Android VictoriousOS resource telemetry

DroidCommand-AI's optional **Fleet worker mode** binds to a VictoriousOS system service on demand. If present and authorized, it queries the Binder resource endpoint and sends the versioned `vos_resources` object with Fleet hello and heartbeat. The report contains resource numbers, not prompts, chats or files.

- Stock Android: service is absent, bind fails and the resource extension is omitted.
- VictoriousOS: service must be installed; DroidCommand must hold ROM-granted `os.victorious.permission.BIND_SYSTEM` and pass the service's signing-certificate policy.
- Phone owner-enabled Fleet worker and security/approval policy remain authoritative. Disabling the worker unbinds.
- `core-victoriousos` is a pure JVM contract/utility module; Android side uses the ROM AIDL v1 contract.
- This integration is read-only. **GGUF load-admission override is not wired yet.**
- Android app build, emulator, physical-device connection and ROM flash need verification before these claims extend to hardware.

CI: `./gradlew :core-victoriousos:test :core-fleet-worker:test`; Android opt-in build requires SDK and `-PincludeAndroid=true`.

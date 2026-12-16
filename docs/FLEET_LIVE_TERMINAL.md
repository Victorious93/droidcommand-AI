# VictorLinux → DroidCommand-AI → VictorSuite: live terminal path

This integration uses three existing components rather than creating a second shell daemon:

1. **VictorLinux** owns the authenticated HTTPS coordinator and its `victor-fleet exec` and `victor-fleet terminal` commands.
2. **DroidCommand-AI** runs the opt-in paired fleet worker and dispatches the coordinator's terminal messages through `LiveFeatures`, using the actual `VictorSuiteBrokerClient`.
3. **VictorSuite** executes only through its exported `IShellBroker` AIDL service, which checks the calling UID and pinned signing certificate, remote-shell switch, and an **on-device owner approval** for each requested session. Its Binder callback streams output and real exit status back through DroidCommand's authenticated fleet connection.

## Phone-side wiring

- `FleetWorkerController` supplies one `VictorSuiteBrokerClient` to both `AndroidCapabilityProbe` and the `FleetWorkerEngine.liveFactory`.
- `AndroidCapabilityProbe` reports `terminal.session` and `shell.oneshot` as available only when the actual VictorSuite broker responds **enabled and confirms this caller's pinned certificate and both Terminal/One-shot scope grants**. Older broker builds lacking caller-specific authorization fields are deliberately treated as outdated. When absent, disabled, untrusted or outdated, the operations remain unavailable; app-private `hash_files` stays independent.
- `FleetWorkerEngine` passes the live factory into the already-existing `FleetWorker` handling, which validates the terminal binding hash and expiry before forwarding a request to the broker. There is no fallback to unrestricted `RUN_COMMAND`, untrusted intents, direct root access or a shell inside DroidCommand.
- Binder connections are reused and released when the worker is switched off or unpaired.

## Read-only Android preflight

In **DroidCommand-AI → Settings → Fleet worker → VictorSuite shell connection**, tap **Check VictorSuite connection**.

- This is a deliberate, read-only Binder capabilities query using a short-lived client separate from the live worker's connection. It does not turn on the fleet worker, connect to VictorLinux, request a shell, or execute commands.
- If missing or outdated, install/update VictorSuite. If permission is missing, use **VictorSuite → left drawer → Remote shell access** to enable requests and trust `ai.droidcommand.app` with its actual signing certificate and the **Terminal** and **One-shot** scopes.
- A ready result means the app can **request** shell sessions; the user still approves every request on the phone.
- For a coordinator-side check, run `victor-fleet doctor --device DEVICE_ID` from VictorLinux after the phone is paired and the fleet worker is enabled.

## Owner setup (real devices required)

1. Install compatible, signed VictorSuite and DroidCommand-AI builds on the Android device.
2. In VictorSuite, enable its shell broker's external/remote-shell access and explicitly trust/pair DroidCommand's app signing certificate as required by VictorSuite's broker settings.
3. On VictorLinux, enable the coordinator's LAN/VPN bind explicitly if the phone isn't on the coordinator's host; do not open an internet-facing unauthenticated port.
4. Run `victor-fleet pair` on VictorLinux. In DroidCommand-AI → Settings → Fleet worker, enter the pairing data and confirm the coordinator's full certificate fingerprint; enable the worker.
5. Verify the phone shows live `terminal.session` and `shell.oneshot` capabilities rather than an unavailable broker state.
6. Run `victor-fleet exec DEVICE_ID --shell 'printf hello'` on VictorLinux (consult `victor-fleet exec --help` for exact options). **Approve the requested command on the phone in VictorSuite.**
7. Check stdout and exit status on VictorLinux. Denial, revoked pairing, missing app, permission failure, timeout, and disconnection must not be reported as success.

## Verification scope

- The existing `core-fleet-worker` `LiveCoordinatorIntegrationTest` covers the real Python coordinator, Kotlin worker and HTTPS transport with a **fake** shell broker.
- New `FleetCapabilitiesTest` checks the live capability report and that a missing/disabled broker never claims a working terminal.
- `VictorSuiteLiveShellTest` (emulator CI, `scripts/ci/emulator-smoke.sh` step 4) covers the other half: the real Kotlin worker against the **real** VictorSuite APK (built from a pinned commit), its AIDL broker, owner switch, certificate-pinned trust, approval screen (Allow and Deny) and executor, with a fake coordinator relay. See [FLEET_REMAINING_WORK.md](FLEET_REMAINING_WORK.md#emulator-end-to-end-check-2026-12-16).
- CI compilation and JVM tests can validate the production Android wiring, but a physical-device test is still mandatory for the paired coordinator over the network, Android service lifecycle on a real phone, and newer Android versions (the emulator is API 28). Do not report hardware verification until exercised on the paired phone.

The fleet worker's task queue still owns other operations such as `hash_files`; the terminal protocol is a separate interactive/one-shot stream and does not bypass existing job authorization or batch approvals.

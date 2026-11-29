# VictoriousOS optional adapter (initial integration)

`:core-victoriousos` contains the pure-JVM contract for the future ROM system service. The adapter has no root requirement and its default `UnavailableClient` explicitly falls back to the existing stock-Android inference path.

The `FleetWorker` constructor now accepts an optional `vosResources: () -> JsonObject?` supplier. It sends the extension only when the caller supplies one; the default remains null. A throwing supplier cannot interrupt Fleet hello/heartbeat. VictorLinux protocol-major 1, minor 2 recognizes the optional field when its PR #60 is merged.

**Still required for real use:** generate Android AIDL from VictoriousOS contract v1; implement and bind an authenticated Android `VictoriousOsClient`; pass a `GovernorGate` to the existing GGUF load path without breaking prompt-fit handling; publish validated resource reports through the optional Fleet supplier; test on a real VictoriousOS build.

Until those steps are complete, **this module does not change RAM allocation, select a model, or remotely control a phone**. Existing security and approval systems remain authoritative.

Tests: `./gradlew :core-victoriousos:test :core-fleet-worker:test`.

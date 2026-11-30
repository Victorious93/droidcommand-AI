# Local GGUF inference as an opt-in Fleet worker operation

The `core-fleet-worker` module now defines a **not-yet-enabled** `inference.run` operation. It prepares a bounded request and delegates execution to an injected `FleetLocalInference` adapter. This is a source-level foundation; the Android application does **not** yet register the operation, and its live capability probe must not claim it is available.

## Job arguments (planned protocol extension)

```json
{
  "model_id": "owner-imported-model",
  "prompt": "Summarize this non-sensitive text",
  "max_tokens": 256
}
```

- `model_id` is an exact owner-imported model ID (1–96 safe ASCII characters); never a file path or remote URL.
- `prompt` is a nonblank UTF-8-compatible string of at most 8192 characters.
- `max_tokens` is an optional JSON **integer** from 1 to 512, defaulting to 256.
- No file artifacts are accepted by this operation. File access needs a separately consented workflow.
- The result carries at most 2000 characters and an explicit `truncated` boolean. It goes only to the owner-paired Fleet coordinator.

## Safety boundary

- A paired coordinator **cannot** execute this operation without the owner's enabled Fleet worker and the phone's existing `SecureToolExecutor` authorization.
- The operation declares `SecurityLevel.SENSITIVE`, `requiresConfirmation=true`, `requiredInitiator=REMOTE` and `batchable=false`. Each run requires a separate owner approval; no root access is requested.
- The operation runs **only** a locally installed model through the future Android adapter. It does not invoke cloud inference, shell commands, system tools, or a second model runtime.
- The new `FleetCancellationScope` carries the Fleet attempt's cancellation predicate through the synchronous secure-tool call. The local model adapter must pass it into the existing `LocalLlmProvider.stream(request, cancelled, onTextDelta)` method; cancelled partial text must not be reported as success.
- Generation output is returned to the paired coordinator and should be treated as shared information. The on-device approval interface must make this clear.

## Remaining work before advertising this capability

1. Wire an Android implementation to the **existing** `LocalModelRuntime.resources.pool`, checking the requested model ID against the current imported-model registry.
2. Advertise `inference.run` only if an actual imported model is available, the owner enables Fleet inference, and the device can execute it. Keep `max_concurrent=1` to avoid competing GGUF allocations.
3. Add cancellation, revocation, timeout, crash recovery, inference-policy and real-device tests.
4. Validate the coordinator's `inference.run` arguments and size limits match these declared constraints.

Do **not** call this a working Fleet inference feature or preinstall optional apps solely because these core contracts compile.

Tests: `./gradlew :core-fleet-worker:test` and the repository CI.

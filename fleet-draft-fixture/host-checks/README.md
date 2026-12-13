# Draft-only fixture host checks

Run on Linux with Bash, GNU sha256sum and JDK 17 or newer. Supply the
`core/java` directory of Android's
[android-14.0.0_r1 frameworks/base source](https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-14.0.0_r1/core/java/).
Only `android/util/{JsonReader,JsonScope,JsonToken,MalformedJsonException}.java`
and `com/android/internal/util/StringPool.java` are needed. The runner verifies
their digests before compilation and does not fetch anything.

```sh
bash fleet-draft-fixture/host-checks/run-host-checks.sh /path/to/frameworks/base/core/java
```

The runner compiles an explicit allowlist into a temporary directory, then runs
the request, receipt, pairing, grant, and round-trip checks. It compiles the real
pairing parser, not the older host stub in `installed-peer`. Android context and
package and Messenger APIs are doubles; the round trip supplies replies through a fake exchange.
The Messenger framing checks validate the typed request wrapper and reply UID,
not Android Binder or callback scheduling. The exchange tests exercise binding,
disconnect, deadline, and cleanup source against test doubles, not a real device. The fake exchange
also tests explicit component selection and rechecks consent immediately before dispatch.
The typed inbound entry is checked using fake Android caller identity. No actual
inbound Android service, manifest, APK, or three-app handoff is tested.

The fixture keeps a single owner-approved VictorBots pairing in its own
app-private file. It never imports production pairing preferences or the
password-pairing vault. An absent, disabled, changed, oversized, malformed, or
symlinked pairing is refused. The isolated local owner session previews the
installed signer and only accepts an explicit digest confirmation after a
fresh UID/signer check. It writes a synced temporary file, atomically replaces
the pairing, and acknowledges only success. Revocation clears pending review,
removes the active record, and is observed by existing readers on the next
check. A valid pairing alone cannot grant archive or draft permission.

The future owner screen must compare the preview with independently trusted
artifact evidence, keep the session local, discard it when closed and surface
any failure to save or revoke. Android filesystem behavior, the owner screen,
archive discovery, the service entry point, and packaged isolation are not
verified by these host checks.

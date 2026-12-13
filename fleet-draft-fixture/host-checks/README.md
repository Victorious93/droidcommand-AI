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

The fixture reads only its own app-private, single-pairing record for VictorBots.
It never imports the production password-pairing vault or establishes a pairing.
An absent, disabled, changed, or malformed pairing must refuse the draft flow.
An owner-controlled fixture enrollment UI and the Android service entry point are
still required. A valid record alone cannot grant archive or draft permission.

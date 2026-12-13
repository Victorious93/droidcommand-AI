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

The isolated owner screen asks for the signer digest from independently
trusted artifact evidence and never prefills it from the installed signer.
Changing the signer during review, providing the wrong digest, or leaving
and resuming without another review cannot create a pairing. The host runner
exercises the screen against tiny Android API doubles. A future isolated
manifest must register it as non-exported and launch it only from a local
owner flow. Android rendering and filesystem behavior, archive discovery,
the inbound service entry point, packaged isolation and the actual three-app
handoff are not verified here.

Exact saved-conversation discovery has a separate request frame: one known
opaque conversation ID, no provider filter or general list. It needs current
READ_MESSAGES consent scoped to that ID alone; unscoped consent and a denied
exact lookup must not fall back to a broad read. The typed Android entry and protected downstream exchange accept only
the selected ID and one non-group SMS metadata row matching the fixture's
message count and timestamp. Neither the title nor other archive fields are
returned. The host tests cannot establish the actual archive contents. Use
the canonical synthetic XML on an isolated device after APK verification.
An exported Binder entry, package proof, and three-app run remain undone.

Staging needs a successful exact preview in this broker session for the same
conversation and the same installed, owner-paired VictorSMS receiver. Preview
and draft request IDs must be distinct. The read and create-draft grants are
both rechecked at dispatch and before confirming the receipt. A failed
preview refresh clears the selection. The one-draft reservation and no-retry
behavior still apply. This is host source coverage, not a device handoff.

The inbound decoder accepts the current VictorBots v1 manual request shapes.
A familiar list UI limit is not search authority: the decoder replaces it
with the fixture ID from local owner configuration or refuses if it is absent.
It accepts only discovery, exact list, synthetic draft stage and status.
Actor claims, receipt retries, generic automation, and arbitrary text are
not accepted. The decoder neither opens a service nor consumes replay nonces;
the future authenticated entry must bound replay at dispatch and use only
typed replies. Real local fixture selection and its manifest are still needed.

The standalone replay gate accepts each fresh call ID and nonce only once
across the session. It refuses stale calls, backward clock jumps, and new
calls at capacity instead of dropping a still-live claim. Keep it after
current pairing verification with one instance for the session. It has no
persistent state and is not yet wired into Android request dispatch. The
dispatcher must bound queueing and recheck freshness before transport;
an in-memory replay gate is not evidence of restart durability.

The bounded reply formatter projects only the verified synthetic selection,
the exact staged draft ID, or the receiver's typed review status. Decline
and expiry remain distinct; no reply confirms delivery. Generic refusal
returns no archive data or reason. These checks cover the outgoing wire
shape; authenticated dispatch, readiness checks, and the Android endpoint
still have to be wired before the fixture can answer a real peer.

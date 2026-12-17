# Draft-only fixture host checks

Run on Linux with Bash, GNU sha256sum, Python 3 and JDK 17 or newer. Supply the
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
inbound Android service is installed; lifecycle coverage uses host doubles. No merged manifest,
APK, or three-app handoff is tested.

The fixture keeps a single owner-approved VictorBots pairing in its own
app-private file. It never imports production pairing preferences or the
password-pairing vault. An absent, disabled, changed, oversized, malformed, or
symlinked pairing is refused. The isolated local owner session previews the
installed signer and only accepts an explicit digest confirmation after a
fresh UID/signer check. It writes a synced temporary file, atomically replaces
the pairing, and acknowledges only success. Revocation clears pending review,
removes the active record, and is observed by existing readers on the next
check. A valid pairing alone cannot grant archive or draft permission.

VictorSMS has a separate owner-confirmed receiver pairing in this same local
setup screen. The fixture reads only its own committed receiver file, not
production pairing preferences. It confirms a fresh package UID and current
signer before saving a pin. Each confirmation changes the request correlation
label; the real identity remains the installed package, pinned signer and OS
UID. Revocation blocks further receiver exchanges. This does not provision
archive read or draft grants here or grant bridge access in VictorSMS.

The isolated owner screen asks for the signer digest from independently
trusted artifact evidence and never prefills it from the installed signer.
Changing the signer during review, providing the wrong digest, or leaving
and resuming without another review cannot create a pairing. The host runner
exercises the screen against tiny Android API doubles. The fixture source manifest registers it as non-exported. The app icon opens
an inert screen; a tap on **Open local setup** launches it with a fresh explicit
intent. The launcher does not read its incoming intent, start the broker, or
authorize pairing or access. Android rendering and filesystem behavior, archive discovery,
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
No Binder entry has been built or installed. Package proof and the three-app run remain undone.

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
the worker entry below owns dispatch. The isolated packaging and merged manifest are still needed.

One worker-side framed entry now authenticates the OS-stamped paired
VictorBots caller before reading any owner configuration or admitting a
nonce. It handles only discovery, exact preview, stage, and review status.
The same fixture entry owns the bounded replay cache: expired requests,
clock rollback, duplicates, and capacity exhaustion fail closed without
retry. Current pairing, the exact local selection and request expiry are
checked again at the protected receiver bind and before a result leaves.
Status reads require the confirmed draft to belong to the current selection
and the receiver pairing and installed UID that acknowledged the draft.
A replacement receiver is not queried, even if it has the same signer.

Host integration tests exercise the real decoder, replay gate, dispatch,
consent, and wire projection using OS and receiver doubles. The response
returns only the selected conversation, the exact queued ID, or its typed
review result. Owner decline and expiry remain distinct; nothing reports a
send or delivery. Replay state is not durable. The service-source checks do
not establish an Android manifest, APK, or three-app acceptance.

The fixture now reads only its own fixed-size, app-private owner-selection
record. The owner must separately confirm the exact ID from the canonical
synthetic import. The stored selection is atomically replaced or revoked;
a new confirmation always generates a new run marker, even for the same
ID. The current entry refuses a changed or revoked selection and cannot
reuse the prior preview or draft under a fresh mark. This is not a grant
and cannot prove which data was imported. The fixture owner screen now
provides separate controls to confirm or revoke the selection; it never
prefills or echoes the ID and clears unsubmitted input when leaving. The
controls do not provide a launcher or an external enrollment envelope. No Binder
request can create or select a record.

The local archive store now has a separate consent projection
for precisely one synthetic archive, one caller and only READ_MESSAGES and
CREATE_DRAFTS. It refuses a stale selection and expires after 30 minutes.
Confirming or revoking consent changes the generation so an old broker run
cannot carry over. Selecting an archive alone does not create a grant. The
private owner screen now reviews the exact selected archive and both
installed peer identities before a separate confirmation. Leaving the screen
invalidates pending review. Re-pairing either peer or revoking its pairing
first clears consent. This is the Messenger runtime’s only local grant
source. Capability discovery does not lock a selection; the first valid,
authorized call locks the current selection and grant generation for that
service instance. A new owner grant after a real call requires a fresh service
instance; the old run’s preview and status cannot carry over. VictorSMS still needs its own
independent approval and synthetic archive selection; this is not a way to
authorize sends or read live conversations.

The service source implements only the existing VictorBots Messenger action,
with a single worker and no application work backlog. It copies the framework
UID and bounded request/reply envelope before handing work off; UID claims,
extra keys, wrong message types and requests with no reply are refused. It
discards overload and does not retry when the reply fails. Closing the service
invalidates the dispatch guard and interrupts in-flight work; a previously
forwarded draft is not recalled. One binder instance owns the run state.
There is no manifest registration, generic bridge, carrier send, root, shell,
or route to the normal DroidCommand service. Host tests are not Binder proof.

The fixture's source manifest declares only the non-exported owner activity,
an inert launcher with only the MAIN/LAUNCHER filter, the scoped Messenger
service, and visibility for VictorBots and VictorSMS. It declares no Android
permissions, backups, providers, or receivers.
The host checker fails closed on other declarations, component changes, and
extra intent actions. This does not validate an Android merged manifest,
the build's application ID, SDK compatibility, dependencies, bytecode, or
signer. The dedicated fixture workflow below does not build the normal app. Keep
the production manifest and its build entry points unchanged; separately verify
the exact package and assembled artifact before the three-app test.

For source staging only, use a disposable directory outside the checkout:

```sh
work=$(mktemp -d)
python3 fleet-draft-fixture/host-checks/stage_fixture_sources.py "$PWD" "$work/src"
```

The staged tree contains the guarded source manifest and only the enumerated
Java files from the fixture and core communications. Staging rejects a
pre-existing destination, missing or linked input, unlisted fixture files,
and manifest changes that violate the existing component allowlist. It does
not copy Android doubles, test code, or the rest of core communications.
Use a fresh directory after a failed write. The host runner compiles this
staged source with separate doubles. That is a source closure check, not
proof of Android SDK compatibility or of artifact isolation. A future
standalone Android build must use this staged tree, not the root app.

The `--android-project` option adds the two reviewed Gradle templates around
the same source tree. It does not invoke Gradle or copy the root project,
wrapper, local settings, signing material, or test doubles. It uses the
[AGP 8.13](https://developer.android.com/build/releases/agp-8-13-0-release-notes)
baseline from the main app without inheriting its build configuration. The
only non-platform library requested is the documented
[Java API backport](https://developer.android.com/studio/write/java11-default-support-table)
for collection APIs. The fixture is configured for API 28+ and only an
unsigned, non-debuggable release candidate. This source configuration does
not prove API 28 compatibility; use Android SDK lint and exact packaged
class/dependency verification before treating an artifact as eligible.
The host runner guards the two draft identity paths against a direct call to
[Android's API-33 `String.isBlank()`](https://developer.android.com/reference/java/lang/String#isBlank()).
Blank inputs are still rejected, including Unicode whitespace. This focused
bytecode guard is not a full Android API scan.

```sh
work=$(mktemp -d)
python3 fleet-draft-fixture/host-checks/stage_fixture_sources.py "$PWD" "$work/project" --android-project
```

The package matches DroidCommand for peer discovery, not as an upgrade path.
Do not install it over the normal app. The dedicated source-branch CI only
assembles an unsigned APK and inspects its packaged manifest, archive and DEX
class inventory. It uploads the package digest and evidence, not the APK.
A successful run is not a signed candidate or evidence for a device test.
It does not run the regular app build or use a signing key.

The evidence also records SHA-256 for every allowed ZIP entry, keyed by exact
entry name. [APK v2/v3 signing](https://source.android.com/docs/security/features/apksigning/v2)
adds a block outside the listed entries. For a future locally signed candidate,
rerun the same package verifier on the signed bytes and compare the complete
`payload_sha256` map to the independently verified CI evidence from the exact
reviewed revision. Missing, extra, or changed entries are a refusal; the
whole-file hashes will differ after signing. Separately verify the signed
candidate with [Android apksigner](https://developer.android.com/tools/apksigner)
and an already trusted certificate fingerprint, then check the exact
artifact pins, target API and peer identity before any authorized device test.
The payload map does not verify a signature, a key, or an installed handoff.

Pass `--ci-evidence`, `--ci-archive-sha256`, and `--ci-commit` together to
enforce that comparison instead of comparing digests by hand. Take the ZIP
digest and exact head from the successful Actions run, not from the candidate
or an unverified download. Reports with duplicate JSON fields (including
payload entry names) or non-JSON constants are refused.
`ci_payload_match: true` does not change
`signer_verified: false` or `device_tested: false`.

### Signer handoff for an isolated test device

The two peers have separate trust decisions. In VictorBots, **DroidCommand
link → Trusted DroidCommand certificate SHA-256 → Save pin** sets the exact
single certificate its communications transport will accept. In VictorSMS,
the pairing registry uses the Android-reported package and certificate from
the pending caller. Match both to independent signer evidence before approval
and enable only **Drafts** and **Archive read**, never **Send**. The fixture
also requires separate owner-approved VictorBots and VictorSMS pins. A
matching package or a matching pin does not itself grant any permission.

Use a dedicated, owner-controlled test certificate on a separate device
profile that does not have the normal DroidCommand app or its data. Do not
use a production signing key, the default VictorBots debug pin, or the
installed app's **Show installed fingerprint** as the source of trust.
Establish the expected public certificate digest from the owner-controlled
signing source before receiving the candidate APK. Do not commit, upload,
or send a keystore, its password, or private key. No test signer has been
enrolled by this workflow.

Rebuild the staged project at the exact successful commit in a trusted
environment, without altering the manifest, ZIP entries, or verifier. Align
the unsigned APK before signing, then validate the signed output against the
pinned CI payload map. With the trusted Android SDK tools and an independently
established test certificate, run both checks on the same private APK snapshot:

```sh
python3 fleet-draft-fixture/host-checks/verify_fixture_apk.py "$signed_apk" \
  --apkanalyzer "$apkanalyzer" --dexdump "$dexdump" \
  --ci-evidence "$evidence_zip" --ci-archive-sha256 "$evidence_sha256" \
  --ci-commit "$evidence_commit" --apksigner "$apksigner" \
  --trusted-signer-sha256 "$owner_test_cert_sha256" --device-api "$device_api"
```

Signed verification requires every CI pin and signer option. It accepts one
independently pinned, nonrotating v2/v3 signer at the exact specified API.
Apksigner warnings, absent or ambiguous signer evidence, and rotation are
refusals for this fixture. The report contains the signed APK SHA-256,
certificate SHA-256 and checked API; `device_tested` remains false. This
does not enroll the signer, establish peer trust or check the device ABI.
Record that ABI in the separate three-APK preflight and compare the APK bytes
against the reported SHA-256 before using them. If rebuilding or
signing changes an allowed payload entry, or the signer or peers cannot be
independently pinned, stop. Do not change the production app, its current
pin, or any existing pairing to get past a mismatch.

This path describes local preparation, not permission to use a device.
Keep the hosted file picker closed. Do not install until the isolated
device is authorized, all three artifacts meet the preflight checks, and
the synthetic archive can be supplied without real messages or accounts.

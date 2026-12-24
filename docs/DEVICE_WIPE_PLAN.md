# Inactivity wipe and remote wipe — plan (Victorious Framework)

Status: **planned, nothing built.** Agreed with Victorious on 23 December 2026: build after the COMPANION_EXEC
Shizuku work, phase by phase, starting with a work-profile-only wipe so nothing on the main phone can be erased by
accident. Victorious asked for rooted and non-rooted tiers.

## What Android allows (checked 23 Dec 2026)

| Fact | Confidence | Source |
|---|---|---|
| `DevicePolicyManager.wipeData` called from a managed (work) profile wipes that profile and its data. | [Certain] | `wipeData(int, CharSequence)` reference text |
| Called from the primary user or last full user by an app targeting Android 14 (`UPSIDE_DOWN_CAKE`) or later, `wipeData` throws `IllegalStateException`. | [Certain] | same |
| `wipeDevice` (API 34) is for a device owner or an organization-owned profile owner that declared `USES_POLICY_WIPE_DATA`; it needs `MANAGE_DEVICE_POLICY_WIPE_DATA`. | [Certain] | `wipeDevice(int)` reference text |
| Only the profile owner of a work profile can call `wipeData` for it. Island (or any other work-profile app) owns its own profile, so DroidCommand cannot wipe that profile through DevicePolicyManager. | [Certain] (follows from the caller rules) | same |
| A phone has one work (managed) profile at a time. | [Likely] | not re-checked against a current doc |
| A component marked `android:directBootAware="true"` can receive `LOCKED_BOOT_COMPLETED` after a restart, before the user unlocks, and can read device-protected storage (`createDeviceProtectedStorageContext()`). | [Certain] | Android "Support Direct Boot mode" page |
| After a reboot, a work profile's credential-encrypted data stays unreadable until the user unlocks, and its profile owner cannot run before then. | [Likely] | inferred from Direct Boot rules, not tested |

Sources: Android `DevicePolicyManager.wipeData` and `wipeDevice` reference (read through
https://learn.microsoft.com/en-us/dotnet/api/android.app.admin.devicepolicymanager.wipedata?view=net-android-37.0 and
https://learn.microsoft.com/en-us/dotnet/api/android.app.admin.devicepolicymanager.wipedevice?view=net-android-37.0, which
quote the Android Javadoc), and https://developer.android.com/training/articles/direct-boot.

## Tiers: what works and what does not

| Tier (from `ExecTiers` / `ShizukuManager` / root detection) | Inactivity wipe | Remote wipe | Does not work |
|---|---|---|---|
| **None (no Shizuku, no root)** | Wipe a work profile that DroidCommand itself owns (`wipeData` from inside that profile). Runs while the phone is on and unlocked since boot. | Same scope, after a verified signed command. | Wiping the main user or the whole phone; wiping a profile another app (Island) owns; acting before the first unlock after a reboot. |
| **Shizuku (ADB shell user)** | Could remove another app's work profile with `pm remove-user <id>` [Likely]. | Same. | Anything after a reboot until Shizuku is started again (non-root Shizuku stops at every reboot). Whole-phone wipe. |
| **Root** | Whole-phone wipe (for example a recovery wipe command) as its own later phase, with its own opt-in screen. Can act at boot, before the unlock. | Same. | Phones without a working root; any wipe the owner has not separately opted in to. |

Root today: DroidCommand's root tool is bound to `NullRootExecutor` and the tier report says root is unavailable on every
build, so the root phase needs its own design and review before any code.

## Decision (24 Dec 2026)

Victorious picked **VictorLaunch's Island profile**, and agreed the split: DroidCommand is the control panel (settings,
timer length, remote wipe, logs); VictorLaunch, which made and owns the Island work profile, counts down and runs the
erase. Correction to the earlier question: Island's profile turned out to be VictorLaunch's own, not the separate Island
app's, so no Shizuku is needed and Island's Clone and Freeze keep working.

The two apps are signed with different keys, so a signature permission can't connect them. VictorLaunch answers the
wipe timer only for DroidCommand's pinned package and signing certificate over its existing bridge.

**Phase 1 status (24 Dec 2026, not tried on a phone):** VictorLaunch #186 (countdown rules), #189 (unlock tracking,
alarms, the erase) and #190 (bridge ops `island.wipe_timer.get` / `.set`, DroidCommand only, Allow on the phone for
every change); DroidCommand's card in Settings → **Island inactivity wipe** reads the state, sends the change and keeps a
log of requests on this phone. Details of how the countdown works are in VictorLaunch's `docs/INACTIVITY_WIPE.md`.

Correction (24 Dec 2026): as first merged, the card couldn't reach VictorLaunch. DroidCommand's bridge frame has no nonce
and names VictorLaunch by its catalog id `victorlaunch`, which VictorLaunch refused, and VictorLaunch's replies had no
`node_id`, which `BridgeResponseValidator` refuses. VictorLaunch #198 (`ControllerWire`) now reads DroidCommand's frame
and names itself in replies. Not yet tried on a phone.

**Phase 2 status (24 Dec 2026, not tried on a phone):** Victorious picked the VictorLinux coordinator as the channel.
VictorLinux #207 adds `victor-fleet wipe island DEVICE --confirm DEVICE` (protocol 1.3): a `wipe_request` signed
SHA256withECDSA by the coordinator's TLS key over `victorfleet-wipe-v1\n[wipe_id, device_id, scope, issued_ms, expires_ms]`,
carrying the key's SPKI, sent through the durable outbox so an offline phone gets it later; one open wipe per phone, 3 a
day, 1 hour to 30 days to pick up. VictorLaunch #193 adds `island.remote_wipe.set` (Allow on the phone) and
`island.wipe` (no prompt, DroidCommand's pinned certificate only, refused while the switch is off, `destructive: true`
required). DroidCommand's fleet worker (`LiveProtocol.checkWipeRequest`) acts only when the SPKI matches the one pinned
at pairing, the signature verifies over this phone's own device id, and the request hasn't expired; a redelivered
request is acted on once. It then calls `FleetMessengerController.callIslandWipe` (the wrapped envelope, the only form
VictorLaunch takes for `island.wipe`) and reports `wipe_status`. Settings → **Island remote wipe** turns VictorLaunch's
switch on or off, and the shared log records each remote wipe and how it ended.

Limits found while building it: once the phone has acknowledged a request, a failure (VictorLaunch not answering, say)
is reported once and the request isn't retried; send a new one. A `wipe_status` the phone couldn't deliver within a
minute is dropped, so the coordinator can show `queued` or `received` for a wipe that did run; VictorLaunch's own
lock-screen notice says when Island was erased.

## Phases

1. **Inactivity wipe, work profile only.** Off by default. Opt-in screen that says exactly what is erased. Default 72 hours
   without the owner's password or biometric, warnings at 24 hours and 1 hour. The deadline is stored as wall-clock time in
   device-protected storage, re-checked on `LOCKED_BOOT_COMPLETED` / `BOOT_COMPLETED` and on every unlock, so a power-off
   does not reset it. Clock changes: the timer never moves the deadline later when the clock is set back, and counts
   elapsed time across a reboot from the stored wall-clock value. Easy pause and cancel, each behind the owner's own
   unlock. Tests: clock set back and forward, reboot mid-countdown, deadline passed while powered off, cancel, warnings.
2. **Remote wipe.** Only a signed, authenticated command: the paired fleet bridge (existing pairing trust) or a coded SMS
   carrying a secret, never a plain trigger word. Rate-limited, logged, and refused when the opt-in is off. Tests: forged
   signature, replay, wrong sender, rate limit. Built over the VictorLinux coordinator (status above); the coded SMS
   channel is not built.
3. **Root tier: whole-phone wipe.** Separate phase, separate opt-in screen, separate review. Not started without
   Victorious's explicit OK for full-device scope.
4. **Device owner (whole phone without root).** Needs device owner set over ADB on a phone with no accounts. Later, only on
   Victorious's explicit OK.

Every phase stays off by default, and nothing here runs from a model's text or a fleet app's COMPANION_EXEC request.

## Rooted whole-phone wipe (built 24 Dec 2026, off by default, not tried on a phone)

Victorious said "Start it" to the whole-phone wipe for rooted phones. Settings → **Whole-phone wipe, rooted phones only**
asks VictorLaunch's `phone.wipe.set` (approval-gated; Allow on VictorLaunch; it needs VictorLaunch's Dev panel → Allow root
and `su` giving uid 0). With **On, with timer**, the inactivity deadline resets the phone too. A coordinator wipe with scope
`phone` (`victor-fleet wipe phone DEVICE --confirm DEVICE --erase-everything`, VictorLinux) is checked like an Island wipe
(pinned key, signature over this phone's id and the scope, expiry) and goes only to `VictorLaunchPhoneWipe` → VictorLaunch
`phone.wipe` (wrapped, `destructive: true`). A phone-scope wipe is never turned into an Island wipe here; VictorLaunch itself
erases Island when root fails. The worker reports `phone.wipe.remote` from the last switch state the Settings card read.


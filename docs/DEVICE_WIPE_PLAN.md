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

## Open decision (asked 23 Dec 2026)

Which work profile does the non-root wipe erase?
1. **DroidCommand's own work profile** (my pick): DroidCommand provisions its own managed profile and becomes its profile
   owner. Works after a reboot without Shizuku or root. Replaces Island's profile, since a phone holds one.
2. **Island's profile through Shizuku**: keeps Island, but only works while Shizuku is running.

## Phases

1. **Inactivity wipe, work profile only.** Off by default. Opt-in screen that says exactly what is erased. Default 72 hours
   without the owner's password or biometric, warnings at 24 hours and 1 hour. The deadline is stored as wall-clock time in
   device-protected storage, re-checked on `LOCKED_BOOT_COMPLETED` / `BOOT_COMPLETED` and on every unlock, so a power-off
   does not reset it. Clock changes: the timer never moves the deadline later when the clock is set back, and counts
   elapsed time across a reboot from the stored wall-clock value. Easy pause and cancel, each behind the owner's own
   unlock. Tests: clock set back and forward, reboot mid-countdown, deadline passed while powered off, cancel, warnings.
2. **Remote wipe.** Only a signed, authenticated command: the paired fleet bridge (existing pairing trust) or a coded SMS
   carrying a secret, never a plain trigger word. Rate-limited, logged, and refused when the opt-in is off. Tests: forged
   signature, replay, wrong sender, rate limit.
3. **Root tier: whole-phone wipe.** Separate phase, separate opt-in screen, separate review. Not started without
   Victorious's explicit OK for full-device scope.
4. **Device owner (whole phone without root).** Needs device owner set over ADB on a phone with no accounts. Later, only on
   Victorious's explicit OK.

Every phase stays off by default, and nothing here runs from a model's text or a fleet app's COMPANION_EXEC request.

# Android-to-Android screen control — research and prototype status (2026-11-14)

**Status: EXPERIMENTAL, DISABLED BY DEFAULT, adapter I/O NOT IMPLEMENTED, no physical device validation (UNVERIFIED).**
What exists: `core-screen-adapter` — policy, limits and session-lifecycle logic with JVM tests. What does not: ADB client, server launch,
video decode, input injection, Android UI. Nothing here claims compatibility with any of the owner's phones.

## Supervised phone control (2026-12-14)

A separate, owner-driven loop on **this** phone (not phone-to-phone streaming, and not Chat UI taps):

1. Turn on **Advanced → Built-in features → Supervised phone control** (off by default; a settings restore forces it off).
2. Open **Advanced → This phone → Supervised phone control**.
3. Type a goal and tap **Start**. The app reads the current screen, through either backend (see "Two ways to read and tap" below).
4. The model Chat is set to proposes **one** step (a `.gguf` file, or a `.litertlm` file through LiteRT-LM when Faster engine is on). If Chat is on a `.litertlm` file and Faster engine is off, the run fails with a plain message; it does not silently pick a `.gguf` file or a cloud provider. You tap **Approve this step** or **Stop**. Nothing runs in the background and there is no batch approve.
5. After each approved step it reads the screen again, until the goal is done, you stop, or 25 steps.

Hands control back (stops and asks you to do it) on login/password fields, OTP/2FA, captchas, payment/checkout/banking, permission dialogs, and system settings. It will not tap Approve, Allow once, Send, Pay, Buy, Delete, Uninstall, or Install in any app, will not type passwords or card numbers, and will not control this app's own cards or VictoryPed, VictorLink64, MatchVictorious, or VictorOps Zombies. `allowUiActions` and `externalControlEnabled` are unchanged (still off / not exposed in Chat). FleetCatalog is not touched. Steps are logged on this phone only (audit log + a local receipt file with before/after screenshot paths). Password values, API/auth tokens, labelled one-time codes and financial details are stripped from the model prompt, MCP screen text, approval display and audit lines before dispatch or storage. Screenshots of those screens are omitted with a plain-English privacy notice instead of being sent or stored. This is always on; there is no switch.

If neither backend is on, the screen says so in plain words, offers **Open Accessibility settings** and **Check again**, and does not crash.

### Two ways to read and tap (2026-12-15)

| | DroidCommand screen control (accessibility service) | Shizuku / ADB shell |
|---|---|---|
| Owner turns on | Android Settings → Accessibility → DroidCommand screen control | Advanced → Built-in Shizuku, then grant |
| Read the screen | `rootInActiveWindow` copied to plain data, written as `uiautomator`-shaped XML (`AccessibilityTreeXml`) | `uiautomator dump` |
| Screenshot for the step log | `takeScreenshot` (Android 11+; none on older phones) | `screencap` |
| Tap / scroll | `dispatchGesture`; scroll path scaled to the screen (`ScrollGesture`) | `input tap` / `input swipe` (fixed 1080x1920 path) |
| Type | `ACTION_SET_TEXT` on the focused box; refuses a password box | `input text` |
| Back / Home / open app | `performGlobalAction`; launch intent | `input keyevent`; `monkey` |
| Survives a reboot | Yes, until the owner turns it off | No on an unrooted phone: Shizuku must be started again |

`SupervisedRuntime` uses the accessibility service when it is connected, else Shizuku (`FirstAvailablePhoneScreenAccess`): the lower-privilege path first, as the repo's least-privilege order says. **Both sit behind the same `SupervisedRun` gate**: one proposed step, the owner's Approve tap, hand-back screens, blocked buttons, excluded apps, 25-step limit. The service itself asks only for window-change events and ignores them; it never reads or acts unless supervised control calls it after an approval, and the feature switch must also be on. Password text is never copied out of the tree (`AccessibilityTreeXml` blanks it, the `:app` copy does too). The service is not exported; only the system binds it (`BIND_ACCESSIBILITY_SERVICE`). `ManifestPolicyTest` pins the manifest entry and the config (no key filtering, touch exploration, fingerprint gestures or magnification).

This closes the gap named in the 2026-12-14 best-of-kind report against Buddy: Buddy controls other apps through an accessibility service; DroidCommand can now do the same without Shizuku, with its per-step approval kept. **Checked on the CI emulator (API 28)** by `AccessibilityScreenControlTest` (emulator-smoke step 1b): turn the service on through `settings put secure`, read this app's screen, scroll with a gesture, press Home, read the launcher. Not checked: a real phone, a model-driven run end to end, typing, screenshots (the emulator is API 28; screenshots need 11+).

## Record and replay (2026-12-14)

After a supervised run you can save the approved steps as a recording (target element + before/after screenshot paths) and play it back later **with no AI**. Turn on **Advanced → Built-in features → Record and replay** as well as supervised phone control (both off by default; a settings restore forces both off). Before replay you see the whole list; you still tap **Approve this step** for each step; a big **Stop** button ends it. Each tap re-reads the screen and only proceeds if the labelled element is found. Mismatch, login, passwords, OTP, captcha, payment, permissions, or system settings stop the replay. Recordings stay on this phone, can be renamed, exported as plain JSON (no scripts or tokens), and deleted (delete confirms). Imported recordings start off and show their steps first. Typed passwords, OTPs and card numbers are never stored. Every replay step is logged locally. With a recording open, **Check current screen** is a one-time foreground look using the same first-step matcher; it does not tap, ask a model, start replay, or keep the dump, and the result expires when you leave the screen. Replay still re-checks. File shape: `docs/RECORD_AND_REPLAY.md`. Idea only from droidrun/Mobilerun (MIT); no source copied.

**Not run on a real phone.** JVM tests cover the recording format, element matcher, secret-field redaction, per-step approval, import-starts-off, toggle/restore, and the first-step match check.

Ideas only from Open-AutoGLM (sensitive-action confirmation, human takeover), droidrun (labelled on-screen elements, before/after log) and Zafiro. No code copied from them.

**Not run on a real phone.** JVM tests cover the planner, hand-back detector, blocked buttons, step limit, and toggle/restore.

## References compared (read from source, shallow clones of the default branches)
| | sasha0552/EasyControlNext | shiyunjin/EasyControlNext | Genymobile/scrcpy |
|---|---|---|---|
| Relationship | hard fork of daitj/Easycontrol ← mingzhixian/Easycontrol | same lineage; **newer** (1.1.2, 2026-03-30) | upstream of the scrcpy server idea |
| Licence | **GPL-3.0** (LICENSE file) | **GPL-3.0** | Apache-2.0 (not cloned here; from my knowledge, **unverified in this session**) |
| Shape | Android client app + `server` module run on the target through `app_process` over an in-app ADB client | identical layout; differs in `app/build.gradle` and `DisplayManager.java` only | desktop client + `scrcpy-server` |
| ADB | own implementation (`app/adb/*`, TCP + USB channels), SPAKE2 pairing-code (`spake2-android`), BouncyCastle, Conscrypt | same | adb binary |
| SDK | minSdk 21, targetSdk 34, compileSdk 36 (shiyunjin) | | |
| Behaviour the README discloses | sets `screen_off_timeout`, can change `wm size`, uses `dumpsys`, `monkey`, `am display move-stack` | same | |

## Decision
* **Do not copy or link EasyControlNext code into DroidCommand.** Both forks are GPL-3.0 and DroidCommand has no `LICENSE` file; `CLAUDE.md` already says
  GPL code needs an explicit owner decision. That decision has not been made, so nothing GPL was vendored.
* Smallest maintainable route, in order of preference (all need an owner call + a real device): (1) hand off to the separately installed EasyControlNext
  app as its own process, like the Termux/RustDesk hand-offs (no code shared; but it has no documented intent API — its `MyBroadcastReceiver` was not
  analysed); (2) a clean-room client against the scrcpy server protocol, if scrcpy's Apache-2.0 licence is confirmed; (3) accessibility/Shizuku paths DroidCommand already has.
* Behaviours deliberately excluded because they are what "can break the device" in the forks' README: no `wm size` change, no keep-awake change, no clipboard sync (all fixed `false`
  in `ScreenAdapterSettings`, no setter), no automatic grant of shell/root/files/settings.

## What `core-screen-adapter` guarantees (tested)
* Off by default; view and input are separate grants; input requires view; disabling clears both; grants cannot be set while disabled.
* `AdbDisclosure.TEXT`: states plainly that an ADB key is far broader than "view"/"touch" and that the app switches do **not** limit it.
* Stream limits derived from what the **target reported** (SDK ≥ 30 for pairing-code, encoder present, native size, refresh rate) plus hard ceilings; never asks the target to change resolution.
* Session lifecycle: every end reason (owner stop, disconnect, network loss, revoke, cancel, backgrounding, policy change) owes the full cleanup list (stop target server process, release decoder,
  release all input pointers, close connections, delete target temp files, forget session keys); the session is `Closed` only after each step is acknowledged; errors are `Failed`, never success;
  rotation does not end the session; live policy is rechecked per input event; the start requires the shared foreground gate (serialises with Pilot and fleet UI jobs).
* Key storage contract (`AdbKeyStore`): Keystore-wrapped, deleted on revoke — **interface only; the implementation is not written**.

## To finish (needs owner decisions and hardware)
Pick the route above; implement ADB pairing + launch + decode in `:app`; wire the foreground gate to the one used by Pilot and `core-fleet-worker`; test on two real phones (Android 11+) incl. rotation, backgrounding,
network loss, revoke mid-stream; only then consider enabling.

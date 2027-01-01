# Dock mode: run a docked phone with its screen dark

Status: implemented; core logic unit-tested on the JVM; Android code compiled by CI only. **Never run on a phone, an
emulator or a Pi.** Labels below: [Certain] from the code or official behaviour, [Likely] / [Guessing] not checked on
hardware.

Dock mode lets a computer on the USB cable (the PyraClaw Pi 5) read this phone's screen and run ordinary steps without
an Allow tap for each one. It is off by default on every phone, and a settings-backup restore turns it off.

## What you need

- Android 9 or newer (the app's minimum). A stock Nexus 5 (Android 6) or Nexus 6 (Android 7.1) cannot run it; those
  phones need a custom ROM with Android 9+.
- DroidCommand screen control on (Settings → Accessibility) and Supervised phone control on.
- Shizuku, for the dark panel and stay-awake. Without it dock mode still runs steps, but the screen follows the
  phone's own timeout.
- USB debugging on, with the Pi allowed as a computer.
- No screen lock, or unlock the phone after plugging in. A locked screen is handed back to you.

## Set up

1. On the phone: Advanced → Built-in features → turn on **Dock mode**, then tap **Copy dock key**.
2. On the Pi, save the key in a file only you can read, for example `~/.config/pyra-claw/phone1.dock-key`
   (`chmod 600`).
3. In the hub config, add `screen = { serial = "…", key_file = "…" }` to the phone's `[devices.<id>]` table, or pass
   `--serial` and `--key-file`.
4. Check the Pi is allowed: `adb devices` must show the phone as `device`.
5. Try `pyra-phone phone1 read`. To give an agent on the Pi the phone as MCP tools, register the stdio command
   `pyra-phone phone1 mcp`.

The `pyra-phone` tool lives in the `pyra-claw` repository (`hub/src/pyra_hub/phone_screen.py`).

## What runs without asking, and what stays yours

Runs at once: taps on labelled buttons and rows, typing into a selected non-password field, up and down scrolls, Back,
Home, and opening an app.

Handed back to you (the panel lights up):

- everything Supervised phone control already hands back: passwords, sign-in codes, captchas, payments, permission and
  system settings screens, excluded apps, and any screen with a Send, Pay, Buy, Delete, Install, Publish, Submit (and
  similar) button;
- in dock mode only, tapping buttons such as Post, Share, Reply, Forward, Comment, Follow, Call, Agree, Accept,
  Confirm, OK, Yes, Grant, Allow, Sign in, Sign up, Join, Book, Order, Remove, Block or Sign out (`DockTapRules`);
- anything that would tap or type in VictorSuite/Termux, Magisk, KernelSU, Shizuku, victorRoot or ShizukuV;
- tapping a button with no text or description, and sideways swipes (they can delete or archive).

These are label rules. A button that says something else, or a screen in another language, can get through. Only give
the dock key to a computer and an agent you trust with an unlocked phone.

## Getting your screen back

- Press the power button (press twice to wake). Dock mode pauses until you unplug and plug in again, or switch it off
  and on. [Likely]
- Unplug the cable.
- Switch Dock mode off.
- Volume Down twice, if the emergency-stop gesture is on.
- From the Pi: `pyra-phone phone1 screen on`.

## What enforces "only over the cable"

- The endpoint listens on `127.0.0.1` only, so nothing on the network can open it. [Certain]
- The Pi gets in with `adb forward`, which needs USB debugging approval for that Pi. [Certain]
- Every request needs the dock key, which is separate from the coding-agent token. [Certain]
- The app refuses dock requests unless the battery reports power, USB reports a configured data link to a computer,
  and wireless debugging is off. The USB report comes from a system broadcast outside the public SDK; if a phone does
  not send it, dock mode refuses. [Likely]

Limits: a connection through `adb forward` looks like any local connection. Another app on the phone that had the dock
key, or an `adb tcpip` session while the phone is also plugged into a computer, would pass these checks.

## The panel

- Android 15+: `cmd display power-off 0` through Shizuku.
- Android 9 to 14: the hidden display power call that [scrcpy](https://github.com/Genymobile/scrcpy) uses. Vendors may
  differ. [Guessing until tried on a phone]
- Stay-awake: dock mode sets `stay_on_while_plugged_in` while the cable is good and puts your earlier value back.

## Charging rotation

If the hub pauses charging, Android may report the phone as unplugged (`adb` charge profiles) or lose the data link
(`uhubctl`). Dock mode pauses until charging returns, and the phone may have gone to sleep; wake and unlock it. [Likely]

## Not verified yet

On a real phone: panel off and on, screen reading and taps while the panel is dark, the power button, the USB report,
stay-awake restore, and the Pi tool end to end.

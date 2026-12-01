# Fleet phone test checklist (real phone, end to end)

This is the step-by-step sheet for the **P0** item in
[FLEET_REMAINING_WORK.md](FLEET_REMAINING_WORK.md): one real phone, one
VictorLinux computer, one approved command, and every way it should fail.

> **No result is claimed here.** Every row starts as `NOT RUN`. Only the
> person holding the phone fills in PASS, FAIL or BLOCKED. A green CI check
> is not a phone result. Do not call anything "hardware verified" until the
> whole table below is filled in from a real run.

Words used here:

- **Phone**: the Android phone with DroidCommand-AI and VictorSuite.
- **Computer**: the VictorLinux machine running the fleet coordinator.
- **Approve on the phone**: the VictorSuite pop-up that asks you to allow one
  request. Nothing should run without it.
- **PASS**: it did exactly what the "Expect" line says.
- **FAIL**: it did something else (write what happened).
- **BLOCKED**: you could not try it (missing app, missing second phone, and
  so on). Write why.

Related docs: [FLEET_LIVE_TERMINAL.md](FLEET_LIVE_TERMINAL.md) (how the
three pieces talk), [VICTORTASKER.md](VICTORTASKER.md),
[P0_P1_HARDWARE_CHECKLIST.md](P0_P1_HARDWARE_CHECKLIST.md) (the older
BYOK / device-action / Messenger checks; still valid, separate from this).

---

## 0. Before you start

- Use a phone you are fine testing on. Do not use your banking or work
  profile.
- Keep the phone and computer on the same home network (LAN) or the same VPN.
  Do **not** open a port to the internet.
- Have a notes file open on the computer. You will copy version numbers,
  checksums and short command outputs into it. Read section 9 first so you
  know what must never go into it.

## 1. Write down exactly what you are testing

Fill this in first. A result means nothing if we do not know which builds
produced it.

| What | How to get it | Value |
|---|---|---|
| VictorLinux commit or build | `git -C <VictorLinux checkout> rev-parse HEAD`, or the ISO build name | |
| `victor-fleet` version | `victor-fleet --version` (or `--help` header) | |
| DroidCommand-AI version | Phone: Settings → Apps → DroidCommand-AI → version | |
| DroidCommand-AI APK SHA-256 | Computer: `sha256sum droidcommand-*.apk` on the exact file you installed | |
| VictorSuite version | Phone: Settings → Apps → VictorSuite → version | |
| VictorSuite APK SHA-256 | `sha256sum` on the exact file you installed | |
| DroidCommand signing certificate SHA-256 | `apksigner verify --print-certs <apk>` → "SHA-256 digest" | |
| VictorSuite signing certificate SHA-256 | same command on the VictorSuite APK | |
| Android version and API level | Phone: Settings → About → Android version (API: `adb shell getprop ro.build.version.sdk`) | |
| Phone make and model | Settings → About | |
| Connection type | LAN or VPN (name the VPN, not its keys) | |
| Date and time of the run | with time zone | |

Signing certificate fingerprints are public. Signing **keys**, keystore
passwords and pairing secrets are not; never copy those.

## 2. VictorSuite: owner switch, certificate pin and grants

| # | Step | Expect |
|---|---|---|
| 2.1 | Open VictorSuite → left drawer → **Remote shell access**. Leave it **off**. In DroidCommand-AI open Settings → Fleet worker → **Check VictorSuite connection**. | DroidCommand says access is off or permission is needed. It must **not** say ready. |
| 2.2 | Turn **Remote shell access** on, but do not trust DroidCommand yet. Check again. | Still not ready (permission needed / caller not trusted). |
| 2.3 | Trust `ai.droidcommand.app`. Compare the certificate SHA-256 VictorSuite shows with the DroidCommand value from section 1. They must match in full, every character. | Match. If they differ, stop: mark FAIL and do not continue. |
| 2.4 | Grant only **Terminal**, not One-shot. Check again. | DroidCommand reports one-shot as unavailable / permission needed. |
| 2.5 | Grant only **One-shot**, not Terminal. Check again. | DroidCommand reports terminal as unavailable / permission needed. |
| 2.6 | Grant **both** Terminal and One-shot. Check again. | Ready. The screen says no root access is granted. |
| 2.7 | Confirm root stays off unless you turned it on on purpose. | "No root access is granted." Root is a separate, deliberate choice. |

## 3. Pair the phone with the computer

| # | Step | Expect |
|---|---|---|
| 3.1 | On the computer, start the coordinator (see the VictorLinux fleet docs) bound to LAN/VPN only. | Coordinator running; not reachable from the internet. |
| 3.2 | Run `victor-fleet pair`. Copy the pairing text it prints. | Pairing text and a full TLS certificate fingerprint are shown on the computer. |
| 3.3 | Phone: DroidCommand-AI → Settings → Fleet worker → paste into **Pairing text from the coordinator** → **Check**. | The phone shows the address and the full fingerprint and asks "Does this match what the coordinator shows?" |
| 3.4 | Compare **the whole fingerprint**, character by character, phone vs computer. Not just the first and last few. | Exact match. If anything differs, tap **Cancel**, mark FAIL, and stop. |
| 3.5 | Tap **Pair with this coordinator**. | "Paired as DEVICE_ID with …". Write down DEVICE_ID (it is not a secret). |
| 3.6 | Leave the fleet worker switch **off**. On the computer run `victor-fleet doctor --device DEVICE_ID`. | Doctor says the worker is off / not connected. It must not claim a working terminal. |
| 3.7 | Turn the fleet worker switch **on**. Run `victor-fleet doctor --device DEVICE_ID` again. | Doctor shows the phone connected and reports `terminal.session` and `shell.oneshot` as available. |

## 4. Run one harmless command, with approval on the phone

| # | Step | Expect |
|---|---|---|
| 4.1 | Computer: `victor-fleet exec DEVICE_ID --shell 'printf hello'` (check `victor-fleet exec --help` for the exact options on your build). | A VictorSuite approval pop-up appears on the phone. Nothing has run yet. |
| 4.2 | Read the pop-up. It should name DroidCommand-AI and show the command. Tap **Approve**. | Computer prints stdout `hello`, empty stderr, exit status `0`. |
| 4.3 | Look at the audit trail on both sides (coordinator job record, DroidCommand fleet status). | One record for this command, with approved, exit 0. No duplicate run. |
| 4.4 | Run `victor-fleet exec DEVICE_ID --shell 'printf oops >&2; exit 3'` and approve. | stdout empty, stderr `oops`, exit status `3`, reported as a failure, not a success. |

Copy the short command outputs (not whole logs) into the results table.

## 5. Things that must fail safely

For each row: start a fresh `printf hello` request unless the row says
otherwise. **Expect, for every row:** no "success" unless the command really
ran after your approval; no fallback to raw `RUN_COMMAND`; no stale "ready"
status; any open session is closed when trust is removed.

| # | What to try | Expect |
|---|---|---|
| 5.1 | **Deny** the pop-up. | Reported as denied. Exit status is not 0. Nothing ran. |
| 5.2 | **Ignore** the pop-up until it times out. | Reported as timed out. Nothing ran. |
| 5.3 | Turn phone Wi-Fi off mid-request, then back on. | Request fails or is retried cleanly; the phone reconnects; no double run. |
| 5.4 | **Force-stop** DroidCommand-AI (Settings → Apps → Force stop) while idle, then reopen it. | Doctor shows disconnected until the app is back; then reconnects. No stale "ready". |
| 5.5 | Force-stop **VictorSuite**, then send a request. | Clear "not available / broker missing" error. Not success. |
| 5.6 | Reboot the phone (service restart). Do not open any app. Send a request. | Fails or waits safely until you reopen DroidCommand and the worker is on. |
| 5.7 | **Unpair** in DroidCommand. Send a request from the computer. | Rejected. Any open terminal session closes. |
| 5.8 | Re-pair, then **revoke** the phone on the computer. Try again. | Rejected on both sides. |
| 5.9 | **Wrong certificate**: run a second coordinator with a different certificate (or edit the pasted fingerprint by one character) and try to pair. | The phone shows a mismatch / refuses. You must not be able to pair silently. |
| 5.10 | Turn the fleet worker switch **off**. Send a request. | Rejected / device offline. No pop-up. |
| 5.11 | Uninstall VictorSuite (or install an older build without the caller checks). Run **Check VictorSuite connection** and send a request. | "Missing" or "outdated". Terminal and one-shot are shown unavailable. Not success. |
| 5.12 | In VictorSuite, remove the Terminal and One-shot grants. Send a request. | Permission needed. Not success. |

## 6. More than one phone (only if you have the equipment)

Skip and mark BLOCKED if you only have one phone.

| # | What to try | Expect |
|---|---|---|
| 6.1 | Pair a second phone. Note both DEVICE_IDs. | Two different IDs. |
| 6.2 | Run `printf one` on phone A and `printf two` on phone B at the same time. | Each pop-up appears only on its own phone; each output returns to the right job. |
| 6.3 | Revoke phone A only. | A is rejected; B keeps working. Sessions are never mixed up. |

## 7. Results table

Fill in one row per check. Status is `PASS`, `FAIL`, `BLOCKED` or `NOT RUN`.

| Check | Status | Short note (what you saw) |
|---|---|---|
| 1 Versions recorded | NOT RUN | |
| 2.1 Owner switch off → not ready | NOT RUN | |
| 2.2 Not trusted → not ready | NOT RUN | |
| 2.3 Certificate pin matches | NOT RUN | |
| 2.4 Terminal only → one-shot unavailable | NOT RUN | |
| 2.5 One-shot only → terminal unavailable | NOT RUN | |
| 2.6 Both grants → ready | NOT RUN | |
| 2.7 Root stays off | NOT RUN | |
| 3.4 Full TLS fingerprint matched | NOT RUN | |
| 3.5 Paired | NOT RUN | |
| 3.6 Doctor with worker off | NOT RUN | |
| 3.7 Doctor with worker on | NOT RUN | |
| 4.2 `printf hello` approved → hello / exit 0 | NOT RUN | |
| 4.3 Audit trail, single run | NOT RUN | |
| 4.4 Nonzero exit reported as failure | NOT RUN | |
| 5.1 Deny | NOT RUN | |
| 5.2 Timeout | NOT RUN | |
| 5.3 Disconnect / reconnect | NOT RUN | |
| 5.4 DroidCommand force-stop | NOT RUN | |
| 5.5 VictorSuite force-stop | NOT RUN | |
| 5.6 Reboot / service restart | NOT RUN | |
| 5.7 Unpair | NOT RUN | |
| 5.8 Revoked trust | NOT RUN | |
| 5.9 Wrong certificate | NOT RUN | |
| 5.10 Worker disabled | NOT RUN | |
| 5.11 Missing / outdated VictorSuite | NOT RUN | |
| 5.12 Grants removed | NOT RUN | |
| 6.1–6.3 Multi-phone | NOT RUN | |

The P0 item is done only when 4.2, 4.3 and 4.4 are PASS and every row in
section 5 is PASS (or BLOCKED with a reason that is then fixed and re-run).

## 8. Where to send the results

Paste the filled-in tables from sections 1 and 7, plus the short sanitized
outputs, into the integration issue or PR. Then update the P0 checkboxes in
[FLEET_REMAINING_WORK.md](FLEET_REMAINING_WORK.md). Only then may the status
move to **HARDWARE-VERIFIED**.

## 9. Sharing logs safely

Share only what proves the result. Short and specific beats complete.

**Never paste or commit:**

- API keys, tokens, passwords, keystore passwords, pairing text / pairing
  secrets, private keys, or VPN keys.
- Full `adb logcat` dumps, full coordinator logs, or full bug reports.
- Screenshots of the whole phone screen showing notifications, messages,
  contacts, accounts or other apps.
- Personal file names, phone numbers, e-mail addresses, or your home IP
  address if you do not want it public.

**Fine to share:**

- Version numbers, APK SHA-256 checksums, and signing **certificate**
  fingerprints (these are public).
- The DEVICE_ID, the command you ran, its stdout/stderr and exit status.
- A few log lines around a failure, after you have read them and removed
  anything from the "never" list.
- A cropped screenshot of just the DroidCommand or VictorSuite dialog.

How to cut a log down:

1. Note the time just before and just after the step.
2. Keep only lines from that window, and only from DroidCommand, VictorSuite
   or `victor-fleet`.
3. Search the snippet for `key`, `token`, `secret`, `password`, `Bearer`,
   `pair` and long random-looking strings. Replace any value with `[REMOVED]`.
4. Read the whole snippet once more before pasting.

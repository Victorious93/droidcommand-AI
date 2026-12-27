# Record and replay

Save a supervised phone-control run as a list of steps, then play it back later **without an AI model**. Replay still needs you: you see every step first, then you tap **Approve this step** for each one. Nothing runs in the background, on a schedule, or unattended.

Idea only from [droidrun/Mobilerun](https://github.com/droidrun/Mobilerun) (MIT). No source was copied.

**Not run on a real phone.** JVM tests cover the file format, the on-screen matcher, secret-field redaction, per-step approval, import-starts-off, the default-off switch, restore-forces-off, the first-step match check, and optional expected-result checks after each step.

## How to turn it on and use it

1. Turn on **Advanced → Built-in features → Supervised phone control**.
2. Turn on **Advanced → Built-in features → Record and replay**. It stays **off** until you do. Restoring a settings backup turns it off again.
3. Run a supervised goal as usual (Advanced → This phone → Supervised phone control). Approve each step.
4. When the run finishes, name it and tap **Save recording**. The steps stay on this phone.
5. Later, open the recording, read the full step list. You can tap **Check current screen** for a one-time look (Matches / Doesn't match / Can't check). Then tap **Replay**, then **Approve this step** for each step (same card as supervised control). A big **Stop** button ends it. The look does not skip those checks.

Imported recordings start **off**. You see their steps first. Turn one on only after you have looked at it.

Needs DroidCommand screen control (Android Settings → Accessibility) **or** Shizuku (or an ADB shell), same as supervised control.

## Replay rules

- The screen is read again before every step.
- A tap happens only if the target element is found and matches (label / resource-id / text / content-description). Bounds are stored for people to read and as a last-resort tie-breaker when several elements already match those fields. **Taps never use raw coordinates alone.**
- If the screen does not match, replay **stops** and hands control back. Nothing is tapped.
- The same safety rules as supervised control apply: login/password, OTP/2FA, captcha, payment/checkout/banking, permission dialogs, and system settings hand control back. Never tap Approve, Allow once, Send, Pay, Buy, Delete, Uninstall, or Install. Never act on this app's own approval cards or VictoryPed, VictorLink64, MatchVictorious, VictorOps Zombies.
- Recordings never store typed passwords, OTPs, or card numbers. Typed text while a password field is on screen is not recorded.
- Every replay step is written to the activity log and the local receipt file on this phone. No network.

`allowUiActions` and `externalControlEnabled` are not changed. FleetCatalog is not touched. Certificate checks stay fail-closed.

## Check current screen

With a saved recording open and supervised control on, tap **Check current screen**. It reads the screen once (the same first-step matcher replay uses) and shows **Matches**, **Doesn't match** (short, redacted reason) or **Can't check** when screen access or a usable match is unavailable. It does not request extra permissions, tap, ask a model, start replay, save the dump, or watch the screen in the background. Leaving this screen clears the result.

The look is advisory only. Replay still reads the screen again and still asks you to **Approve this step** for each step, even after a match. Stop and hand-back rules are unchanged.

**Not run on a real phone.** JVM tests cover matching, mismatching, changed and sensitive screens, no tap or model request, expiry on leaving the foreground, and no secret text in the result or logs.

## File format (version 1)

Plain JSON. No scripts, no tokens, no screenshot bytes (only local paths). This is also the shape later real-phone test scripts can write.

```json
{
  "format": "droidcommand.recording",
  "version": 1,
  "id": "rec-1700000000000",
  "name": "Open Maps search",
  "goal": "search for coffee",
  "createdAtMs": 1700000000000,
  "sourceRunId": "run-1700000000000",
  "enabled": true,
  "imported": false,
  "steps": [
    {
      "index": 1,
      "kind": "tap",
      "reason": "open search",
      "target": {
        "label": "Search",
        "text": "Search",
        "contentDescription": "",
        "resourceId": "com.google.android.apps.maps:id/search_omnibox",
        "className": "android.widget.Button",
        "packageName": "com.google.android.apps.maps",
        "bounds": "[10,20][90,60]"
      },
      "beforeThumb": "1-before.png",
      "afterThumb": "1-after.png"
    },
    {
      "index": 2,
      "kind": "type",
      "reason": "query",
      "text": "coffee",
      "beforeThumb": "",
      "afterThumb": ""
    },
    {
      "index": 3,
      "kind": "home",
      "reason": "done",
      "beforeThumb": "",
      "afterThumb": ""
    }
  ]
}
```

| Field | Meaning |
|---|---|
| `format` | Must be `droidcommand.recording` |
| `version` | Must be `1`. A newer version is refused. |
| `kind` | `tap`, `type`, `scroll`, `back`, `home`, or `open_app` |
| `target` | Required for `tap`. Must include at least one of `label`, `text`, `contentDescription`, `resourceId`. `bounds` alone is not enough. |
| `text` | For `type` only. Passwords, OTPs, and card numbers are refused. |
| `direction` | For `scroll`: `up`, `down`, `left`, or `right` |
| `packageName` | For `open_app`. Excluded apps are refused. |
| `enabled` | Ignored on import: imported files always start off. |

Unknown JSON fields are refused. Export is this JSON only. Delete asks you to confirm.

## Optional expected-result check (still version 1)

Idea only from [jo-duchan/tapflow](https://github.com/jo-duchan/tapflow) (MIT). No source was copied.

Any step may add an optional `"expect"` object. It says what the screen should show **after** that step ran. Recordings without `expect` load and replay exactly as before. The file version stays `1`, and a step without `expect` is saved without that field.

```json
{
  "index": 1,
  "kind": "tap",
  "reason": "open search",
  "target": {
    "label": "Search",
    "text": "Search",
    "contentDescription": "",
    "resourceId": "com.google.android.apps.maps:id/search_omnibox",
    "className": "android.widget.Button",
    "packageName": "com.google.android.apps.maps",
    "bounds": "[10,20][90,60]"
  },
  "beforeThumb": "",
  "afterThumb": "",
  "expect": {
    "label": "",
    "text": "Coffee results",
    "contentDescription": "",
    "resourceId": "",
    "packageName": "com.google.android.apps.maps",
    "onMismatch": "stop"
  }
}
```

| `expect` field | Meaning |
|---|---|
| `label` | Visible label of an element that must be on the screen after the step (text, else content description, else the resource-id name). |
| `text` | Exact `text` of an element that must be on the screen after the step. |
| `contentDescription` | Exact content description of an element that must be on the screen after the step. |
| `resourceId` | Exact resource-id of an element that must be on the screen after the step. |
| `packageName` | The app that must be in front after the step. |
| `onMismatch` | Optional. May only be `"stop"`. A mismatch always stops replay. |

Rules:

- At least one of `label`, `text`, `contentDescription`, `resourceId`, `packageName` must be set. Unknown fields inside `expect` are refused. `expect: null` means no check.
- An `expect` that looks like a password, sign-in code, or card number is refused, and the refusal does not repeat it.
- After a step with `expect` runs, replay reads the screen once more (also after the last step) and checks it. This read never taps.
- If the expected result is there, replay goes on. The next step still needs your **Approve this step** tap.
- If it is not there, replay **stops** and hands control back with a short reason. It never continues and never taps the next step.
- If the screen cannot be read, screen access is off, the dump is incomplete, or the screen is sensitive (password, sign-in code, payment, login, permission, settings), the check **fails closed** and replay stops.
- Check reasons and log lines are fixed sentences. They never repeat screen text or the expected values.
- Per-step approval, secret-field redaction, default-off, import-starts-off, restore-forces-off, and no raw coordinate taps are unchanged. There is still no background or unattended replay.
- Saving a recording does not add `expect` by itself. Add it by editing the exported JSON, then import it (imported recordings start off).

**Not run on a real phone.** JVM tests cover version 1 files with and without expected results, matching and mismatching post-step screens, sensitive screens, missing screen access, incomplete dumps, and refused secret expectations.

See also `docs/SCREEN_CONTROL_RESEARCH.md`.

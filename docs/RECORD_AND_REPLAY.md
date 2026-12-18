# Record and replay

Save a supervised phone-control run as a list of steps, then play it back later **without an AI model**. Replay still needs you: you see every step first, then you tap **Approve this step** for each one. Nothing runs in the background, on a schedule, or unattended.

Idea only from [droidrun/Mobilerun](https://github.com/droidrun/Mobilerun) (MIT). No source was copied.

**Not run on a real phone.** JVM tests cover the file format, the on-screen matcher, secret-field redaction, per-step approval, import-starts-off, the default-off switch, and restore-forces-off.

## How to turn it on and use it

1. Turn on **Advanced → Built-in features → Supervised phone control**.
2. Turn on **Advanced → Built-in features → Record and replay**. It stays **off** until you do. Restoring a settings backup turns it off again.
3. Run a supervised goal as usual (Advanced → This phone → Supervised phone control). Approve each step.
4. When the run finishes, name it and tap **Save recording**. The steps stay on this phone.
5. Later, open the recording, read the full step list, tap **Replay**, then **Approve this step** for each step (same card as supervised control). A big **Stop** button ends it.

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

## Planned: can this replay start here?

With a saved recording open and supervised control explicitly enabled, offer a foreground-only **Check current screen**. Reuse the existing first-step matcher. Show **Matches**, **Doesn't match** (with a short, redacted reason) or **Can't check** when screen access or a usable match is unavailable. Do not request broader permissions. Do not tap, generate an AI request, start replay, persist screen data, or monitor the screen in the background. The result is advisory: replay must re-check the current screen and ask for the normal per-step approvals, even after a match.

Acceptance: on an authorized test surface, use synthetic matching, mismatching, changed and sensitive screens. No action or model request occurs; the preview expires on leaving the foreground, and sensitive text never appears in the result or logs. Existing stop and hand-back rules remain in effect.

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

See also `docs/SCREEN_CONTROL_RESEARCH.md`.

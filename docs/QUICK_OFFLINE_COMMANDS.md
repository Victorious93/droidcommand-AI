# Quick offline commands

Short phrases such as "turn on the flashlight" or "what's my battery" can run
as a phone action on this device, without waking a big model and without using
the internet.

The idea comes from Google AI Edge Gallery's "Mobile Actions" (Apache-2.0).
Only the idea was copied. No source was copied.

This has **not** been run on a real phone.

## How to turn it on

1. Open **Advanced → Built-in features**.
2. Switch on **Quick offline commands**. It stays **off** until you do.
3. In **Chat**, a **Quick command** bar appears above the usual message box.
4. Type a short command and tap **Go**. Read what it will do, then tap **Do it**.

Restoring a settings backup forces this switch **off**. Turning the switch off
also forgets any "don't ask again" choices.

You can add an optional **Quick Settings** tile named "Quick command". Tapping
it only opens Chat. It does not listen to the microphone, and it does not run
anything by itself.

## What it understands

The first layer is a fixed list of phrases on the phone. If a small on-phone
model is already loaded (the GGUF engine used by Chat), a second layer may
pick from the **same** list. A cloud model is never used. A PC-hosted model
is never used.

| You can say | What happens after you tap Do it |
|---|---|
| turn on the flashlight / flashlight off | Torch on or off |
| what's my battery / battery | Shows the battery percent |
| volume up / volume down / mute | Media volume one step, or mute |
| open the camera / open the clock / open calculator | Opens that app |
| set an alarm for 7 / set alarm for 7:30 | Opens the clock app to set that time |
| turn on Do Not Disturb / dnd off | Changes interruption filter |

Do Not Disturb needs the system "Do Not Disturb access" grant. Flashlight may
ask for camera permission.

## Confirm every time

Nothing runs until you tap **Do it**. For the harmless list (flashlight,
battery, volume, open camera/clock/calculator) you may tick **Don't ask again
for this harmless action**. Alarms and Do Not Disturb always ask.

## What this will not do

- Send a text, email, or make a call (those stay on the existing approval path)
- Turn Wi-Fi, Bluetooth, or airplane mode on or off
- Pay for anything, change brightness, wipe or root the phone
- Open VictoryPed, VictorLink64, MatchVictorious, or VictorOps Zombies
- Change `allowUiActions` or `externalControlEnabled`
- Touch the fleet catalog

Each run is written to the existing activity log.

## Status

JVM tests cover the phrase matcher (including near-misses), the allow-list and
risk levels, the confirm requirement, the default-off switch, and
restore-forces-off. Nothing here was run on a device or emulator as part of
writing this slice. The Faster engine (LiteRT-LM) switch from #445 is on
`main` and stays independent: this matcher does not call it yet. A later
on-phone engine can plug into the same `QuickCommandLocalAsk` seam.

# Share the on-phone model with other apps

Other apps **on this same phone** can send a prompt to the GGUF or LiteRT-LM
file you already loaded in DroidCommand AI Chat, through a small OpenAI-compatible
HTTP server. Nothing leaves the phone. The server never calls a cloud model,
never runs tools (including supervised phone control, quick offline commands,
record-and-replay, or a custom assistant's tool list), and never changes settings.

This is **off until you turn it on.** It is not remote control
(`externalControlEnabled` stays on its own switch, default off).

Ideas only (no source copied) from Jan's local API (Apache-2.0) and PocketPal's
local server (MIT).

## Turn it on

1. Import or pick a `.gguf` (or a `.litertlm` with Faster engine on) on
   **Models**, then use it in **Chat** so it is actually loaded. A custom
   assistant's chosen on-phone model is the same file: this server still
   only returns text.
2. Open **Advanced → Built-in features**.
3. Switch on **Share on-phone model with my apps**. Read the warning and
   confirm.
4. A notification stays up while it is running. **Stop** there (or the same
   switch) turns it off.
5. Under the switch, type a name for the other app (for example `Termux`) and
   tap **Create key**. Copy the `dca_…` token. It is shown once.

The server listens on `127.0.0.1` only, never on Wi-Fi or `0.0.0.0`. Leave the
port blank for a random high port, or type one (1024–65535).

Restoring a settings backup **forces this switch off** and never restores
keys. Use Advanced → Status and backup → **Restore settings backup** (not
**Restore local backup**, which is macros and pairings). Save settings backup
never writes `dca_` keys.

## What another app sends

`POST /v1/chat/completions` and `GET /v1/models`, same JSON as OpenAI's chat
API, plus a bearer token you created.

Example from Termux, or any other app on this phone, after you copied the key
and the URL from Advanced (here `18432` is an example port):

```sh
export DCA_TOKEN='dca_…'   # the key shown once; do not commit it
curl -sS http://127.0.0.1:18432/v1/models \
  -H "Authorization: Bearer $DCA_TOKEN"

curl -sS http://127.0.0.1:18432/v1/chat/completions \
  -H "Authorization: Bearer $DCA_TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"model":"phone-gguf","messages":[{"role":"user","content":"Say hello in one word."}],"max_tokens":32}'
```

Streaming: add `"stream": true` and read `text/event-stream` chunks, then
`data: [DONE]`.

A missing or wrong key is HTTP 401. If no on-phone model is loaded, POST
returns a clear error and does **not** fall through to a cloud provider.
If Chat's selected file is LiteRT-LM and Faster engine is off, the error
is the same spoken "nothing was sent" message Chat uses — it does not
silently pick a GGUF or the cloud. Tool fields (`tools`, `tool_choice`,
`functions`, …) are refused.

Limits: one completion at a time (HTTP 429 if busy), 20 requests per key per
minute, 256 KiB bodies, 512 completion tokens unless you ask for fewer.
Before the key is checked, a request must arrive within 30 seconds, with a
request line up to 8 KiB and at most 64 headers totalling 16 KiB (HTTP 431
otherwise). At most 8 connections are read at once; a 9th gets HTTP 503.

## What it will not do

- Bind to the LAN or any address other than `127.0.0.1`
- Run tools, send messages, read files, change settings, or drive the UI
  (including tools from supervised phone control, quick commands, or a
  custom assistant)
- Use a cloud or PC-hosted model, or a custom assistant's personality /
  skill list
- Log prompt text or the bearer token
- Put keys in a settings backup or Android backup
- Link or grant VictoryPed, VictorLink64, MatchVictorious, or VictorOps Zombies
- Start at boot (open the app after a reboot if you left the switch on)

Receipts on Advanced list the calling app's name, time, and token counts only.

## Status

JVM-tested (JSON, streaming, auth, loopback bind, rate/size limits, no-cloud,
no-tools, default-off, restore-forces-off, keys not in backups or logs).
The Android foreground service, notification, and a real GGUF or `.litertlm`
on a phone have **not** been run.

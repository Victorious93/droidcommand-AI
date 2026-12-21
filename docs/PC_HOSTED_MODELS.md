# PC-hosted models (Ollama or an OpenAI-compatible server)

Added 2026-11-11. Status and what was actually run: `docs/AUDIT_2026-09-05.md`, addenda "2026-11-11b" (chat) and
"2026-11-11c" (helper-bot tools).

## Two workflows — do not mix them up

| | PC-hosted (this document) | On-device (`docs/ON_DEVICE_GGUF_CHECKLIST.md`) |
|---|---|---|
| Where the model file is | On the PC. Nothing is copied to the phone. | Imported onto the phone as a `.gguf` (Models tab). |
| Who writes the reply | The PC. Every message, with the conversation so far, is sent to it. | The phone. |
| What it needs | The phone can reach the PC: same Wi-Fi, or a VPN. Not internet. | Nothing. No network at all. |
| Set up in | Settings → PC-hosted models | Models tab |

"Server-local" and "cloud-backed" are a third distinction, inside PC-hosted: an Ollama server can list models it only
forwards to ollama.com. Those need internet **on the PC** and send the chat to that service. The app marks them
"Cloud-backed" in the model list, in the chat header, and on every reply. An OpenAI-compatible server's model list
has no field for this, so its models are shown as "Location not reported by this server".

## Talk to a PC model from Chat

1. In **Settings → PC-hosted models**, test a trusted PC endpoint, select a model known to run on the PC, and tap **Use in AI Chat**. Prefer a private VPN or an authenticated encrypted connection; do not forward the inference port publicly.
2. In Chat, set **Where replies come from → My PC only** if the phone must not switch to another model. A cloud-backed or unverified model is not a local PC model under this policy.
3. Tap **Dictate** and allow the microphone if prompted. Review the transcript in the composer before sending. Select **Speak: auto** to hear the finished reply, or **Speak reply** in tap mode. If a control is hidden, check the Chat toolbar toggle settings.

This is turn-by-turn chat, not a telephone call or a continuously listening session. DroidCommand sends the transcript and chat context over the configured PC inference connection, not microphone audio over that connection. Phone dictation uses the Android speech service, which is asked to prefer offline recognition but can ignore that hint; do not assume the speech path is offline just because model inference is PC-only. For an offline PC-microphone workflow, see [VictorLinux Voice](https://github.com/Victorious93/VictorLinux/blob/main/docs/voice-chat.md).

### Try it away from home

Keep the PC awake and join the phone and PC to the same private VPN (for example, a [Headscale-managed tailnet](https://headscale.net/0.27.1/usage/connect/android/)). Configure only your paired or authenticated inference endpoint on its trusted VPN address; do not expose Ollama or llama-server directly to the internet or forward its port on the router.

On the phone, use the PC's VPN address in **PC-hosted models**. With Wi-Fi off and the VPN connected over mobile data, run **Save and test connection**. Then try one non-sensitive dictated question with **My PC only** and play the reply. An unreachable or sleeping PC should not silently select a phone or cloud model. This verifies only a remote turn-by-turn exchange; a continuous in-app call and a dialable phone number are separate features and are not provided by this setup.

## What the phone sends

| Action | Request | Source |
|---|---|---|
| Test connection / list models, Ollama | `GET /api/tags`, then `GET /api/version` | Ollama `docs/openapi.yaml` (`ListResponse`, `ModelSummary.remote_host` / `remote_model`, `VersionResponse`) |
| Test connection / list models, OpenAI-compatible | `GET /v1/models` | OpenAI OpenAPI spec (`ListModelsResponse`) |
| Chat, both kinds | `POST /v1/chat/completions` with `"stream": true`, read until `data: [DONE]` | Ollama `docs/api/openai-compatibility.mdx`; OpenAI spec |
| Optional key | `Authorization: Bearer <key>` | Ollama `docs/api/authentication.mdx`; llama.cpp server README (`--api-key`) |
| Check tool support, Ollama | `POST /api/show` `{"model": …}`, read `capabilities` | Ollama `docs/openapi.yaml` (`ShowResponse.capabilities`); `types/model/capability.go` (`tools`) |
| Check tool support, OpenAI-compatible | `GET /props`, read `chat_template_caps` | llama.cpp `tools/server/README.md`; `common/jinja/caps.h` |
| A helper bot's tools | `tools` on the chat request; calls come back as `tool_calls`, results go back as `tool` messages | OpenAI OpenAPI spec (`ChatCompletionMessageToolCall`, `ChatCompletionRequestToolMessage`); Ollama `docs/api/openai-compatibility.mdx` (Tools) |

Ollama's chat goes through its OpenAI-compatible endpoint, so both kinds share the existing `OpenAiLlmProvider`.
Consequence: the phone cannot set Ollama's context size per request (Ollama's own document says the OpenAI API has no
way to do it). Set it on the PC, see below.

Timeouts: 8 s to connect, 180 s of silence once connected (a PC loads a large model before the first word), no retry.
Stop closes the connection.

## PC setup: Ollama

Checked against the Ollama repository's `docs/faq.mdx`, `docs/api/*.mdx` and `docs/openapi.yaml` at commit `8a89b76c`
(2026-11-11). `docs.ollama.com` itself was not reachable from the session that wrote this.

1. Install Ollama and get a model: `ollama pull <model>` (needs internet once; after that the model is on the PC).
2. Make it listen on the network. By default Ollama binds `127.0.0.1` port `11434`, which the phone cannot reach.
   Set `OLLAMA_HOST=0.0.0.0:11434`:
   - **Windows:** quit Ollama from the task bar; Settings → search "environment variables" → *Edit environment
     variables for your account* → add `OLLAMA_HOST` = `0.0.0.0:11434`; start Ollama again.
   - **macOS (app):** `launchctl setenv OLLAMA_HOST "0.0.0.0:11434"`, then restart the Ollama app.
   - **Linux (systemd):** `systemctl edit ollama.service`, add under `[Service]`
     `Environment="OLLAMA_HOST=0.0.0.0:11434"`, then `systemctl daemon-reload && systemctl restart ollama`.
3. On the PC, check: `curl http://localhost:11434/api/version` and `curl http://localhost:11434/api/tags`.
4. On the phone: Settings → PC-hosted models → Ollama → type the PC's Wi-Fi or VPN address (for example
   `192.168.1.20`; port 11434 is added) → *Save and test connection* → pick a model → *Use in AI Chat*.

Optional, from the same FAQ:

- Local models only: `OLLAMA_NO_CLOUD=1`, or `"disable_ollama_cloud": true` in `~/.ollama/server.json`; restart.
- Larger context: `OLLAMA_CONTEXT_LENGTH=8192` (default is 4096 tokens).
- Keep the model loaded between messages: `OLLAMA_KEEP_ALIVE` (for example `-1`).

Not from Ollama's documentation, but needed in practice (general networking, unverified here): allow inbound TCP 11434
in the PC's firewall for the private network only, and stop the PC from sleeping while you use it.

**Security.** Ollama's local API has no authentication ("The local API at `http://localhost:11434` does not require
authentication"). With `0.0.0.0` anyone on the same network can use it. Do not forward the port on your router. To
limit it to a VPN, bind to the PC's VPN address instead of `0.0.0.0`.

## PC setup: OpenAI-compatible server (example: llama.cpp `llama-server`)

Flags from llama.cpp's `tools/server/README.md`:

```
llama-server -m /path/to/model.gguf --host 0.0.0.0 --port 8080 --api-key <a-key-you-choose>
```

`--host` defaults to `127.0.0.1`. Always pass `--port`: the documented default differs between llama.cpp versions.
`--api-key` is optional; if you set it, save the same key on the phone (it is stored in the encrypted vault and sent
only to this server). On the phone: Settings → PC-hosted models → OpenAI-compatible server →
`http://<pc-address>:8080`. A trailing `/v1` is accepted.

LM Studio, vLLM and similar servers use the same two endpoints; their own setup was not checked for this document.

## Helper-bot tools on a PC-hosted model

A helper bot (Bot maker → Run) can use its allowed tools while Chat is on a PC-hosted model, when the model can call
tools. Listing a model says nothing about that, so the app asks separately and shows the answer in Settings →
PC-hosted models and in the Chat header:

| Status shown | Meaning | Tools offered |
|---|---|---|
| Tools: supported (reported by the server) | Ollama lists the `tools` capability for the model, or llama.cpp's server reports `supports_tools` and `supports_tool_calls` for its loaded model | yes |
| Tools: not supported by this model (reported by the server) | the server answered and said no | no |
| Tools: not confirmed | not checked yet, the server was unreachable, or it is a server with no such report (LM Studio, vLLM, an old Ollama) | no |
| Tools: offered because you switched them on | the "Offer tools anyway" switch, for a server that cannot report it | yes |

The check runs when a model is picked and from the *Check tool support* button. It reads metadata only: no chat
request is made and nothing is generated. What it learned belongs to that model; picking another model resets it and
the switch.

What happens in a turn:

- Only the bot's allow-list is offered. Every call goes through the same path as on a cloud provider: the bot's
  allow-list, then the security policy, the approval prompt for anything that is not read-only, and the audit log.
- A call to a tool that was not offered is answered with an error and never reaches the approval prompt. A denied
  approval is answered with an error too. In both cases the model is told and continues.
- Several calls in one reply are run in order. Arguments that are not valid JSON reject the whole reply: nothing is run.
- At most 4 rounds of calls per message, at most 8 calls per reply.
- Stop is honoured between two actions. A request is never retried. If the turn fails or is stopped after an action
  already ran, the message names the actions that ran and says that sending the message again may run them again.
- If tools were switched on by hand and the server refuses them (Ollama: "does not support tools"; llama.cpp:
  "tools param requires --jinja flag"), the reply says so, nothing is run, and the request is not silently repeated
  without tools.

PC setup for tools: with Ollama, use a model whose page lists tool support. With llama.cpp's server, tools need the
Jinja template engine (on by default in the pinned version; `--jinja` on older ones) and a chat template that defines
tool calls; `--chat-template-file` can supply one.

## Addresses the phone accepts

- `https://` anything.
- Plain `http://` only to loopback, `10.x`, `172.16–31.x`, `192.168.x`, link-local, `100.64.0.0/10` (Tailscale /
  Headscale), and IPv6 `fc00::/7`. A host **name** over plain HTTP is resolved first and refused if it points to a
  public address. Plain HTTP is not encrypted: use it on your own network or VPN only.
- No user name/password in the address; cloud-metadata addresses are refused.

## What each failure says

| Situation | Message starts with "PC-hosted model:" and says |
|---|---|
| PC asleep, off, wrong address, other network, server not running or bound to localhost only | could not reach `<address>` … not about internet access |
| Connected, then silence for 180 s | accepted the request but sent nothing … may still be loading a large model |
| Model not on the server (HTTP 404) | does not have the model … `ollama pull <model>` |
| Key missing or wrong (HTTP 401/403) | refused the request as not authorised |
| PC lost mid-reply | connection was lost while the reply was arriving; partial reply discarded |
| Cloud-backed model, PC has no internet (HTTP 502) | your PC answered, but could not reach the internet service behind the cloud-backed model |

In every case nothing is saved and the message returns to the input box, so it can be sent again.

## Limits

- Plan, the assist pop-ups and "Remember this chat" use the PC only under an inference policy
  (`docs/INFERENCE_POLICY.md`: "My PC only", "Prefer PC, then this device", …). With "Use the model I pick" they
  behave as before and do not use the PC server.
- Tool support cannot be confirmed for servers that do not report it; those need the owner's switch.
- With llama.cpp's server the report describes the model the server has loaded, not the model name the phone sends.
- No model download/pull from the phone, no server discovery on the network: you type the address.
- Reasoning-only output (a model that returns no `content`) is shown as an empty reply.

## Checking it yourself against your own server

```
PC_HOST_LIVE_URL=http://192.168.1.20:11434 PC_HOST_LIVE_KIND=ollama \
  ./gradlew :core-llm-factory:test --tests '*PcHostLiveServerTest*' -i
```

Runs the app's probe and chat path (JVM, same transport class as the phone) against that server: list models, stream
a reply, a missing model, stop mid-reply. `PC_HOST_LIVE_KIND=openai-compatible`, `PC_HOST_LIVE_MODEL`,
`PC_HOST_LIVE_KEY` are optional. One of its tests checks tools: it asks the server for tool support and, if the server
reports it, sends a tool exchange (a call, its result, the follow-up) and a helper-bot turn. It is skipped when the
server does not report tool support.

## Talk to PC: draft connector contract

The call-style flow is not yet available. Unlike the existing turn-by-turn setup, its Android connection-preparation adapter takes the owner-selected VPN `Network`, never the process default. Use [Android's network-bound connection API](https://developer.android.com/reference/android/net/Network#openConnection(java.net.URL,%20java.net.Proxy)) without a proxy, record only an opaque network epoch, and invalidate it on VPN loss or replacement. A VPN transport indicator alone does not identify the intended PC.

Before obtaining the bearer token, perform a credential-free, TLS-only connection check (no HTTP request or client key): the normal platform certificate-chain and [hostname verification](https://developer.android.com/reference/javax/net/ssl/HttpsURLConnection) must both pass, and the leaf's public-key hash must match the value the owner independently approved. Repeat this trust requirement on each new HTTPS connection. No custom permissive trust manager, redirects, automatic retries, or default-network fallback. After authenticated inspection of the selected server-local model, send one reviewed text request using that pinned endpoint and the same network epoch. A route change or End discards an obsolete reply; no microphone audio, tools, web lookups, or chat history travel on this turn.

The draft includes offline key-pin, TLS-preflight, and request-preparation tests only. A successful probe does not authorize a later request. Do not use the connection-preparation adapter for a credentialed POST until a dedicated path independently enforces the expected peer and prevents automatic replay. The draft raw socket adapter resolves and connects on the same owner-selected Android VPN. It attempts only one address and rechecks selection before and after connect. The credential-free entry point combines this bound socket with the TLS check for one approved URI, pinned key, and foreground selection. Run it off the UI thread; the selection check must stay false once that turn ends or its route changes. This rejects an obsolete result but does not interrupt a blocked DNS lookup. The Talk to PC screen now runs the same pin + platform-trust TLS check (`TalkToPcSecureCheck` / `TalkToPcTlsTrust`) before any model listing; it still does not call the Android VPN-bound socket entry point (`verifyPcVoiceOnSelectedVpn`). No real VPN traffic, audio, or phone-on-mobile-data test is claimed.

A separate one-shot request boundary now exercises the intended chat transport
with fakes. It requires a fresh PC-only route and a matching peer on the actual
chat socket before looking up the bearer. It checks that selection again before
posting and before accepting a reply. Once consumed, it cannot try even if the
response was lost. End closes the in-flight channel and suppresses late text.
No real HTTP adapter implements this boundary yet; the future socket or client
must independently prove no redirect, authentication follow-up, or replay.

The offline chat codec emits one reviewed user text with no history, tools or
streaming and a fixed 512-token output request, using the existing
[compatible chat shape](https://docs.ollama.com/api/openai-compatibility).
It accepts one completed assistant text response only, not a redirect, an
authentication challenge, a partial reply, a tool call or a refusal. The
future bound HTTP adapter must enforce the response size while reading
and guarantee no redirects or retries independently.

### Experimental chat transport (not wired to Android or used on a live connection)

The draft now pins OkHttp 5.3.2 for a cold, single-use adapter. It takes socket
and DNS providers that must come from the same owner-selected Android VPN.
No app screen supplies those providers yet. Local tests use a refusing
socket factory and do not establish a TLS connection. They do not prove
the real Android VPN binding, wire-level no-replay, or the mobile voice flow.
Do not reuse the existing URLConnection preparation path for a credentialed POST.

- **Authenticate the actual exchange.** The [candidate's call chain](https://github.com/square/okhttp/blob/parent-5.3.2/okhttp/src/commonJvmAndroid/kotlin/okhttp3/internal/connection/RealCall.kt#L183-L198)
  connects before running network interceptors. If this path is adopted, start
  without Authorization. The interceptor must use the actual handshake's leaf
  key, in addition to normal certificate-chain and hostname checks. Only then
  may it obtain the credential for the exact non-expired PC model selection.
  Recheck that selection and End before writing; never substitute a previous
  probe. Adapt the current fake boundary to an in-exchange callback rather than
  pretending this client exposes a pre-open authenticated socket.
- **Bind DNS and connection to one owner-selected VPN.** Android
  [Network](https://developer.android.com/reference/android/net/Network)
  supplies both. No proxy, shared client/pool, cleartext, fallback, caches or
  cookies. A candidate should limit the exchange to HTTP/1.1, a single resolved
  address from the bound network, and no alternate routes or transports.
- **Refuse follow-up requests.** [The candidate's retry logic](https://github.com/square/okhttp/blob/parent-5.3.2/okhttp/src/commonJvmAndroid/kotlin/okhttp3/internal/http/RetryAndFollowUpInterceptor.kt)
  can propose a follow-up on 503 even if connection retries are disabled. Use a
  one-shot body from the start, disable redirects and authenticators, and keep
  an independent once-only check at the network interceptor before sending any
  bytes. Test both the request count and credential lookups, not just the final
  result. A timeout or disconnect leaves delivery unknown, never grounds for
  an automatic retry.
- **Abort rather than drain.** [The HTTP/1.1 implementation](https://github.com/square/okhttp/blob/parent-5.3.2/okhttp/src/commonJvmAndroid/kotlin/okhttp3/internal/http1/Http1ExchangeCodec.kt)
  sometimes drains a response on close. Cancel the call before closing on
  non-success, a rejected encoding, or an oversized reply. Do not negotiate
  compression. Bound delivered body bytes before JSON buffering; do not call
  this a wire byte cap because the client can read ahead. End cancels the call
  and invalidates the foreground turn before any reply can be displayed.

Before wiring the screen or enabling requests, prove these requirements with
local synthetic fixtures for wrong leaf, changed network, cancellation,
redirects, authentication challenges, timed-out and overloaded responses,
oversize, and close behavior. The existing fake exchange tests only prove
the gate and codec; the experimental adapter is not enabled on a live path.

## Talk to PC: check the PC and look at an existing session

Added 2026-12-20. Behind **Advanced → Built-in features → Talk to PC**, default **off**. Restoring a settings backup forces it off. JVM-tested against a synthetic host (`FakePcServer`); not run on a phone.

Reuse **Save and test connection** on **Settings → PC-hosted models**. When the switch is on, that button is fail-closed: it needs `https://` and an owner-approved public-key pin, runs the existing TLS pin check, and only then reuses the metadata probe. It reports these facts separately:

| Fact | Unknown until checked | Example after a check |
|---|---|---|
| Private-host reachability | "This PC: not checked yet" | reachable, cannot be reached, or HTTPS required |
| Certificate trust | "Certificate: not checked yet" | pin matched, pin missing/wrong, or certificate not trusted |
| Metadata access | "Access: not checked yet" | model listing allowed, or refused |
| Chosen model location | "Model: not checked yet" | reported on this PC (not run), not listed, location unknown, or forwarded to the internet |
| Model run | "Model run: not run. A connection check never runs a model." | never claimed from this check |

Plain HTTP and an unverified certificate are refused; there is no fallback to either. The listing is still the existing probe (`GET /api/tags` then `GET /api/version`, or `GET /v1/models`). It sends no chat, audio, or inference request and never falls back to a cloud provider. Changing the selected host, or removing the saved key, clears the facts back to unknown. Picking another model from a list already fetched re-evaluates only the model fact; no new request.

**Last PC checks** lists local snapshots, not actual VictorLinux job sessions. The model is the saved selection, not a model reported by an inference run, and the timestamp is the last check attempt. A disconnected result is marked **stale**. A successful model listing does not prove pairing, execution or current connectivity. Looking at a check never starts a job or sends a turn. A refused access check removes the local snapshot.

Design idea only: [Hermes-Relay](https://github.com/Codename-11/hermes-relay) session list. No new gateway and no device-control path.

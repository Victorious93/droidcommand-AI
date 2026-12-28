# Rival feature plan (living)

Victorious Framework · DroidCommand AI. Plans for features that rival apps shipped, written before any code, in the
scope-first style of `docs/APP_FEATURE_SCOPE.md`. New weekly rival checks add a dated section at the bottom; a
section is never rewritten after it is built, only marked. Nothing here is built yet unless its status says so.

Labels: **[Certain]** read in this repo or on the rival's own page; **[Likely]** strong inference, not tested;
**[Guessing]** assumption. Sizes: **S** about one PR, **M** two or three PRs, **L** four or more or needs a device.
Clean-room rule as elsewhere in this repo: product descriptions only, no rival source read or copied.

---

## 2026-12-21 — Buddy 2.8.1 and the Gemini agent

Sources, read 2026-12-20/21:
- Buddy 2.8.1 (build 438, added 2026-12-16), F-Droid page `f-droid.org/en/packages/app.buddy.assistant/`:
  "New on-phone model: Gemma 4 E2B Buddy, Gemma 4 E2B trained to use the phone with Buddy's Lite tools";
  "On-phone models show what they're doing: loading, reading your request with the time left, writing";
  "Agents' thinking shows in the chat, folded". 2.8.0 (2026-12-13): "On-phone models know the chat so far; phone
  actions that weren't done show as such." **[Certain]**
- Gemini agent, 9to5Google, 2026-12-14 (`9to5google.com/2026/12/14/gemini-app-agent/`): you can "send prompts back
  to back without waiting for Gemini to finish responding"; an animated avatar shows "when Gemini is thinking,
  working, or waiting for you"; tapping it opens Activity with current and past Tasks and what is Scheduled.
  The article does not say how queued prompts are ordered or limited. **[Certain]**

### R1. An on-phone model that can use the phone (Buddy)

**What the rival does.** Ships a small on-phone model fine-tuned to call Buddy's phone tools, and shows the local
model's stage while it works: loading, reading the request with time left, writing.

**What DroidCommand has today.**
- Two on-device engines in Chat: GGUF through llama.cpp (`core-llm-local-android`, `ChatSession.sendLocal`) and
  `.litertlm` through LiteRT-LM (`ChatSession.sendLiteRt`, `ChatRoute.LiteRt`). Both use the chat history. **[Certain]**
- GGUF tool calls work only when the file's chat template declares `<tool_call>` blocks
  (`LocalToolProtocol`, `GgufMetadata`), and then run through the same runner, allow-list and approvals. **[Certain]**
- LiteRT refuses tools outright (`LiteRtLlmProvider.TOOLS_NOTICE`: "The faster engine does not offer helper-bot
  tools yet"). **[Certain]**
- Screen control exists behind per-step approval (accessibility service and Shizuku; see
  `docs/SCREEN_CONTROL_RESEARCH.md`). **[Certain]**
- No recommended model is known to call DroidCommand's screen tools well, and Chat shows only "Thinking…" while a
  local model loads and prefills. **[Certain]** for the label; **[Likely]** that load and prefill are the slow parts.
- No on-device inference has a recorded phone result. **[Certain]**

**Build approach.**
1. *Stage label (S).* **Built 2026-12-21 (`feat/local-model-stage-labels`), JVM-tested, not device-tested.** Chat shows Loading the model… / Reading your message, about N s left / Writing…; the time left comes from this model's own measured reading speed on its previous reply in the app session (none on the first reply), not from native prefill progress, which would need a JNI change. Original plan: Have the local engines report `LOADING`, `READING` (prefill, with tokens done of total so a
   time-left estimate is `remaining / measured rate`) and `WRITING`. Add a `LocalStage` callback next to
   `onTextDelta` in the local and LiteRT providers; show it in place of "Thinking…" in the chat header.
2. *Tools on LiteRT (M).* Use LiteRT-LM's function-calling support if the pinned version has it **[Guessing]**; if
   not, reuse `LocalToolProtocol`'s constrained `<tool_call>` text format on that engine. Keep every call behind
   `SecureToolExecutor` and the approval prompt, unchanged.
   *Built 2026-12-22 (`feat/litert-tools`), JVM-tested, not device-tested:* the text-format route, behind a new
   Advanced switch "Faster engine tools" (off by default; a settings restore turns it off). LiteRT-LM's own
   function calling in the pinned SDK 0.20.1 was not used: its API could not be read from this session (Google's
   Maven repository is blocked here). The model gets the same `<tool_call>` system block and history rendering as
   the GGUF engine, and its reply is parsed strictly by `LocalToolProtocol.parse`; LiteRT-LM is not held to a
   grammar, so a malformed call is refused and nothing runs. Works only with a model trained on that format.
3. *A recommended phone model (M).* Pick one small open model with a licence that allows redistribution or
   download-on-request (Gemma's terms need reading first **[Likely]** an owner decision), add it to the Models
   screen as an optional download with a pinned SHA-256, and run the existing screen benchmark
   (`docs/SCREEN_BENCHMARK.md`) against it. Fine-tuning our own model on our tool schema is a later, separate L item
   and needs the RX 6800 PC.
4. *Done-or-not marks (S).* Buddy marks phone actions that did not happen. Show a "not done" chip on a tool step that
   was refused, timed out or failed, from the existing activity events.
   *Built 2026-12-22 (`feat/chat-not-done-steps`):* the reply now lists "Not done: <tool> (<reason>)" or
   "Partly done: …" lines in red under it, taken from the tool results of that turn (`ChatStepToolRunner` →
   `ToolStepOutcome`/`ChatStepOutcomes`), not from activity events, so it also covers assistant tools that write no
   activity row. Lines are kept for the open chat only and are not saved with the conversation. JVM-tested only.

**Files likely touched.** `core-llm-local/.../LocalLlmProvider.kt`, `core-llm-local-android` engine,
`core-llm-litert/.../LiteRtLlmProvider.kt`, `core-llm-litert-android/.../LiteRtAndroidEngine.kt`,
`core-llm-factory/.../ChatSession.kt`, `app/.../ui/chat/ChatViewModel.kt`, `ChatScreen.kt`, `ChatEngineDisplay.kt`,
the Models screen.

**Size.** L overall (S + M + M + S). Step 1 is the cheapest visible win.

### R2. Folded thinking in chat (Buddy)

**Status (2026-12-21):** first slice **BUILT** (Gemini `thought` parts, local/LiteRT `<think>` split, folded Chat row, off-by-default switch, restore forces off). Anthropic extended thinking and OpenAI reasoning summaries are **not** in this slice. Never run on a phone.

**What the rival does.** Shows the agent's reasoning in the chat, collapsed by default.

**What DroidCommand has today.**
- Gemini's reasoning parts (`"thought": true`) are parsed and dropped so they are never shown as the answer
  (`GeminiGenerateContentApi`). **[Certain]**
- The Anthropic and OpenAI providers do not request or parse reasoning output; no `thinking` field appears in
  `core-llm-anthropic` or `core-llm-openai`. **[Certain]**
- Nothing strips `<think>…</think>` blocks from local reasoning models, so a model such as Qwen3 or DeepSeek-R1
  likely prints its reasoning inline as the answer. **[Likely]**, not run.
- `ChatLine` holds one `text` per reply; there is no place for a second, folded part. **[Certain]**

**Build approach.**
1. *Model (S).* Add `reasoning: String?` to `LlmResponse`/the streaming callback (`onReasoningDelta`), and
   `ChatLine.reasoning`. Saved chats store it so a reopened chat folds the same way.
2. *Sources (M).* Gemini: keep the thought parts instead of dropping them. Anthropic: request extended thinking only
   on models that support it and read the thinking blocks. OpenAI: read reasoning summaries where the API returns
   them. Local: split `<think>` blocks out of the stream while it is generated. Each behind a per-provider test with
   a recorded fixture, no live key needed.
3. *UI (S).* A "Thinking" row above the answer, folded by default, tap to open, with its length. Settings toggle to
   hide it entirely. Reasoning is never spoken by speak mode and never sent back to the model as history unless the
   provider requires it.
4. *Safety (S).* Reasoning text goes through the same redaction as the activity feed before it is stored, because a
   model can echo a secret it saw. **[Likely]** needed; cheap to do.

**Files likely touched.** `core-llm/.../LlmProvider.kt`, `core-llm-google/.../GeminiGenerateContentApi.kt`,
`core-llm-anthropic`, `core-llm-openai`, `core-llm-local`, `core-llm-factory/.../ChatSession.kt` and saved-chat
storage, `app/.../ui/chat/ChatViewModel.kt`, `ChatTurn.kt`, `ChatScreen.kt`.

**Size.** M.

### R3. Several requests in one thread, with a working / waiting-on-you state (Gemini)

**What the rival does.** Lets you send prompts back to back without waiting; shows whether the agent is thinking,
working or waiting for you; Activity lists current, past and scheduled tasks.

**What DroidCommand has today.**
- Chat blocks a second message while one is in flight: `canSend = !state.sending && input.isNotBlank()`, and the
  mic, new-chat and model controls are disabled the same way (`ChatScreen.kt`). Stop exists (`stopSending`). **[Certain]**
- The header says "Thinking…" while sending and nothing else. **[Certain]**
- `core-activity` already models `WAITING_FOR_YOU`, working, stalled, done, failed and stopped per actor
  (`ActivityBoard`, `ActivityApprovalPrompt` emits "Waiting for you: …"), and an Activity screen shows it. Chat
  does not read it. **[Certain]**
- Approval is a modal; a risky chat send is held as `pendingRiskySend`. **[Certain]**

**Build approach.**
1. *Queue (M).* **Built 2026-12-21 (`feat/chat-request-queue`), JVM-tested, not device-tested.** Stop pauses the queue (Send next / Clear) instead of asking. Original plan: A per-conversation FIFO of up to 5 pending messages in `ChatViewModel`. Typing and Send stay enabled
   while a turn runs; a queued message shows as a dimmed bubble with "Queued" and an × to remove or a tap to edit.
   When a turn ends, the next starts with the history including the reply before it. Stop ends the running turn and
   asks whether to keep or clear the queue. A failed turn pauses the queue rather than skipping ahead, because later
   messages may depend on it. The risky-send check runs when a message is *dequeued*, not when typed, so the prompt
   appears in order.
2. *Status in Chat (S).* **Built 2026-12-21 (`feat/chat-status-line`), JVM-tested, not device-tested;** the header now reads Thinking / Writing / Working: tool / Waiting for you. Original plan: Replace "Thinking…" with the chat's own `ActivityStatus`: Thinking, Working (with the
   current tool step name), Waiting for you (tap scrolls to or reopens the approval), Stopped, Failed. Reuse
   `ActivityBoard` rather than a second state machine.
3. *Activity link (S).* Tapping the status opens the existing Activity screen filtered to this chat's runs, which
   already covers Gemini's current/past list. Scheduled runs come from VictorTasker where present.
   *Built 2026-12-22 (`feat/chat-activity-link`), JVM-tested, not device-tested:* a separate Activity button (the
   status pill already opens the chat options) beside the pill, shown for a helper-bot chat and for an assistant
   that has phone tools. It opens Activity listing only that chat, steps open, with "Show everything". Assistant
   turns are now recorded as runs from their first tool call (`LazyTurnRun`), so plain answers stay off the list;
   an approval they wait on now also counts as "Waiting for you" there. Scheduled runs are not in this slice.

**Files likely touched.** `app/.../ui/chat/ChatViewModel.kt`, `ChatScreen.kt`, `ChatTurn.kt` (queue-aware
`afterTurn`), `core-activity/.../ActivityBoard.kt` (a chat-scoped filter), the Activity screen.

**Size.** M. The queue is the risky part: JVM tests for ordering, stop, failure and the risky-send check before any
UI.

### Suggested order

1. R3 status in Chat and R1 stage label together (S + S): both replace "Thinking…" and need no new provider work.
2. R3 queue (M).
3. R2 folded thinking (M), starting with the local `<think>` split, since that one may already show raw reasoning.
4. R1 tools on LiteRT and a recommended phone model (M + M); the model choice needs the owner's licence decision.

All of it stays IMPLEMENTED — NOT DEVICE-VERIFIED until a phone run, per the standing rules in `CLAUDE.md`.

---
_Victorious Framework · DroidCommand AI_

## 2026-12-24 — Related Pilot work

See the separate [Pilot roadmap](PILOT_ROADMAP.md) for the OpenUltron follow-up. The earlier comparison included source inspection, so it is tracked outside the clean-room reviews above.

## Mobile AI comparisons · 26 December 2026

The [Training Center checklist](AI_TRAINING_CENTER.md) tracks RAM guards, session results and on-phone validation. Use the [shared comparison protocol](https://github.com/Victorious93/fleet-manifest/blob/main/docs/specs/MOBILE_AI.md) for task quality and failure counts. Compare warm runs with warm runs. Keep generated text out of evidence and retain owner control over model selection. No physical results or automatic VictorRoute promotion yet.


## 50-product competitive review · 28 December 2026

Owner-approved direction: independent Victorious implementations, not clones, not 50 new dependencies. The review compared mobile apps, private model clients and adjacent agent tools with our existing main. Treat public product documentation as design evidence only. Keep the earlier dated sections intact; check active PRs before assigning a slice.

| Priority | Workstream | Reuse and acceptance |
| --- | --- | --- |
| P0 | Core Fleet, supervised Pilot and private Talk to PC | Complete the existing [Pilot roadmap](PILOT_ROADMAP.md), [Fleet remaining work](FLEET_REMAINING_WORK.md) and PC diagnostics. Synthetic three-app draft decline returns a correlated receipt and zero sends; revocation blocks a second request. Separate paired home-PC read-only checksum; private voice connection, visible mic status, interruption and reconnect without a duplicate job. No new voice provider bridge, public relay or background capture. |
| P0 | Model Library / Training Center | Reuse [AI Training Center](AI_TRAINING_CENTER.md), GGUF/LiteRT, RAM guards and the two-task Prompt Lab. Compare the six synthetic tasks in the shared MOBILE_AI protocol; actual backend, cold/warm TTFT, decode speed, memory, thermals, errors, unsupported tasks. Two phone chipsets; no automated model promotion. VictorRoute suggests only after policy permits, and VictorLinux owns training. |
| P0 | Safe read-only device diagnostics | Use existing paired device identity and typed, read-only capability inventory. Test exact target, expiry, stale data, cancellation and unsupported action outcomes on synthetic apps; neither generic shell nor broad ADB capability is added. |
| P1 | Developer Mode and durable goals | Extend existing Activity, Coding preflight, Plan/Forge and VictorLinux sessions. Display intended workspace, chosen provider/model, bounded goals and a verified checkpoint/receipt; distinguish done, not done, unknown. Review changed files and test result without giving bots extra access. Never retry uncertain side effects. |
| P1 | Context, knowledge and reviewable artifacts | Show selected context and real retrieved source IDs/page, scope, timestamps and missing proof. Reuse existing notes, knowledge, task starters and answer cards; support a safe static file/diagram preview and owner-reviewed export, not executable generated HTML. Projects remain scoped, no implicit memory sharing. |
| P1 | Reusable reviewed tasks and agent teams | Extend existing record/replay, VictorTasker and VictorBots team role/recipe UI. Parameterized inputs, preflight and stop-on-screen-mismatch; each action still passes existing security policy. VictorLinux coordinator owns dispatch. |
| P2 | Optional engines and UI polish | Benchmark a licensed candidate only when the current engines are insufficient; no duplicate runtimes bundled by default. Offline explicit image/audio input, external model storage references, tablet/accessibility polish and workspace summaries may follow measured need. |

Design references (descriptions and docs, not source imports): [Buddy](https://github.com/ghorbelhamdi/buddy-android), [RikkaHub](https://github.com/rikkahub/rikkahub), [PocketPal](https://github.com/a-ghorbani/pocketpal-ai), [AI Edge Gallery](https://github.com/google-ai-edge/gallery), [Aether Android](https://github.com/aether-aiagent/aether), [Zhou-Shilin Aether](https://github.com/Zhou-Shilin/Aether), [Conduit](https://github.com/cogwheel0/conduit), [ChatterUI](https://github.com/Vali-98/ChatterUI), [Maid](https://github.com/Mobile-Artificial-Intelligence/maid), [MLC Chat](https://llm.mlc.ai/docs/deploy/android.html), [MNN Chat](https://github.com/alibaba/MNN/blob/master/apps/Android/MnnLlmChat/README.md), [OpenUltron](https://github.com/codeWithNitish01/OpenUltron), [DroidMind](https://github.com/hyperb1iss/droidmind), [Mobilerun](https://github.com/droidrun/mobilerun), [Mobile MCP](https://github.com/mobile-next/mobile-mcp), [OpenHands](https://docs.openhands.dev/overview/introduction), [Cline](https://github.com/cline/cline), [OpenCode](https://github.com/anomalyco/opencode), [Open WebUI](https://docs.openwebui.com/features/knowledge/), [Gemini Live](https://support.google.com/gemini/answer/15274899), [Claude artifacts](https://support.claude.com/en/articles/17153992-what-are-artifacts-and-how-do-i-use-them), [MacroDroid](https://macrodroid.com/). The VictorBots roadmap owns the corresponding bot-specific priorities.

Status: **PLANNED** for new slices; existing code/test status stays in its feature-specific document. No live provider, physical device, SMS, model download, training or extra permission is authorized by this roadmap. Before implementation, inspect main/active work and reuse the current seams. The 50-product review is a documentation audit, not an APK benchmark.

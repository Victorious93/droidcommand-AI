# DroidCommand AI — Architecture Blueprint (Phase 2)

Status: DRAFT. Reflects the design adopted for implementation; components are
individually classified IMPLEMENTED / PARTIAL / PLANNED / CONFIGURATION-DEPENDENT
in Section 6 — do not read a component's presence in the diagram below as proof
it is built. Source of truth for what actually exists is the repository
itself. (The Phase 1 repository/provenance/licensing audit that preceded this
document was conducted and reported in the originating chat session; it found
the repository empty of code at the time, with no license or branding
findings to carry forward. It was not committed as a standalone file.)

## 1. Why this shape

Phase 1 found no existing code, no Droid Pilot/OpenDroid source, no license
obligations, and no branding to migrate. There is nothing to preserve or
reconcile — this is a greenfield design, not a migration. That removes an
entire category of risk (accidental license violation, silent behavior
regression) but means every capability below starts from PLANNED.

## 2. Module tree

```
DroidCommand AI
│
├── app                      Android application module (UI shell, DI wiring).
│                            Updated 2026-10-08m: UI restyled to OpenDroid's look (neon-green/
│                            near-black palette, bordered cards, bubble chat, 4-tab bottom
│                            bar: Chat/Tools/Memory/Settings; Home stub removed). UNVERIFIED —
│                            not compiled (no Android SDK/AGP here). See audit addendum.
│                            Updated 2026-10-08p: Plan and Logs tabs added (6-tab bar). Plan =
│                            one Forge objective via core-agent.PlanRunner; Logs = read-only
│                            view of a now-wired JsonFileAuditLog. Plan history is in-memory
│                            only. UNVERIFIED on-device; JVM parts tested. See audit addendum.
│                            Updated 2026-09-28: a real Compose/Hilt Phase 0
│                            scaffold now exists on disk (nav skeleton, stub
│                            Home/Chat/Settings screens, and a real Tools
│                            screen wired to a live SecureToolExecutor,
│                            including the run_metasploit_module/
│                            run_setoolkit_attack GUI below). Still excluded
│                            from settings.gradle.kts's active include list
│                            and NOT build-verified — gated on an Android
│                            SDK this environment does not have, same as
│                            before this update.
│                            Updated 2026-10-08 (knowledge-graph K4, correcting
│                            PR #132's own K4 claim — see core-knowledge-android's
│                            row): new ai.droidcommand.app.memory.MemoryController
│                            (Android-free; delete/clearAll cascade over
│                            KnowledgeGraph.searchEntities("") for "list all") +
│                            MemoryViewModel/MemoryScreen (a card list, per-row
│                            delete, a confirm dialog gating "Clear all", an
│                            empty state; compile-only, never run on a device).
│                            AppModule now provides a singleton RoomKnowledgeGraph
│                            as KnowledgeGraph. ChatViewModel takes it, reads a
│                            persisted "Memory" toggle (default off) once at
│                            construction, and only then wires K2's GraphRetriever
│                            and K3's rememberConversation() into its ChatSession;
│                            ChatScreen gained the toggle and a "Remember this
│                            chat" button. A new Home "Memory" button reaches the
│                            screen. 4 new plain-JUnit MemoryControllerTest cases
│                            (the app module's first unit tests) — not run here;
│                            this container cannot resolve the Android Gradle
│                            Plugin at all (dl.google.com denied — see audit
│                            addendum 2026-10-08k), so nothing in :app has ever
│                            been compiled, including this change.
│
├── cli                      Pure Kotlin/JVM device-free CLI entrypoint
│                            (added 2026-09-12). Dispatches Pilot
│                            instructions and Forge objectives against a
│                            real DroidCommandSession, using
│                            LlmProviderFactory.createPlanner for its LLM
│                            planner — the "or a future CLI" half of the
│                            entrypoint gap `app` above names, needing
│                            neither an Android SDK nor a device.
│
├── core-agent               Pure Kotlin/JVM. Agent state machine, tool
│                            registry/executor, bounded retry policy,
│                            conversation context, Planner contract, the
│                            bounded Forge objective loop (ObjectiveEngine),
│                            and DroidCommandSession, which coordinates
│                            Pilot/Forge mode switching. No Android
│                            dependency — testable on any JVM.
│
├── core-llm                 Provider-independent chat/tool-call abstraction
│                            (LlmProvider, LlmRequest/Response, LlmConfig)
│                            plus LlmPlanner, an adapter implementing
│                            core-agent's Planner against an LlmProvider. No
│                            local-model-only provider is implemented yet,
│                            but core-llm-anthropic and core-llm-openai now
│                            supply real ones (PARTIAL — see Section 6).
│
├── core-llm-anthropic       AnthropicLlmProvider — a real LlmProvider
│                            implementation, not a fake, built on
│                            core-remote's RemoteClient/HttpTransport
│                            exactly like core-shell's real subprocess
│                            executor was the only honest choice for a
│                            plain JVM capability. Encodes/decodes the real
│                            Anthropic Messages API JSON shape
│                            (kotlinx.serialization), sends the API key as
│                            an x-api-key header (never Authorization:
│                            Bearer, never cached — read fresh from
│                            LlmConfig.authToken() on every call), and maps
│                            HTTP status codes to LlmError variants
│                            (401/403 -> Authentication, 429/5xx ->
│                            ModelUnavailable, other non-2xx ->
│                            InvalidResponse). Tested against a real local
│                            HttpServer speaking Anthropic's JSON shape —
│                            never a live call to api.anthropic.com, never
│                            a real credential. Two documented, honest
│                            simplifications: tool parameter schemas are
│                            advertised as an open `{"type":"object"}`
│                            because ToolSpec models no parameter schema
│                            yet, and a TOOL-role Message maps to a plain
│                            user message because Message carries no
│                            tool_use_id for Anthropic's native tool_result
│                            block.
│
├── core-config EncryptedSecretsVault (2026-10-07, Phase 1) — SecretsVault that
│                            keeps every secret AES-256/GCM-encrypted at rest
│                            (v1.<iv>.<ct> envelope, AAD bound to the secret id,
│                            fail-closed getSecret, SecretState for re-entry
│                            prompts). Cipher/storage are interfaces: JceAesGcmCipher
│                            takes a SecretKey supplier, so an Android Keystore key
│                            plugs in later. The Android Keystore key loader and
│                            SharedPreferences storage now exist in :app
│                            (security/AndroidSecretsVault.kt; compiles, never run
│                            on a device). 2026-10-18: StrongBox-then-default key
│                            creation, protectionLevel() (core-security
│                            KeyProtectionLevel: STRONGBOX / TRUSTED_ENVIRONMENT /
│                            SOFTWARE / UNKNOWN, a per-device report, not a promise),
│                            useSecret() (byte-array access, zeroed after use) and
│                            ProviderException fail-closed handling.
│                            Design adapted from OpenDroid (Apache-2.0).
│
├── core-remote HttpUrlConnectionTransport (2026-10-07, Phase 1) — Android-safe
│                            transport (java.net.http does not exist on Android);
│                            JVM-tested only. core-llm-factory ChatSession +
│                            CloudProviderCatalog — the JVM-tested chat core used
│                            by the app's ChatViewModel.
│
├── Inference policy (2026-11-12a) — the owner's rule for where text may go:
│                            this device only / my PC only / prefer PC then
│                            device / + confirmed cloud fallback; default
│                            "use the model I pick" (unchanged behaviour).
│                            core-llm-factory `ai.droidcommand.llm.routing`:
│                            InferencePolicy + FileInferenceSettingsStore,
│                            RouteResolver (candidates -> core-llm
│                            DefaultAiProviderSelector.explain; fallback by
│                            ModelRouter.fallsBackOn), RequestBudget,
│                            PolicyInference (planner / one prompt over
│                            ModelRouter), ChatSession.sendRouted. PC tool
│                            calls: structured ids/arguments in
│                            core-llm-openai (opt-in), PcHostClient.inspect
│                            (tools, window, location). :app: policy picker
│                            and route line in Chat; Plan, assist pop-ups,
│                            ask_ai, web search and remembering obey it.
│                            JVM-tested with fake backends; run against real
│                            Ollama and llama.cpp on a host; APK assembles;
│                            NOT run on a device or emulator.
│                            See docs/INFERENCE_POLICY.md.
│
├── PC-hosted models (2026-11-11b) — Chat against a model server on the owner's
│                            own PC (Ollama, or any OpenAI-compatible server)
│                            over a LAN or VPN address. No new module:
│                            core-llm-factory `ai.droidcommand.llm.pchost`
│                            (PcHostAddress, PcHostClient probe/model list,
│                            PcHostErrors, PcHostSettingsStore) +
│                            ChatSession.sendPcHost, chatting through the
│                            existing OpenAiLlmProvider for both kinds.
│                            core-remote gained RequestCancellation (Stop
│                            closes the connection). :app: Settings →
│                            PC-hosted models screen, Chat route/header.
│                            2026-11-11c: a helper bot's tools are offered on
│                            a PC turn when PcHostClient.toolSupport (Ollama
│                            /api/show capabilities, llama.cpp /props
│                            chat_template_caps) reported support, or the
│                            owner switched them on; PcToolSupport is saved
│                            per model. See docs/PC_HOSTED_MODELS.md.
│                            JVM-tested against a controlled server and run
│                            against a real llama.cpp llama-server on a host;
│                            NOT run against a real Ollama, NOT run on a
│                            device. See docs/PC_HOSTED_MODELS.md.
│                            2026-12-20: Talk to PC (`talkToPcEnabled`,
│                            default off; backup restore forces off).
│                            Save and test connection reports reachability,
│                            authorization and chosen model as three facts
│                            (unchecked = unknown). Reuses PcHostClient.probe
│                            — no chat, audio or inference, no cloud fallback.
│                            Authorized sessions listed read-only (host,
│                            model, status, last update); disconnected is
│                            stale; inspect is local. JVM-tested with
│                            FakePcServer; NOT run on a device.
│                            2026-12-21: Talk to PC Save and test is fail-closed
│                            HTTPS + owner pin + TLS (`TalkToPcSecureCheck`,
│                            `TalkToPcTlsTrust` / `PcVoicePinnedTrustManager`)
│                            before the same metadata probe. Certificate trust
│                            and "model run: not run" are separate facts.
│                            No Android VPN binder; NOT run on a device.
│
├── core-llm-google          GeminiLlmProvider (2026-10-07, Phase 1) — Gemini
│                            generateContent / streamGenerateContent?alt=sse,
│                            its own JSON shape (contents/parts,
│                            systemInstruction, functionCall). Key sent as
│                            x-goog-api-key (never ?key=). Tested against a
│                            local mock server only; NOT verified live.
│                            2026-12-21: `"thought": true` parts are captured
│                            as `LlmResponse.Text.reasoning` (not dropped).
│
├── core-llm-groq            GroqLlmProvider (2026-10-07, Phase 1) — delegates
│                            to OpenAiLlmProvider with Groq's
│                            https://api.groq.com/openai base URL; no
│                            duplicated wire logic. Mock-server tested only.
│
├── core-assistants          KAI-003 first slice (2026-12-14): named
│                            Chat assistants (instructions, colour,
│                            model, optional narrower skill/tool list).
│                            Off by default. JVM-tested. Never run on
│                            a device.
│
├── core-generated-ui        KAI-011 first slice (2026-12-13): bounded
│                            `answer-card` JSON parser (choice / yes-no /
│                            tiny form). Off by default. A card can only
│                            produce ordinary chat text. JVM-tested.
│
├── core-checkins            KAI-008 first slice (2026-12-13): notify-only
│                            scheduled check-ins. Cap 10, min interval 1 hour.
│                            Empty tool allow-list (model-text only). Off by
│                            default. JVM-tested. Never run on a device.
│
├── core-quick-commands      Quick offline commands (2026-12-14): phrase matcher
│                            + fixed allow-list + confirm/skip engine. Off by
│                            default. JVM-tested. Never run on a device.
│
├── core-local-api           On-phone model share (2026-12-14): loopback
│                            OpenAI-compatible HTTP for other apps on this
│                            phone. Off by default. Text from the loaded
│                            GGUF or LiteRT-LM file only. JVM-tested. Never
│                            run on a device.
│
├── core-billing             Phase 6 Option A (2026-10-08): Plan/ProFeature/
│                            Entitlement, EntitlementProvider (Null = FREE),
│                            PlayEntitlementMapper (fail-closed purchase ->
│                            entitlement) and FeatureGate. JVM, stdlib only,
│                            5 unit tests. NO Play Billing Library glue, no
│                            UI, no feature is actually gated yet.
│
├── core-rag-android         Phase 5 Android half (opt-in via includeAndroid, minSdk 26): RoomVectorStore +
│                            DocumentLibrary (Room, schema v1 exported) and PdfBoxTextExtractor (pdfbox-android
│                            2.0.27.0; text only, no OCR). 10 Robolectric tests; never run on a device. :app wires it
│                            via DocumentRuntime, but Attach stays disabled until an EmbedderProvider is supplied
│                            (the real embedder is in minSdk-28 core-llm-local-android; decision open).
│
├── core-rag                 Embedder (seam only) / TextChunker (512-word windows,
│                            64 overlap — words, not model tokens) / VectorStore +
│                            InMemoryVectorStore (brute-force cosine) /
│                            DocumentRetriever (2026-10-09, Phase 5 JVM slice).
│                            ChatSession takes an optional `documents` retriever and
│                            adds the top passages to the final user message framed as
│                            untrusted file content, per request, never saved to
│                            history. Also PlainTextDocument (strict .txt/.md loader)
│                            and FileVectorStore (JVM file-persisted VectorStore,
│                            atomic write, loud failure on a corrupt file;
│                            2026-10-09k). Embedder also has embedQuery (2026-10-09n):
│                            the default treats a query as a passage, but an asymmetric
│                            model overrides it (LocalEmbedder's documentPrefix/
│                            queryPrefix, for nomic's search_document:/search_query:);
│                            DocumentRetriever embeds queries through it.
│                            LlamaCppEmbeddingBackend (core-llm-local-android,
│                            2026-10-09l) now backs the EmbeddingBackend seam with
│                            real JNI entrypoints, compiled and linked against the
│                            real llama.cpp on a host build — but NO embedding has
│                            ever actually been computed (no model available; see
│                            that module's row). NO PDF extraction, NO Room
│                            persistence, NO :app attach UI yet — see the
│                            2026-10-09i/j/k/l/n addenda.
│
├── core-n8n                 Self-hosted n8n client (2026-10-31). N8nServerUrl
│                            (HTTPS always; HTTP only for LAN / loopback /
│                            .local, with a warning; cloud-metadata blocked),
│                            N8nClient (GET /api/v1/workflows with
│                            X-N8N-API-KEY; webhook POST without the key),
│                            N8nResultWords, n8n_list_workflows /
│                            n8n_run_workflow tools (SENSITIVE / NETWORK,
│                            always confirm; AI gate OFF by default).
│                            Mock-server unit tests only — never a live n8n
│                            or a real key. :app Advanced → n8n screen
│                            stores the key in EncryptedSecretsVault.
│
├── core-websearch           WebSearchClient / WebSearchResult / WebSearchOutcome
│                            (2026-10-08, Phase 4 web-search half only) —
│                            BraveWebSearchClient (X-Subscription-Token header)
│                            as primary, SerpApiWebSearchClient (api_key query
│                            param) as fallback, composed by
│                            FallbackWebSearchClient, matching the Consumer
│                            Roadmap's "Brave primary, SerpAPI fallback"
│                            wording exactly. Built on core-remote's
│                            RemoteClient/JdkHttpTransport (reused, not a new
│                            HTTP client, per that phase's own instruction);
│                            kotlinx.serialization wire types kept private and
│                            separate from the public WebSearchResult contract,
│                            same pattern as core-llm-openai/-google. 13 unit
│                            tests against a local mock HttpServer only — never
│                            a live Brave/SerpAPI call or a real key. Wired into
│                            cli (2026-10-09) as the new `web_search` Tool
│                            (SENSITIVE/PermissionCategory.NETWORK, same approval
│                            gate as every other network-reaching CLI tool):
│                            NullWebSearchClient unless DROIDCOMMAND_CLI_BRAVE_API_KEY
│                            and/or DROIDCOMMAND_CLI_SERPAPI_API_KEY is set
│                            (webSearchClientFor, cli/WebSearchCommands.kt).
│                            `./gradlew :core-websearch:test :cli:test` and the full
│                            suite (minus core-mcp, an unrelated pre-existing network
│                            gap) BUILD SUCCESSFUL — see the 2026-10-09 audit addendum.
│                            :app chat toolbar toggle ON DISK, UNBUILT (2026-10-09b):
│                            ChatSession(webSearch, send(useWebSearch)) is JVM-tested;
│                            Compose glue + Settings key rows are not compiled. The STT/TTS half
│                            of Phase 4 (core-voice) is Android-only and still NOT
│                            STARTED.
│
├── core-voice               VoiceController / SpeechToText / TextToSpeechEngine seams,
│                            SpeechText.clean (2026-10-09c, Phase 4 voice half) —
│                            pure JVM, Null* fail-closed engines; permission denial,
│                            unavailable or throwing engines degrade to a message.
│                            9 JVM tests. core-voice-android (SpeechRecognizer /
│                            TextToSpeech wrappers, partly adapted from OpenDroid,
│                            Apache-2.0) and the :app mic/speak UI are UNBUILT.
│                            2026-10-09e (V1+V2 seam): NeuralTextToSpeech (streams a
│                            NeuralSynthesizer into an AudioSink, cancel-safe, exactly-once
│                            onDone), FallbackTextToSpeech / TtsEngineChoice / selectTts —
│                            JVM-tested with fakes. 2026-10-09f adds VoiceModelRepository
│                            (SHA-256-verified downloads), WakeWordController +
│                            AudioWakeWordDetector (counted mic holds), VoiceApprovalProvider
│                            (deny-biased, challenge word, audited) and VoiceSettings.
│                            2026-10-09g: VoiceModelRepository installs from pinned .tar.bz2
│                            archives; VoiceModelCatalog (no-GPL: KWS wake word + LJ Speech
│                            voice); live-download test passed. 75 JVM tests in total.
│
├── core-voice-neural-android  SherpaOnnxSynthesizer (VITS/Piper over the PREBUILT
│                            sherpa-onnx v1.13.8 release AAR, SHA-256-pinned by
│                            scripts/fetch-sherpa-onnx.sh) + AudioTrackSink, plus
│                            SherpaKeywordEngine / AudioRecordSource / WakeWordService (V3).
│                            ASSEMBLES (2026-10-09g, real Android SDK): linked into :app,
│                            :app:assembleDebug passes. NEVER RUN on a device/emulator.
│                            Universal debug APK 20.0 -> 149.8 MB (4 ABIs; arm64 libs ~31.6 MB).
│
├── core-templates           PromptTemplate/TemplateEngine ({{var}} expansion),
│                            Skill/SkillApplier, bundled 20 templates + 5
│                            skills, idempotent seeding (2026-10-07, Phase 3,
│                            JVM half only). In-memory stores only; the
│                            Room-backed stores are core-templates-android.
│
├── core-templates-android   Room-backed TemplateStore / SkillStore (2026-10-08, Phase 3
│                            Android half, storage only). Opt-in (includeAndroid),
│                            minSdk 26. Built-ins cannot be deleted (seeding would
│                            resurrect them); edits survive re-seeding; unknown stored
│                            enum values read back as safe defaults. 9 Robolectric
│                            tests incl. close/reopen of a file-backed DB, one
│                            mutation-checked. NOT run on a device; no pickers, no
│                            fill-in form, not wired into :app.
│
├── core-knowledge-android   Room-backed KnowledgeGraph (2026-10-08, knowledge-graph K1,
│                            storage only). Opt-in (includeAndroid), minSdk 26.
│                            Same observable behavior as InMemoryKnowledgeGraph
│                            (differential-tested); traversal/neighbors are indexed;
│                            searchEntities is an O(n) Kotlin substring match.
│                            11 Robolectric tests, two mutation-checked. NOT run on a
│                            device. Retrieval (K2) lives in core-agent.GraphRetriever and
│                            ChatSession's `knowledge` param; extraction (K3) is
│                            ChatSession.rememberConversation() + its `knowledgeGraph`
│                            param (both off by default). K4 (view/delete UI + the
│                            chat on/off gate) is in :app — see that row. PR #132's
│                            title claimed K4 was built in that PR; the merged diff was
│                            K3 only, so this file's K4 status below is what a later
│                            session actually built and is the state to trust.
│
├── core-llm-local-android   Phase 2 native half (B: native build, C: JNI backend, D: Vulkan).
│                            Android library (opt-in, includeAndroid, minSdk 28).
│                            Fetches llama.cpp b13368 (v1.2.0) and Khronos Vulkan-Headers
│                            vulkan-sdk-1.4.363.0, each pinned to a verified commit
│                            (scripts/fetch-llama-cpp.sh); ggml-vulkan's CMake adds
│                            Shaderc/glslang/SPIRV (SHA-256 pinned, runtime shader
│                            compile; licences in third_party/vulkan-shaderc/); builds
│                            libllama + libggml* + libggml-vulkan + the JNI shim for
│                            arm64-v8a and x86_64 (`-PabiFilter=arm64-v8a` skips x86_64). LlamaCppBackend (InferenceBackend)
│                            supports CPU and VULKAN; probeCapabilities()/create()
│                            read ggml's device registry. Token bytes cross JNI raw and
│                            Kotlin reassembles UTF-8 (Utf8StreamDecoder). CPU inference
│                            is verified for real on a Linux x86_64 HOST only
│                            (scripts/host-smoke-test.sh). The VULKAN path is COMPILED
│                            ONLY: no GPU, device or emulator has ever run it. No
│                            OpenCL (deferred), no armeabi-v7a, not wired into :app.
│                            2026-11-11: the "not wired into :app" above is stale (the
│                            app's LocalModelRuntime builds LlamaCppBackend). The shim
│                            now decodes the prompt in n_batch pieces (a prompt over 512
│                            tokens used to abort the process), has requestStop (atomic
│                            flag + llama.cpp abort callback, so Stop works before the
│                            first token), clamps n_ctx to the trained window, and
│                            reports llama.cpp's own error lines on a failed load.
│                            scripts/host-chat-flow.sh drives the app's real
│                            LocalModelRuntime -> ChatSession -> LocalLlmProvider ->
│                            JNI -> llama.cpp chain on a Linux host (RUN, 14 checks;
│                            random-weight GGUF). Still never run on Android.
│                            Phase 5 (2026-10-09l, review fixes 2026-10-09n):
│                            LlamaCppEmbeddingBackend (core-llm-local's
│                            EmbeddingBackend) — a second, separate native context
│                            (`DcaEmbeddingContext` in the same llama_jni.cpp,
│                            embeddings=true, CPU only) added alongside the existing
│                            chat-generation entrypoints. Pooling is left
│                            LLAMA_POOLING_TYPE_UNSPECIFIED so each model's own
│                            trained pooling applies (mean for nomic, CLS for
│                            BGE/E5) — an earlier revision forced MEAN, which
│                            mis-pools a CLS model. load/embed/unload are
│                            @Synchronized (unload frees the native context; a racing
│                            embed would be a use-after-free). Compiled AND LINKED for
│                            real against the pinned llama.cpp on a Linux x86_64 host
│                            (cmake build of dca_llama_jni; exported symbols and
│                            shared-lib deps confirmed with nm/ldd) — stronger than a
│                            syntax-only check. Status (2026-10-09o): the NATIVE shim
│                            is RUNTIME VERIFIED ON A HOST — real nomic-embed-text-v1.5
│                            Q4_K_M produced 768-dim, finite embeddings; related
│                            query/passage scored above an unrelated one; repeat calls
│                            were identical; unload ran. Pooling resolved to the
│                            model's own MEAN (GGUF pooling_type=1). The Kotlin wrapper
│                            (LlamaCppEmbeddingBackend.kt) uses no Android API: it was
│                            compiled unmodified with the project's Kotlin compiler and
│                            run on the host through LocalEmbedder (2026-10-09q,
│                            single-threaded). The Android library build (AGP/NDK) and
│                            any device run are unverified. Retrieval quality was
│                            measured once with this model (2026-10-09r): good at
│                            128-word chunks, weak at the 512-word default.
│
├── Tool-call protocol (2026-11-11c) — shared by every chat path. core-agent
│                            Message carries toolCalls (ToolCallRequest: id,
│                            name, argumentsJson) and toolCallId; core-llm
│                            LlmResponse.ToolCall carries id, argumentsJson,
│                            text and additionalCalls (every call of one
│                            response). core-llm-openai sends assistant
│                            `tool_calls` and `tool` messages with the exact
│                            ids/arguments and joins streamed fragments per
│                            index; core-llm-anthropic sends tool_use /
│                            tool_result blocks; core-llm-google still
│                            replays calls as text (named gap).
│                            ChatSession.turn runs every call of a response
│                            in order through the bot's ToolRunner, answers
│                            each under its id, never retries, and names the
│                            actions that already ran when a turn fails or is
│                            stopped. Stored conversations are unchanged
│                            (user text + final reply). Test server that
│                            refuses malformed transcripts:
│                            core-llm-openai testFixtures StrictChatServer.
│                            ObjectiveEngine (Pilot/Forge) still appends
│                            id-less TOOL messages, sent as `user` as before.
│
├── core-llm-local           LocalLlmProvider (2026-10-07, Phase 2, JVM slice only) —
│                            2026-11-11c: on-device tool calling for one
│                            combination (LocalToolProtocol): a backend with
│                            grammar support and a model whose GGUF chat
│                            template defines <tool_call>. The reply is held
│                            to a GBNF grammar (text, or 1-4 calls to an
│                            offered tool) and validated again in Kotlin
│                            before anything runs. toolSupport() gives the
│                            status and the reason shown when unsupported.
│                            The JNI shim passes the grammar to llama.cpp's
│                            grammar sampler (run on a host with random
│                            weights; no trained model, no device).
│                            ProviderType.LOCAL StreamingLlmProvider over an
│                            InferenceBackend seam; ModelRepository with
│                            SHA-256 verify-before-load; BackendSelector
│                            (CPU/OpenCL/Vulkan); ModelBenchmark;
│                            Utf8StreamDecoder. 2026-12-21: splits
│                            `<think>…</think>` into `LlmResponse.Text.reasoning`
│                            (`ThinkTagSplitter`; tags split across chunks,
│                            several blocks, unclosed block). Pure JVM, tested against FAKE
│                            backends; the real llama.cpp backend lives in
│                            core-llm-local-android. core-llm-factory builds a
│                            `local` provider from config when given
│                            LocalProviderResources (2026-10-08e); no real
│                            caller constructs those yet.
│                            2026-10-11: ModelRepository.install (https download to a
│                            .part file via the ModelDownloader seam, moved into place
│                            only after size + SHA-256 match; never throws) with
│                            HttpsModelDownloader, and EmbeddingModelCatalog (pinned
│                            2026-11-11: GgufMetadataReader/GgufCompatibility (pure-Kotlin
│                            read of a file's own key/values: trained context, shape,
│                            split/adapter/mmproj/embedding detection); LocalLlmProvider
│                            loads at min(registered, trained) context, uses the model's
│                            real KV-cache cost in RamFit, is stoppable, and explains a
│                            failed load; LocalProviderPool (one loaded model per process).
│                            nomic-embed-text-v1.5 Q4_K_M, ~84 MB, Apache-2.0). JVM-tested
│                            with a fake downloader; the real Hub download was run once
│                            (DCA_NETWORK_TESTS=1). :app's DocumentRuntime/Chat screen use it
│                            for the Download button; that glue compiles, never run on a device.
│                            2026-10-11b: resume — an interrupted install keeps its .part
│                            file and HttpsModelDownloader continues with an HTTP Range
│                            request (200 = restart, 416 = discard). :app asks before
│                            downloading on a metered network (ACCESS_NETWORK_STATE).
│
├── core-llm-litert          Optional second on-phone engine (KAI-005 first
│                            slice, 2026-12-14). JVM seam only: engine pick
│                            (GGUF default vs LiteRT-LM), CPU/GPU/NPU
│                            fallback with a plain message, `.litertlm`
│                            import (no download), Chat labels. GGUF is
│                            unchanged. Native SDK lives in
│                            core-llm-litert-android (opt-in,
│                            `com.google.ai.edge.litertlm:litertlm-android:0.20.1`,
│                            Apache-2.0, arm64-v8a only). Toggle
│                            `fasterEngineEnabled` default OFF; restore
│                            forces it off. 2026-12-21: same `<think>` split
│                            as GGUF (`ThinkTagSplitter`). Never run on a device.
│
├── core-llm-openai          OpenAiLlmProvider — a second real LlmProvider,
│                            speaking the OpenAI Chat Completions API
│                            shape that OpenAI itself serves and that most
│                            self-hosted "OpenAI-compatible" servers
│                            (Ollama, vLLM, LM Studio, llama.cpp's server)
│                            implement too, so config.endpoint pointing at
│                            a local server is the expected case, not an
│                            edge case. Built on the same core-remote
│                            RemoteClient/HttpTransport as
│                            core-llm-anthropic. Unlike Anthropic's API,
│                            this one genuinely does use RemoteClient's
│                            built-in bearer-token auth (OpenAI's real API
│                            accepts Authorization: Bearer for real), and a
│                            missing key is not rejected up front — many
│                            self-hosted OpenAI-compatible servers accept
│                            requests with no key at all, so failing closed
│                            here would misrepresent what this shape
│                            actually requires. Same two documented
│                            simplifications as core-llm-anthropic (open
│                            tool parameter schema; TOOL-role Message maps
│                            to `user`, not OpenAI's native tool role,
│                            since Message carries no tool_call_id).
│
├── core-tools-android       DeviceController (the extension point for
│                            actual device control — mirrors
│                            core-build.BuildExecutor), a device-agnostic
│                            UiNode/UiTree/Selector domain model, and Tool
│                            wrappers (tap/swipe/type/pressKey/launchApp/
│                            findElement/tapElement/getUiTree/
│                            listInstalledApps/takeScreenshot) gated by
│                            core-security exactly like core-build's
│                            BuildTool. NullDeviceController is the only
│                            implementation — every method fails
│                            explicitly ("no real device is connected"),
│                            never fabricating a successful tap or UI
│                            read. A real Android-backed controller
│                            (PLANNED) needs the Android SDK and a
│                            connected/emulated device this environment
│                            does not have.
│
├── core-shell               Unlike core-tools-android/core-build, a real,
│                            working ShellExecutor genuinely belongs here:
│                            spawning a subprocess is a plain JVM
│                            capability, not an Android-only one.
│                            ProcessBuilderShellExecutor runs a command as
│                            a plain argv vector (never `sh -c "..."`, so
│                            shell-metacharacter injection is impossible
│                            by construction), fail-closed by default
│                            (empty executable allow-list — nothing runs
│                            until explicitly permitted), with a real
│                            enforced timeout and real cancellation.
│                            Tested against real subprocesses (echo, true,
│                            false, sleep, pwd, env, seq), not mocked.
│
├── core-root                RootTool declares requiresRoot=true and
│                            SecurityLevel.ROOT, closing the loop on
│                            core-security's rootEnabled/rootAvailable
│                            gate (built in an earlier phase, never
│                            exercised end-to-end until now).
│                            PolicyEnforcingRootExecutor adds a second,
│                            narrower fail-closed allow-list layer beneath
│                            that session-level gate. NullRootExecutor is
│                            the only RootExecutor — isRootAvailable()
│                            truthfully returns false, and execute() fails
│                            explicitly rather than fabricating a
│                            successful elevated command. A real
│                            rooted-device executor (PLANNED) needs an
│                            actual rooted device this environment does
│                            not have. RootProvider (added 2026-09-10)
│                            extends RootExecutor with provider identity/
│                            health/capability reporting; MagiskProvider is
│                            a real implementation (real process-based
│                            detection, cached root-shell probing, real
│                            su-backed execution with injection-safe
│                            quoting) — real on-device verification stays
│                            IMPLEMENTED — NOT RUNTIME VERIFIED, same as
│                            every other real executor in this module.
│                            SuClientDetector (added 2026-12-22, PR #535,
│                            ported from VictorRoot) runs `su -v` once on
│                            explicit request and labels the client as
│                            Magisk, KernelSU family or APatch; never an
│                            access decision. DetectRootClientTool (added
│                            2026-12-24) exposes it as the read-only tool
│                            `detect_root_client` behind the root gate
│                            (ROOT level, owner approval every time).
│                            Registered in the CLI (2026-12-25), where ROOT is
│                            never granted, so it is refused and `su` never
│                            runs. Registered in :app (2026-12-27) with
│                            VictorSuiteSuClientCheck: VictorSuite's shell
│                            broker runs `su -v` as a root one-shot after the
│                            owner approves on VictorSuite's screen; the app
│                            never spawns su (shell-route guard forbids
│                            SuClientDetector and the default constructor in
│                            :app). NEXT: an explicit-tap screen
│                            (FLEET_REMAINING_WORK.md P2).
│
├── core-termux               (added 2026-09-13) Fills
│                            core-security.ExecutionTargetType.TERMUX, a
│                            slot declared since CAP-011 but unimplemented.
│                            Kept separate from core-root deliberately:
│                            Termux execution is SecurityLevel.SENSITIVE/
│                            PermissionCategory.TERMINAL from this app's own
│                            policy standpoint, not SecurityLevel.ROOT —
│                            TermuxTool mirrors core-shell.ShellTool, not
│                            core-root.RootTool. TermuxExecutor is the
│                            extension point (mirrors RootExecutor);
│                            NullTermuxExecutor is the only always-present
│                            implementation. AdbTermuxExecutor is a real
│                            backend dispatching Termux's publicly
│                            documented `com.termux.RUN_COMMAND` intent as
│                            root (`am start-foreground-service` via the
│                            injected RootExecutor, since the adb shell user
│                            cannot hold the dangerous RUN_COMMAND
│                            permission), refusing up front unless the
│                            device's termux.properties sets
│                            allow-external-apps=true, and reading output
│                            back via the same RootExecutor (2026-09-26
│                            correction; see that audit addendum) —
│                            IMPLEMENTED — NOT
│                            RUNTIME VERIFIED, since no adb/Termux device
│                            exists in any environment this was built in;
│                            see the "Termux ExecutionTarget" audit
│                            addendum for the full record, including the
│                            AndroidIDE/android-code-studio survey that
│                            surfaced this as the right next capability and
│                            its GPLv3-vs-clean-room-protocol licensing
│                            note.
│
├── core-shizuku             (added 2026-10-19) CAP-018 first slice. JVM
│                            module: four-state Shizuku/Sui detector
│                            (GRANTED/DENIED/NOT_INSTALLED/NOT_RUNNING),
│                            PrivilegedShell, NullPrivilegedShell,
│                            ShizukuTool (run_shizuku_command /
│                            shizuku_read_device_state / shizuku_read_package_info / shizuku_read_crash_lines / shizuku_install_apk / shizuku_pm_grant /
│                            shizuku_grant_runtime_permission / shizuku_revoke_runtime_permission),
│                            ShizukuExecutionTarget (ExecutionTargetType.ANDROID).
│                            2026-10-31f: EmbeddedStartPolicy / boot plan /
│                            pairing validator / EmbeddedShizukuCopy. Android
│                            host embeds official Shizuku v13.6.0 server+
│                            starter + libadb (Apache-2.0) and can start it
│                            from Advanced (wireless pair or root) with
│                            Start on boot OFF by default. Every privileged op is
│                            still gated by SecureToolExecutor /
│                            ApprovalPrompt. Kali/pentest gates untouched.
│                            IMPLEMENTED — NOT RUNTIME VERIFIED (no live
│                            Shizuku/Sui or real phone in this environment).
│
├── core-build               BuildRequest -> WorkspaceManager -> BuildPipeline
│                            -> BuildExecutor -> BuildResult -> Artifact.
│                            WorkspaceManager, WorkspacePathValidator,
│                            BuildPipeline, SystemBuildEnvironmentDetector,
│                            and DryRunPlanner are real, working
│                            implementations against real java.nio.file
│                            operations — not fakes. MockBuildExecutor
│                            never performs a real build (see
│                            docs/CORE_BUILD.md). No AndroidGradleBuildExecutor
│                            exists yet (PLANNED — needs the Android
│                            SDK/AGP this environment does not have).
│                            core-build-local supplies a real
│                            LocalProcessBuildExecutor for
│                            ProjectType.JVM/NATIVE/GENERIC builds, and
│                            core-build-remote a real RemoteBuildExecutor
│                            over core-remote's RemoteClient.
│
├── core-build-local          LocalProcessBuildExecutor — a real
│                            BuildExecutor, not a fake, for
│                            ProjectType.JVM/NATIVE/GENERIC: spawning a
│                            build command is a plain JVM/OS capability,
│                            not an Android-only one, so a real
│                            implementation was the honest choice here too
│                            (same reasoning as core-shell/
│                            core-llm-anthropic/core-llm-openai).
│                            ProjectType.ANDROID is refused outright — that
│                            needs the Android Gradle Plugin/SDK this
│                            executor does not provide. Delegates the
│                            actual process spawn to core-shell's
│                            ShellExecutor rather than reimplementing
│                            ProcessBuilder handling, and never invents a
│                            build command from ProjectType — the command
│                            and any expected artifact paths come entirely
│                            from BuildRequest.metadata, so it never
│                            guesses at "likely" build outputs. Tested
│                            against a real `javac` invocation (and, via
│                            BuildPipeline, a real end-to-end workspace →
│                            compile → checksummed-artifact run) — the JDK
│                            tools present in this sandbox even without an
│                            Android SDK.
│
├── core-build-remote        RemoteBuildExecutor — a second real
│                            BuildExecutor, delegating the actual build to
│                            a remote build server over core-remote's
│                            RemoteClient/HttpTransport. Sending an HTTP
│                            request with the workspace's source archived
│                            inside it is a plain JVM/OS capability, the
│                            same reasoning that made core-build-local,
│                            core-shell, and both LLM providers real rather
│                            than fake. Unlike core-build-local, it never
│                            refuses ProjectType.ANDROID — the whole point
│                            of a remote build server is that *it*, not
│                            this sandbox, is expected to carry the Android
│                            SDK/AGP. Speaks a single synchronous
│                            request/response protocol this repository
│                            defines itself (there is no vendor API to
│                            conform to, unlike Anthropic/OpenAI): the
│                            workspace's source directory is zipped and
│                            base64-encoded into the request body, and a
│                            returned artifact's bytes are decoded, written
│                            to disk, and checksummed locally rather than
│                            trusting anything the server claims about its
│                            own output. Tested against a real local
│                            HttpServer, never a real build service.
│
├── core-apk-lifecycle        ApkLifecyclePipeline consumes an already-
│                            completed core-build.BuildResult (building
│                            and deploying are separate concerns) and
│                            orchestrates select-artifact → install →
│                            launch → (best-effort) collect logs →
│                            (optional) test → result through an
│                            ApkLifecycleExecutor extension point — same
│                            pattern as BuildExecutor/DeviceController.
│                            NullApkLifecycleExecutor is the fail-closed
│                            default; AdbApkLifecycleExecutor (ROADMAP-087,
│                            added 2026-09-17) is a real adb-shell-backed
│                            implementation — install/uninstall via
│                            `adb install`/`adb uninstall`, launch via
│                            `resolve-activity`+`am start`, log collection
│                            via `pidof`+`logcat --pid=`, and instrumented
│                            tests via `pm list instrumentation`+
│                            `am instrument -w -r`'s raw status-code
│                            protocol — tested against a real scripted `adb`
│                            subprocess (IMPLEMENTED — NOT RUNTIME VERIFIED
│                            against a real device, none connected here).
│
├── core-remote               RemoteEndpoint (HTTPS-by-default, path-only
│                            resolution so a request can never be aimed at
│                            an unintended host), HttpTransport +
│                            JdkHttpTransport (a real java.net.http-backed
│                            implementation, tested against a real local
│                            HTTP server on loopback), and RemoteClient
│                            (bearer-token auth, bounded retry reusing
│                            core-agent's RetryPolicy, 5xx retried / 4xx
│                            never retried). The one module so far with a
│                            genuinely working implementation, not only an
│                            interface plus fakes — see Section 5d.
│                            MutualTlsConfig adds opt-in mutual TLS
│                            (client certificates) to JdkHttpTransport,
│                            tested against a real TLS handshake with a
│                            real keytool-generated private CA and
│                            server/client certificate chain.
│                            pairing/ adds a transport-agnostic device
│                            pairing protocol (mutual HMAC handshake,
│                            HKDF session keys, AES-256-GCM records with
│                            replay rejection, brute-force lockout).
│
├── core-remotecontrol        (added 2026-10-20; frozen top-level envelope 2026-10-20g;
│                            FO clarifications 2026-10-20h: future-skew only,
│                            targetNodeRef errors, camelCase envelope /
│                            snake_case BridgeRequest wrapper)
│                            JVM data model, top-level nonce/timestampMs/
│                            ttlMs/destructive, three binding codecs
│                            (EDL parcelables vs HackerAI/Pentest JSON AIDL),
│                            ReplayGuard keyed by (sourceNodeRef, nonce),
│                            OpDescriptor / capabilities.get,
│                            NodeMacroRunner, trust pipeline (pairing →
│                            external-control OFF → replay → policy),
│                            RemoteErrorCategory, frozen STATUS-TRAY
│                            (node.status.get standalone op, not
│                            remote.command actionRef; docs/specs/STATUS_TRAY.md),
│                            frozen SETTINGS/BACKUP bundle
│                            (docs/specs/UNIFIED_BACKUP.md) plus versioned
│                            local JSON (macros+mappings+pairings),
│                            VictorSpoof KnownFleet target isolated from
│                            destructive. No live wipe/power-off/lock/
│                            RustDesk. Distinct from core-remote (HTTP).
│                            Spec: docs/specs/REMOTE_CONTROL.md.
│
├── core-security             SecurityPolicy, SecurityPolicyEnforcer, and
│                            SecureToolExecutor: authorizes a tool
│                            invocation (root/permission/confirmation)
│                            before it ever reaches ToolExecutor — a
│                            PolicyDecision.Deny means the tool is never
│                            invoked at all, regardless of what an LLM or
│                            planner requested. Root/permission checks are
│                            injected functions (rootAvailable,
│                            grantedPermissions), so the policy itself
│                            stays device-agnostic and fully testable.
│                            ActionRisk/ActionRiskClassifier/
│                            AutoApprovalPolicy / YoloMode (2026-10-18,
│                            design from Victorious93/opendroid,
│                            Apache-2.0): optional
│                            SecurityPolicy.autoApprovalPolicy (null =
│                            unchanged) may waive the confirmation prompt
│                            only for tools explicitly declared READ_ONLY
│                            and not structurally hard-gated. YoloMode is
│                            an explicit, default-off override that also
│                            waives shell/Termux/root/grant-gated/fleet
│                            confirmations; Kali/pentest authorization
│                            gates still always prompt. JVM-tested
│                            against fakes; never run on a device.
│                            EmergencyStop (2026-12-26, PILOT_ROADMAP P0 #1):
│                            one cancellation path for Pilot, supervised
│                            phone control, MCP phone steps, notification
│                            Stop, floating Stop, optional local voice stop,
│                            and opt-in double Volume Down. Stop reasons are
│                            source labels only (no screen text). Volume Down
│                            is default OFF; a settings restore forces it
│                            OFF. Key capture unavailable reasons keep the
│                            on-screen Stop. JVM-tested; never run on a
│                            phone. Normal volume outside a run still needs
│                            a physical-device confirmation.
│
├── core-config               ConfigSource/ConfigReader plus LlmConfigLoader
│                            and SecurityPolicyLoader, which build
│                            core-llm's LlmConfig and core-security's
│                            SecurityPolicy from a key/value source. No
│                            secret is ever held as a plain field — an API
│                            key is read from the source fresh on every
│                            authToken() call, not captured at load time.
│                            Updated 2026-10-30 (Kai Foundation): 
│                            AssistantCapabilitySettings — nine
│                            Kai-integration gates, all default OFF,
│                            persisted fail-closed; never includes
│                            externalControlEnabled.
│
├── core-prompt-regen         Pure Kotlin/JVM, new capability (added
│                            2026-09-13, requested directly by the project
│                            owner, out of band from the CAP-### roster —
│                            not a fabricated CAP-037). PromptRegenerator
│                            turns a vague/incomplete user request into a
│                            structured, optimized prompt for an external
│                            coding AI (Claude Code/Codex/GPT/Gemini/local
│                            models), via a deterministic, LLM-free
│                            pipeline: RepoContextScanner (real filesystem
│                            reads, no git subprocess) -> FailureClassifier
│                            (pattern-matches a previous AI response's
│                            refusal/underspecified shape into one of
│                            twelve named failure categories) ->
│                            IntentAnalyzer (keyword/shape heuristics,
│                            recovering a subject from conversation history
│                            when the raw input itself is trivial, e.g.
│                            "?") -> MissingInformationAnalyzer ->
│                            PromptComposer (per-target-model templates
│                            plus a shared anti-hallucination clause set).
│                            Wired into `cli` as `regenerate-prompt`.
│
├── core-tools-metasploit     (added 2026-09-28) MetasploitTool +
│                            MetasploitExecutor (mirrors RootExecutor/
│                            TermuxExecutor) — structured-input-only
│                            Metasploit module invocation, gated
│                            SENSITIVE/NETWORK behind core-security exactly
│                            like ShellTool/TermuxTool. NullMetasploitExecutor
│                            is the only always-present implementation;
│                            ShellBackedMetasploitExecutor (real, delegates
│                            to core-shell.ShellExecutor) is
│                            IMPLEMENTED — NOT RUNTIME VERIFIED (no
│                            msfconsole installation anywhere this was
│                            built). Added for the HackerAI-port
│                            security-tooling request, out of band from the
│                            CAP-### roster — see core-prompt-regen's own
│                            precedent for an out-of-band owner request.
│
├── core-tools-setoolkit      (added 2026-09-28, same request) SetTool +
│                            SetExecutor, same pattern as
│                            core-tools-metasploit. ProcessBackedSetExecutor
│                            writes a real validated config file but takes
│                            its exact setoolkit CLI invocation as an
│                            explicit caller-supplied parameter rather than
│                            asserting unverified flags — SET's automation
│                            interface varies by version/fork and was not
│                            confirmed against a real installation.
│                            NullSetExecutor is the only always-present
│                            implementation.
│
├── core-hackerai             (added 2026-09-28) Kotlin ports of HackerAI
│                            ETC's (Victorious93/hackeraiETC) TypeScript
│                            subagent-orchestration logic — part of the
│                            DroidCommand AI companion-app fleet (see
│                            Section 8). HackerAiTool is a stub pending the
│                            HackerAI companion-APK AIDL binding.
│
├── core-pentest-swarm        (added 2026-09-28) JVM bridge to the
│                            Pentest-Swarm-AI (Victorious93/Pentest-Swarm-AI,
│                            forked from Armur-Ai/Pentest-Swarm-AI) Go
│                            server's REST API — part of the companion-app
│                            fleet (Section 8). SwarmTool requires that
│                            project's companion APK installed and its Go
│                            server reachable on port 18080.
│
└── core-mcp                  McpToolServer — exposes core-agent's
                             ToolRegistry over the real, official Kotlin MCP
                             SDK (io.modelcontextprotocol:kotlin-sdk-server),
                             closing ROADMAP-123/DP-001. Introducing this
                             module is why every module's Kotlin version
                             moved from 2.0.21 to 2.4.10 project-wide as of
                             2026-09-09 — the SDK's published metadata isn't
                             readable by 2.0.21, and Gradle resolves one
                             Kotlin plugin version for the whole build, not
                             one per module (see the addendum in
                             docs/AUDIT_2026-09-05.md for the full story).
│
└── core-integration-tests    Test-only module, no src/main: holds the
                             cross-module integration tests that need two
                             sibling modules together (core-shell,
                             core-root) which neither depends on the other.
                             core-security (the module that actually owns
                             DefaultExecutionRouter) was deliberately not
                             made to test-depend on either, to avoid its
                             test classpath growing to know about every
                             future concrete ExecutionTarget-providing
                             module (Termux, Docker, WireGuard, Proxmox,
                             VNC/X11, SSH, ...) as each one ships.
```

`core-agent`, `core-llm`, `core-llm-anthropic`, `core-llm-openai`,
`core-security`, `core-config`, `core-remote`, `core-build`,
`core-build-local`, `core-build-remote`, `core-tools-android`, `core-shell`,
`core-apk-lifecycle`, and `core-root` are implemented so far because none
has a *compile-time* Android dependency (none of this code needs
`android.jar`): `core-llm-anthropic`'s and `core-llm-openai`'s tests hit a
real local HTTP server, never a live provider endpoint or a real
credential, `core-build-local` compiles real Java source with the JDK's
own `javac` rather than the Android Gradle Plugin, `core-build-remote`
archives a real source directory into a real ZIP and sends it to a real
local HTTP server rather than any real build service (none exists for it
to call), `core-security`'s
root/permission checks are injected functions rather than real device
queries, `core-config`'s `EnvConfigSource` wraps `System.getenv` behind an
injectable function so its tests never read or depend on real process
environment, `core-remote`'s network tests talk only to a real HTTP server
bound to loopback (127.0.0.1) that the test itself starts and stops,
`core-build`'s workspace/pipeline tests run against real `java.nio.file`
temporary directories with a real (mock, not fabricated) executor (see
`docs/CORE_BUILD.md`, including two real bugs its own tests caught before
they shipped), `core-tools-android`'s `DeviceController` is only
implemented by `NullDeviceController`, which fails every method
explicitly rather than fabricating a successful tap, swipe, or UI-tree
read, `core-shell` is the one exception to the "nothing real" pattern:
spawning a subprocess doesn't need Android, so `ProcessBuilderShellExecutor`
is a real, working, fail-closed-by-default shell executor, tested against
real subprocesses (`echo`, `sleep`, `pwd`, `env`, ...) rather than mocked,
and `core-apk-lifecycle` follows `core-tools-android`'s pattern again:
`ApkLifecyclePipeline` is real orchestration logic (consuming an
already-completed `core-build.BuildResult`); `NullApkLifecycleExecutor`
fails every install/launch/log/test call explicitly rather than
fabricating a successful deployment, and `AdbApkLifecycleExecutor`
(2026-09-17) is a real `adb`-shell-backed executor in the same
PC-drives-a-tethered-phone topology as `core-tools-android`'s
`AdbDeviceController`/`core-root`'s `AdbRootExecutor` — real command
sequences (`adb install`, `resolve-activity`+`am start`,
`pidof`+`logcat`, `pm list instrumentation`+`am instrument -w -r`),
proven against a real scripted `adb` subprocess, not yet against a real
device, and
`core-root` closes a loop left open since Phase 6/7: `core-security`'s
`rootEnabled`/`rootAvailable` gate has existed for several increments but
was never exercised end to end against a real `Tool` until `RootTool`
existed to test it with — `NullRootExecutor` truthfully reports root as
unavailable and fails every command explicitly, and
`PolicyEnforcingRootExecutor` adds its own fail-closed executable
allow-list beneath that session-level gate. Every other module is
scaffolding-only or not yet created — see Section 6.

## 3. Two-mode architecture

```
                    DROIDCOMMAND AI
                         │
              ┌──────────┴──────────┐
              │                     │
          PILOT MODE            FORGE MODE
              │                     │
       core-agent.Tool         core-agent.ObjectiveEngine, driven by
       Executor (direct,       a core-agent.Planner — core-llm.LlmPlanner
       single-step)            is the only implementation so far, and it
              │                talks to LlmProvider (no concrete provider
              │                implemented — PARTIAL, Section 6)
              │                     │
              └──────────┬──────────┘
                         │
              core-agent.ToolRegistry
                         │
              core-tools-android (Tool wrappers implemented; only
              NullDeviceController exists — see Section 6) / core-shell
              (implemented and real) / core-root (Tool + gate wiring
              implemented; only NullRootExecutor exists)
```

Both modes route through the same `ToolRegistry` and `ToolRunner` (the plain
`ToolExecutor` by default, or `core-security.SecureToolExecutor` when a
caller needs policy/approval/grant/audit gating — see `ToolRunner`'s
ARCHITECTURE.md row) so a tool is written once and works in either mode. Pilot Mode invokes a single tool per
user instruction; Forge Mode wraps repeated tool invocations in an objective
loop (UNDERSTAND → PLAN → SELECT TOOLS → EXECUTE → OBSERVE → VALIDATE →
DIAGNOSE → FIX → REBUILD → RETEST → ITERATE → COMPLETE). The active mode must
be surfaced in the UI at all times (UI itself: PLANNED, Phase 15).

`DroidCommandSession` (`core-agent`) is the mode coordinator: it exposes
`mode: AgentMode` (`PILOT`/`FORGE`), `runPilotInstruction(...)`, and
`runForgeObjective(...)`, and it is the single place a mode switch is
rejected while a task is active. A switch attempted mid-task throws
`IllegalModeSwitch` rather than silently queuing or corrupting state, and
this is tested for real concurrent-looking behavior, not just documented
intent: a test drives an active Pilot task whose cancellation callback
itself attempts `switchMode(FORGE)` mid-execution and asserts it is
rejected, then asserts the same switch succeeds once the task has actually
finished. The lock guarding this is held only for the mode/active-flag
check, never across the task's own execution, so a switch attempt from a
genuinely different thread fails fast instead of blocking on a long-running
tool or objective loop.

## 4. Agent state machine (implemented in `core-agent`)

`AgentState` is a sealed hierarchy: `Idle`, `Planning`, `AwaitingApproval`,
`ExecutingTool`, `Observing`, `Recovering`, `Paused`, `Completed`, `Cancelled`,
`Failed`. Transitions are validated — an illegal transition (e.g.
`Completed → ExecutingTool`) throws rather than silently succeeding, which is
the mechanism that prevents an agent from being resumed after it has already
terminated. Retry is bounded by an explicit `RetryPolicy(maxAttempts, backoff)`
passed into the executor; there is no unbounded loop anywhere in this module.

**Pause / resume / cancel (added 2026-11-08).** `AgentState.Paused` is a
non-terminal, resumable state that captures the exact state it was paused from
in `Paused.resumeState`. `AgentStateMachine.pause()` moves a running task into
it (rejecting a terminal or already-paused task); `resume()` restores the
captured state (rejecting a machine that isn't paused). Cancel needs no new
API: `Paused` is non-terminal, so `transition(Cancelled(...))` out of it is
already legal — a paused task stays cancellable. This fills Phase 4's
"pause, resume, and cancel controls" / `PAUSED` task state at the state-machine
layer. `ObjectiveEngine.run` now consumes it: it takes an `isPaused: () -> Boolean`
callback alongside the existing `isCancelled`, checked at each iteration boundary
(never mid-tool). When paused it moves the machine to `Paused`, waits on an
injectable `awaitResume` (default a 50 ms poll) until `isPaused` clears, then
`resume()`s the exact pre-pause state and continues; a cancel observed during the
wait transitions straight to `Cancelled` without resuming. So a long Forge run
suspends and resumes at clean planning points. `PauseController` (added
2026-11-08) is the real wait/notify pause source for this hook: `pause()`/
`resume()`/`isPaused()` plus an `awaitResume()` that blocks on a `Condition`
(woken immediately by `resume()`'s `signalAll`) with a bounded per-call wait
(default 1 s) so a cancel-while-paused is still observed rather than deadlocking
— a caller passes `controller::isPaused` and `{ controller.awaitResume() }` to
`run`. A Pilot-loop pause equivalent (the direct `ToolExecutor` path has no
per-iteration loop) remains the obvious extension.

## 4b. Objective engine and LLM abstraction (implemented, partial)

`ConversationContext` (`core-agent`) is an append-only, ordered message
history with an optional system prompt. `Planner` (`core-agent`) is the
contract an objective loop consults for its next step —
`InvokeTool`/`Complete`/`Abort` — and `ObjectiveEngine` (`core-agent`) drives
the Forge loop against it: each iteration re-enters `Planning`, asks the
planner, and either runs a tool through its `ToolRunner` or terminates. Agent
safety is enforced by `maxIterations` (default 25, validated `>= 1`): a
planner that never returns `Complete` or `Abort` cannot loop forever — the
engine gives up and transitions to `Failed` once the bound is hit. This is
verified directly, not just claimed: `ObjectiveEngineTest`'s
"never exceeds maxIterations" case runs a planner that always requests a
tool and asserts the tool was invoked exactly `maxIterations` times, no more.
An optional `reservedFinalizationIterations` (default `0`) reserves the last
N of those iterations to append a `Role.SYSTEM` "step-budget notice" nudge
before each `planner.decide()` call in that window, asking the planner to
wrap up with `Complete` rather than invoke another tool — the loop never
synthesizes `Complete` itself; a planner that ignores the nudge through the
true last iteration still ends in `Failed` exactly as before.

`core-llm` defines the provider-independent side: `LlmRequest`/`LlmResponse`/
`LlmError`, and `LlmProvider`, an interface with no implementation yet.
`LlmConfig.authToken` is a function (`() -> String?`), not a stored string,
so no code path in this module can hold or serialize a credential.
`LlmPlanner` implements `core-agent.Planner` against an `LlmProvider`: a
tool-call response becomes `InvokeTool`, plain text becomes `Complete`
(the model considers the objective satisfied), and a provider error becomes
`Abort` rather than an uncaught exception. Because no real provider exists,
every test — including the end-to-end `ObjectiveEngineIntegrationTest`,
which drives `ObjectiveEngine` + `LlmPlanner` + a real registered `Tool`
through one full tool-call-then-complete cycle — runs against a scripted
fake `LlmProvider`. That proves the wiring, not a live model; see Section 6.

## 5. Build strategy decision

[Likely — recommendation, not yet validated against real build workloads]
Hybrid: Pilot Mode's device-control tools run on-device (Accessibility, shell,
root are inherently on-device). Forge Mode's compilation step should target a
remote build server rather than running Gradle/AGP on-device — Android has no
supported, reliable on-device Android Gradle Plugin toolchain, and this
sandbox's own environment confirms the pattern: Gradle 8.14.3 and JDK 21 are
available, but there is no Android SDK, adb, or emulator installed, and none
of the standard Android device paths exist. A phone would be worse-equipped
than this sandbox, not better. `core-remote` is the client-side half of that
architecture; the server half is out of scope for this repository.

## 5b. Security policy (implemented, device-agnostic)

`SecurityPolicy` (`core-security`) is the configuration: `rootEnabled`,
`rootAvailable` (a function — a real on-device root check when core-root
exists, a fixture in tests), `grantedPermissions`, and `autoApprove` (which
`SecurityLevel`s bypass interactive confirmation; only `NORMAL` by default).
`SecurityPolicyEnforcer.authorize(spec: ToolSpec)` returns `Allow`,
`RequireApproval(reason)`, `AutoApproved(risk, reason)`, or `Deny(reason)`
— root and permission checks are evaluated first and are hard denials,
never downgraded to a mere prompt: a `ROOT` tool with a missing permission
is denied outright, not asked-and-approved-around. An optional
`SecurityPolicy.autoApprovalPolicy` may waive only the confirmation step:
default is declared `READ_ONLY` with no hard gate; `YoloMode` (`yoloMode =
true`, off by default) also waives shell/Termux/root/grant-gated/fleet
confirmations. Kali/pentest authorization (the exact phrase `I confirm
these targets are authorized` and per-step ACTIVE/EXPLOIT approvals) is
never waived and is routed straight to `ApprovalPrompt`.

`SecureToolExecutor` wraps `ToolExecutor` with that check: a `Deny` returns
a `ToolResult.Failure` without the underlying `Tool.execute` ever being
called — verified directly by a test that asserts a policy-denied tool's
invocation counter stays at zero. A `RequireApproval` transitions the
shared `AgentStateMachine` to the previously-unused `AgentState.
AwaitingApproval` and blocks on an injected `ApprovalPrompt` — this is the
first code that gives `AwaitingApproval` real behavior; it existed in the
state machine's sealed hierarchy since Phase 3 but nothing produced it
until now.

This closes the device-agnostic slice of Phase 7's "ROOT TEST MATRIX":
root unavailable, root available (then approved), user denies
authorization, and permission failure are all unit-tested. Command
failure/timeout/cancellation/invalid-command are unchanged from
`ToolExecutorTest` — `SecureToolExecutor` delegates to the same
`ToolExecutor` once a decision is `Allow` or an approval is granted, so it
inherits those guarantees rather than re-implementing them. What remains
un-testable here is real root detection and real permission grants on an
actual Android device — that is `core-root`/`core-tools-android`'s job,
not this module's, and both remain PLANNED (Section 6).

## 5c. Configuration loading (implemented, device-agnostic)

`core-config` is the seam between raw configuration (environment variables,
or any other `ConfigSource`) and the typed config objects `core-llm` and
`core-security` already define. `ConfigReader` gives typed access
(`require`/`optional`/`optionalInt`/`optionalDouble`/`optionalBoolean`)
over any `ConfigSource`; a missing required key throws
`MissingConfigException` rather than producing a half-built config object
that fails confusingly later.

`LlmConfigLoader.load(source)` builds an `LlmConfig`: `provider` and
`model` are required, `endpoint`/`temperature`/`maxOutputTokens` are
optional, and `authToken` is a lambda that reads `DROIDCOMMAND_LLM_API_KEY`
from the source fresh on every call — the loader itself never captures the
key into a field. This is verified directly, not just designed that way in
prose: a test changes the underlying source's value between two calls to
the returned config's `authToken()` and asserts each call sees the current
value, proving nothing was cached at load time.

`SecurityPolicyLoader.load(source, rootAvailable)` builds a
`SecurityPolicy` from comma-separated permission and auto-approve-level
lists, defaulting to root disabled, no granted permissions, and only
`SecurityLevel.NORMAL` auto-approved — the same conservative defaults
`SecurityPolicy` itself uses. `rootAvailable` is deliberately never sourced
from configuration (root availability is a device fact, not a setting);
the loader only threads through whatever function the caller supplies.

`EnvConfigSource` wraps `System.getenv` behind an injectable function
(defaulting to `System::getenv`), so production code gets real environment
variables while every test in this module supplies a fake — no test here
reads or depends on this sandbox's actual process environment.

## 5d. Remote client (implemented — the first module with a real, working implementation)

Every module up to this one has been an interface plus fakes: `LlmProvider`
has no concrete implementation, `SecurityPolicy`'s root/permission checks
are injected functions, `core-config`'s sources are env-var/map-backed.
`core-remote` is different — `JdkHttpTransport` is a real HTTP client
(`java.net.http.HttpClient`, part of the JDK, no external dependency), and
it is tested against a real server: `JdkHttpTransportTest` starts an actual
`com.sun.net.httpserver.HttpServer` bound to `127.0.0.1` on an
OS-assigned port, sends a real request over a real socket, and asserts on
the real response — headers included. A second test opens a raw
`ServerSocket` that accepts the TCP connection but never writes a
response, to prove the transport's own request timeout actually fires
rather than hanging.

This caught a real bug before it shipped: the first version compared
response header names case-sensitively, but HTTP header names are
case-insensitive by spec and `java.net.http.HttpHeaders.map()` does not
guarantee a server's exact casing survives into that map. The round-trip
test against the real server failed with the header coming back `null`
under the original casing — not a hypothetical, an actual assertion
failure in this session — and the fix (a case-insensitive
`TreeMap`) is what ships now.

`RemoteEndpoint` only ever resolves a caller-supplied relative path
against its own configured `baseUrl` — there is no code path by which a
caller can aim a request at a different host, so "server identity"
protection here is structural rather than a runtime allow-list check.
`RemoteClient` reuses `core-agent`'s `RetryPolicy` rather than
reimplementing bounded retry, retries a 5xx status or an I/O
error/timeout, and never retries a 4xx (the request itself was wrong;
retrying would just repeat the failure). `RemoteClientIntegrationTest`
proves the retry path for real too: a local server returns 503 twice then
200, and `RemoteClient` + the real `JdkHttpTransport` recover without any
test double standing in for the network layer.

`JdkHttpTransport` also accepts an optional `MutualTlsConfig`: constructed
with a `KeyStore`/password to present a client certificate, an optional
`KeyStore` to validate the server against a private CA (or both), it
replaces the platform's default `SSLContext` for that transport instance.
This models the common real-world mTLS shape — both sides of a private
service (a build or LLM server) presenting certificates issued by the
same private CA rather than a public one — deliberately, not as an
artificial test-only setup. `MutualTlsIntegrationTest` proves this against
a real TLS handshake: a real private CA and a real server/client
certificate chain, all generated with the JDK's own `keytool`, and a real
`com.sun.net.httpserver.HttpsServer` requiring client authentication. A
client certificate signed by the trusted CA lets the handshake complete
for real; presenting no client certificate at all against a server that
requires one fails the handshake for real; and a client with no configured
trust store correctly rejects the server's private-CA-signed certificate
via ordinary platform CA trust, proving mTLS support composes with the
existing default rather than silently replacing it everywhere.

Consumers built on top of `RemoteClient` since: `core-llm-anthropic`
(see 5e) and `core-build-remote.RemoteBuildExecutor`, a real build-server
client. Certificate pinning (trusting a peer by a specific public-key hash
rather than by presenting a client certificate or the ordinary CA chain)
is also implemented, in `CertificatePinner.kt` — see the status table's
"core-remote: certificate pinning" row.

## 5e. core-llm-anthropic (implemented — the first real LlmProvider)

`core-llm`'s `LlmProvider` interface existed with no implementation since
its own module was built; `AnthropicLlmProvider` closes that the same way
`core-shell`'s `ProcessBuilderShellExecutor` closed the "real vs. Null"
question for subprocess execution — spawning HTTP requests, like spawning
subprocesses, is a plain JVM capability, so a fake here would have been
dishonest where a real implementation was achievable.

It encodes `LlmRequest` into Anthropic's actual Messages API JSON shape
(`kotlinx.serialization`, not hand-rolled string concatenation, to avoid a
class of injection/escaping bugs a bespoke JSON builder invites) and
decodes the actual response shape back into `LlmResponse`. Two mapping
gaps are real, not oversights, and are documented in code and here rather
than silently smoothed over: `ToolSpec` carries no parameter schema
anywhere in this repository yet, so every tool is advertised to the model
with a permissive `{"type":"object"}` schema instead of a fabricated one;
and `Message` carries no `tool_use_id`, so a `TOOL`-role message is mapped
to a plain `user` message rather than Anthropic's native `tool_result`
block, which would need an id this repository does not track. A future
increment that adds a parameter schema to `ToolSpec` or a `toolUseId` to
`Message` would let this provider drop both simplifications without any
redesign — the mapping functions are isolated on purpose.

Authentication sends the API key as an `x-api-key` header, read fresh from
`LlmConfig.authToken()` on every `complete()` call and never cached —
`RemoteClient`'s built-in bearer-token auth header is not used here, since
Anthropic's real API does not accept `Authorization: Bearer`. A missing key
fails closed with `LlmError.Authentication` before any network call is
attempted, proven by a test that asserts zero bytes reach the request
handler when the key is absent.

`AnthropicLlmProviderIntegrationTest` runs the full round trip against a
real local `HttpServer` speaking Anthropic's actual JSON shape: a text
response, a `tool_use` response (including a nested-object input value
flattened to compact JSON text rather than dropped), a 401 mapping to
`LlmError.Authentication`, a 529 "overloaded" response mapping to
`LlmError.ModelUnavailable`, a malformed body mapping to
`LlmError.InvalidResponse` instead of throwing, and the `SYSTEM`/`TOOL`
role-folding behavior described above. What remains PLANNED: this has
never been run against `api.anthropic.com` itself, since this environment
has no LLM credentials — the JSON shape is modeled from Anthropic's
published API, not verified against a live response.

## 5f. core-llm-openai (implemented — a second real LlmProvider)

`OpenAiLlmProvider` mirrors `core-llm-anthropic.AnthropicLlmProvider`
structurally — same `RemoteClient`/`HttpTransport` foundation, same
`kotlinx.serialization` DTOs, same two documented mapping simplifications
(an open `{"type":"object"}` tool schema, and a `TOOL`-role `Message`
mapped to `user`) — but it speaks the OpenAI Chat Completions API shape
instead: `POST /v1/chat/completions`, a `messages` array carrying the
system prompt as a `system`-role message rather than a separate top-level
field, and `tool_calls` whose `function.arguments` is a JSON object
serialized as a *string*, which this provider parses and then flattens the
same way `AnthropicLlmProvider` flattens `tool_use.input`.

This shape matters beyond OpenAI itself: most self-hosted
"OpenAI-compatible" model servers (Ollama, vLLM, LM Studio, llama.cpp's
server, and others) implement exactly this endpoint shape, so
`config.endpoint` pointing at `http://localhost:...` rather than
`DEFAULT_BASE_URL` is the expected, common case for this provider — not an
edge case the way a self-hosted Anthropic-shaped server would be.

One deliberate difference from `AnthropicLlmProvider`'s auth handling:
this provider *does* use `RemoteClient`'s built-in `Authorization: Bearer`
header, since OpenAI's real API (and every OpenAI-compatible server this
was modeled against) genuinely accepts it — unlike Anthropic's `x-api-key`
requirement. And a missing API key is not rejected up front here, unlike
`AnthropicLlmProvider`'s fail-closed check: many self-hosted
OpenAI-compatible servers accept requests with no key at all, so refusing
to send one would misrepresent what this shape actually requires rather
than protect anything.

`OpenAiLlmProviderIntegrationTest` proves the same category of round trip
as `AnthropicLlmProviderIntegrationTest` against a real local `HttpServer`
speaking this shape: a text response, a `tool_calls` response (including a
nested-object argument value flattened to compact JSON text), a 401
mapping to `LlmError.Authentication`, repeated 503s mapping to
`LlmError.ModelUnavailable` after retries are exhausted, a malformed body
mapping to `LlmError.InvalidResponse` instead of throwing, a request with
no API key succeeding rather than being blocked, and the `TOOL`-role
mapping. What remains PLANNED: this has never been run against a real
OpenAI account or a real self-hosted server — the JSON shape is modeled
from OpenAI's published API, not verified against a live response.

## 5g. core-build-local (implemented — the first real BuildExecutor)

`core-build.BuildExecutor` existed with only `MockBuildExecutor` — an
explicitly non-real stand-in — since `core-build` was first built.
`LocalProcessBuildExecutor` closes that for `ProjectType.JVM`/`NATIVE`/
`GENERIC`, the same "a plain JVM/OS capability deserves a real
implementation" reasoning already applied to `core-shell`'s subprocess
executor and both LLM providers. `ProjectType.ANDROID` is refused outright
with `BuildError.ExecutorUnavailable` — that needs the Android Gradle
Plugin and Android SDK, which neither this executor nor this environment
provides, and the refusal happens before any process is spawned.

It never invents a build command from `ProjectType`: the actual command
comes entirely from `BuildRequest.metadata` (`command.executable`,
optionally `command.args`), and any artifact paths to collect afterward
come from `metadata["artifact.paths"]` — this executor does not scan the
workspace guessing at "likely" outputs, since that would be fabricating
structure the caller never declared. The actual process spawn is
delegated to `core-shell`'s `ShellExecutor` rather than reimplementing
`ProcessBuilder` handling — a command outside `ShellSecurityPolicy`'s
fail-closed allow-list never runs, exactly as it wouldn't for
`core-shell`'s own tool.

A produced artifact is validated for real before being reported: resolved
against `BuildContext.sourceDir`, checked for containment inside the
workspace root (failing as `BuildError.ArtifactInvalid` if a declared path
tries to escape it), checked to actually exist (`BuildError.ArtifactNotFound`
if the build didn't produce it), and given a real SHA-256 checksum and
file size — no fabricated metadata. One known imprecision, documented in
code: `BuildContext` carries no pipeline-level `buildId` (only
`BuildPipeline` generates one, after the executor returns), so
`Artifact.buildId` here is the workspace id instead — the closest
correlated id available, not a stand-in for the real build id that ends
up in `BuildResult.Success`.

`LocalProcessBuildExecutorTest` proves all of this against a real `javac`
invocation — not a scripted fake — compiling real Java source into a real
`.class` file with a real, verifiable checksum, a real non-zero exit code
surfacing as `BuildError.BuildFailed` with real stderr, and the containment/
existence checks above triggering for real.
`LocalProcessBuildExecutorPipelineIntegrationTest` goes one level up,
running that same real `javac` build all the way through
`core-build.BuildPipeline` — real workspace creation, real source import,
this executor, and the pipeline's own artifact-containment validation —
proving the two modules actually compose, not just that each works in
isolation. What remains PLANNED: `AndroidGradleBuildExecutor` (needs the
Android SDK/AGP); this executor has never built an actual Android APK,
since `ProjectType.ANDROID` is exactly what it refuses to attempt.
`RemoteBuildExecutor`, `core-build`'s other documented future
implementation, is now real too — see 5h.

## 5h. core-build-remote (implemented — a second real BuildExecutor)

`core-build.BuildExecutor`'s own doc comment named `RemoteBuildExecutor` as
a future implementation since the interface was first written:
"delegates to a build server over `core-remote`'s `RemoteClient`." That
future arrived the same way `core-build-local` did — sending an HTTP
request is a plain JVM/OS capability, so a fake here would have been
dishonest where a real implementation was reachable.

Unlike `core-llm-anthropic`/`core-llm-openai`, there is no published vendor
API for "a build server" to conform to — that's this repository's own
architectural placeholder (Section 5), not a real external service. So
`RemoteBuildExecutor` speaks a protocol this repository defines and owns
(`RemoteBuildRequest`/`RemoteBuildResponse` in `RemoteBuildProtocol.kt`):
a single synchronous `POST /builds` carrying the workspace's source
directory archived into a ZIP and base64-encoded in the JSON body, and a
response reporting `SUCCESS`/`FAILURE`, output, and any produced artifacts
(each as a bare file name plus base64 content). This is deliberately
simpler than a real CI/build-server API (no build-id polling, no
asynchronous job queue) — an honest reflection of what is actually
implemented, not a claim of interoperability with anything real.

Unlike `LocalProcessBuildExecutor`, this executor never refuses
`ProjectType.ANDROID` outright: the whole point of delegating to a remote
build server is that *it*, not this sandbox, is expected to carry the
Android Gradle Plugin and Android SDK. What this executor cannot prove is
that such a server exists — it has only ever been run against a real local
test server this repository starts and stops itself, never a real build
service, since none is reachable from this environment.

A returned artifact's bytes are decoded and written to disk inside the
workspace (`<workspace>/remote-artifacts/<fileName>`) and given a locally
recomputed SHA-256 checksum — the server's own claims about its output are
never trusted blindly, matching `LocalProcessBuildExecutor`'s "no
fabricated metadata" rule. A `fileName` is external input (it arrived over
the network), so one containing a path separator or a `..` segment is
rejected outright as `BuildError.ArtifactInvalid` rather than sanitized —
the same zip-slip-style defense already applied to declared artifact paths
in `core-build-local`. An artifact exceeding
`BuildSecurityPolicy.maxArtifactBytes` is rejected rather than written.
Server-reported failures map their `errorCode` string to the matching
`BuildError` variant (falling back to `BuildError.RemoteBuildError`, which
`core-build`'s error taxonomy already reserved for this), and a malformed
or non-JSON response body maps to `BuildError.RemoteBuildError` instead of
throwing. There is no in-flight cancellation once a request has been sent
— `HttpTransport` exposes no such hook — so `isCancelled` is only checked
before sending.

`RemoteBuildExecutorIntegrationTest` proves all of this against a real
local `HttpServer`: a real source directory zipped and sent, decoded and
verified server-side inside the test's own request handler; a real
artifact written to disk with a verified checksum; a path-traversal
`fileName` rejected; an oversized artifact rejected; a server-reported
`BUILD_FAILED` mapped correctly; a real HTTP 500 mapped to
`BuildError.RemoteBuildError`; a malformed response body handled without
throwing; and a pre-set `isCancelled` short-circuiting before any request
reaches the server. What remains PLANNED: this has never been run against
a real build service, since none exists in this environment to call, and
there is still no asynchronous/polling variant of the protocol.

## 6. Component status (Section 3 naming — "Never fabricate features")

| Component | Status | Evidence |
|---|---|---|
| core-agent: AgentState | IMPLEMENTED | `core-agent/src/main/kotlin/.../AgentState.kt`, compiles, unit-tested |
| core-agent: AgentStateMachine thread safety | IMPLEMENTED | Added 2026-09-10 — `state` is now `@Volatile` and `transition()`'s check-then-set is `synchronized`, closing the concurrency gap the MacroScheduler row below previously flagged as a documented limitation. A read of `state` from a different thread than the one calling `transition` (e.g. a status display polling while work runs on another thread, or `MacroScheduler` firing on its own background thread) is now guaranteed to see the latest value rather than a stale or torn one, and two concurrent `transition` calls can never both pass the terminal-state check before either writes — proven directly by two new tests: one submits a transition on an executor thread and asserts the new state is visible after `.get()` on the test thread, the other races 16 threads to transition to a terminal state simultaneously and asserts exactly one succeeds. This does **not** make it correct for two unrelated logical tasks (a live Pilot instruction and a scheduled macro) to share one `AgentStateMachine` instance — their transitions would still interleave into one meaningless sequence even though no individual read/write is corrupted — so `MacroScheduler`'s recommendation to use a dedicated instance per independent task still stands. |
| core-agent: Tool interface | IMPLEMENTED | `Tool.kt`, compiles, unit-tested |
| core-agent: ToolRegistry | IMPLEMENTED | `ToolRegistry.kt`, compiles, unit-tested |
| core-agent: ToolExecutor + bounded retry | IMPLEMENTED | `ToolExecutor.kt`, compiles, unit-tested. As of 2026-09-12, implements the new `ToolRunner` interface (see its own row below); `run`'s override signature gained a trailing `grantId: String?` parameter it accepts and ignores, purely to satisfy that interface — every existing call site is unaffected since it's optional and trailing |
| core-agent: ConversationContext | IMPLEMENTED | `Conversation.kt`, compiles, unit-tested |
| core-agent: ConversationContext token budgeting (ROADMAP-057) | IMPLEMENTED | Added 2026-09-09 — optional `maxTokens` constructor param (default `null` = unbounded, so every existing caller is unaffected); `estimateTokens` is an honest ~4-chars/token heuristic (core-agent has no LLM dependency to ask for a real count), documented as such rather than passed off as exact. An append that pushes the estimate over budget evicts the oldest messages first, never the system prompt and never the message just appended |
| core-agent: Planner contract | IMPLEMENTED | `Planner.kt` (interface only — see LlmPlanner for the one implementation) |
| core-agent: ToolRunner (shared executor contract) | IMPLEMENTED | Added 2026-09-12 — `ToolRunner.kt`: the minimal `run(toolName, input, retryPolicy, isCancelled, mode, initiator, grantId): ToolResult` interface both `ToolExecutor` and `core-security.SecureToolExecutor` implement, letting `DroidCommandSession`/`ObjectiveEngine` hold either behind one field (`executor: ToolRunner`) without knowing which. This closes the gap the `cli` module's 2026-09-12 entry named: those two classes previously hard-typed `executor: ToolExecutor`, so a caller could never substitute the policy/approval/grant/audit-gated `SecureToolExecutor` in — meaning `SENSITIVE`/`ROOT` tools could never be safely registered against a real `DroidCommandSession`. **A real latent bug found and fixed in the same slice:** `SecureToolExecutor.run` already delegated its actual invocation to a real `ToolExecutor.run(...)`, but only forwarded 4 of its 6 parameters, silently omitting `mode`/`initiator` — since `ToolExecutor`'s own `allowedModes` check is skipped whenever `mode == null` (its default), `SecureToolExecutor` never enforced `ToolSpec.allowedModes` at all. Fixed by (a) forwarding `mode`/`initiator` through to the delegate call, and (b) adding an earlier, explicit `mode`-not-allowed check (new `AuditEventType.MODE_DENIED`) ahead of any approval prompt/grant check/audit record — a tool not offered in the requested mode is now denied outright, the same "hard deny before any side effect" ordering the existing `requiredInitiator` check already used. `SecureToolExecutor.initiator` is now nullable (`Initiator? = null`, matching the interface); a `null` value is treated as `Initiator.AI` internally, preserving every existing test's default behavior. Not built in this slice, named rather than silently skipped: `cli/Main.kt` still doesn't depend on `core-security` or construct a `SecureToolExecutor`, and no `SENSITIVE`/`ROOT` tool is registered in the CLI yet — both remain the next follow-up. Unit-tested: 4 new `SecureToolExecutorTest` cases (mode-denied-without-prompting, mode-allowed, null-mode-unaffected, `MODE_DENIED` log assertion) plus a new `DroidCommandSessionSecureToolExecutorIntegrationTest` (4 cases) proving a real `DroidCommandSession` driven entirely by a real `SecureToolExecutor` through both Pilot and Forge mode, including the mode-check fix |
| core-agent: ObjectiveEngine (bounded Forge loop) | IMPLEMENTED | `ObjectiveEngine.kt`, compiles, unit-tested incl. the maxIterations bound. As of 2026-09-05, a planner naming an unregistered/wrong-mode tool no longer fails the objective outright — it's told what's actually available and replans, still bounded by maxIterations. As of 2026-09-12, `executor` is typed as `ToolRunner`, not the concrete `ToolExecutor` — see that row for why. As of 2026-09-26, an optional `reservedFinalizationIterations` (default `0`, every existing caller unaffected) reserves the last N iterations of `maxIterations` to append a `Role.SYSTEM` "step-budget notice" nudge before each `planner.decide()` call in that window, asking the planner to wrap up with `Complete` and a best-effort summary rather than invoke another tool — a prompting-only nudge, never a structural override; the engine never synthesizes its own `Completed` on the planner's behalf, so a planner that ignores the nudge through the true last iteration still ends in `Failed` exactly as before |
| core-agent/core-security: structured logging (ROADMAP-014) | IMPLEMENTED | Added 2026-09-09 — `Logger.kt` (`Logger` interface, `NoOpLogger` default, `ConsoleLogger` real implementation); `ObjectiveEngine` gained an optional `logger` constructor param (default `NoOpLogger`, so every existing caller is unaffected) logging `objective_started`/`objective_completed`/`objective_aborted`/`objective_cancelled`/`objective_exhausted_iterations`/`tool_result`/`unknown_tool` events. `ToolExecutor` — the executor Pilot Mode invokes directly, as well as the one `ObjectiveEngine` drives for Forge Mode — gained the same optional `logger` param, logging `tool_result`/`tool_mode_rejected`/`tool_initiator_rejected`/`tool_cancelled`. `core-security`'s `SecureToolExecutor` also gained an optional `logger` param, logging `secure_tool_denied`/`secure_tool_result` — deliberately distinct from its own `auditLog` (a fail-closed security record) rather than merged into it, since losing a log line is not a reason to deny a call the way an unrecordable audit event is |
| core-agent: ToolSpec.allowedModes (mode genuinely scopes tool availability) | IMPLEMENTED | Added 2026-09-05 — `ToolExecutor`/`ObjectiveEngine` enforce it; default (both modes) leaves existing tools unaffected |
| core-agent: DroidCommandSession (Pilot/Forge mode switching) | IMPLEMENTED | `DroidCommandSession.kt`, unit-tested incl. a rejected mode switch attempted mid-task. As of 2026-09-12, `executor` is typed as `ToolRunner`, not the concrete `ToolExecutor` — see that row for why. As of 2026-09-26, `runForgeObjective` takes an optional `reservedFinalizationIterations` (default `0`), threaded straight through to the `ObjectiveEngine` it constructs — see that row for the mechanism |
| core-agent: ToolResult evaluation model (success/partial/failure/unexpected) | IMPLEMENTED | Added 2026-09-09 (ROADMAP-022/069) — `Tool.kt` gained `ToolResult.Partial`/`ToolResult.Unexpected` alongside the existing `Success`/`Failure`; `ToolExecutor` retries only a `Failure` (a `Partial`/`Unexpected` result is returned immediately — retrying it isn't guaranteed to help, so that judgment is left to the planner), and `ObjectiveEngine.describe` reports each distinctly (`PARTIAL: ...`/`UNEXPECTED: ...`) into the conversation context the planner sees on its next turn |
| core-agent: MacroExecutor (linear, non-replanning playback for saved routines/automation, ROADMAP-127) | IMPLEMENTED (interface + engine) | Added 2026-09-09 — `MacroExecutor.kt`: `Macro` (name + ordered `MacroStep(toolName, input)` list), `MacroOutcome` (`Completed`/`StoppedOnFailure`/`Cancelled`), and `MacroExecutor.run()`, which dispatches each step through the same `ToolExecutor` Pilot Mode and `ObjectiveEngine` already use — same mode/initiator scoping, same retry handling — rather than a second dispatch implementation. This is OD-002's pattern: an intentionally linear executor with no `Planner` involved, so a step's `ToolResult.Failure` stops the sequence immediately instead of replanning (`Partial`/`Unexpected` do not stop it, since they're real results the tool stands behind, not blank failures). An unknown tool name in a step is reported as an ordinary `MacroOutcome.StoppedOnFailure` rather than throwing `UnknownToolException`, so a caller has one outcome shape to handle. Unit-tested incl. ordering, stop-on-failure, Partial/Unexpected pass-through, cancellation, mode/initiator scoping, and logging. |
| core-agent: MacroStore (persistent macro storage, ROADMAP-126/127) | IMPLEMENTED | Added 2026-09-09 — `MacroStore.kt` (`InMemoryMacroStore`, real but non-persistent, matching `core-security`'s `InMemoryGrantStore`/`InMemoryAuditLog` pattern) and `JsonFileMacroStore.kt`, this codebase's first genuinely persistent (survives-a-process-restart) store: one JSON file per macro under a directory, using `kotlinx.serialization` (core-agent's first dependency — added deliberately rather than hand-rolling JSON, matching the same library's use in `core-llm-anthropic`/`core-llm-openai`) with private wire DTOs kept separate from the public `Macro`/`MacroStep` domain types. A macro name is validated against a strict `[A-Za-z0-9_-]+` allow-list, then the resolved file path is re-checked to stay inside the store's directory (the same normalize-then-`startsWith` fail-closed pattern `core-build.WorkspacePathValidator` uses) before any read/write/delete — a name can never escape the directory. Unit-tested incl. round-tripping through a fresh store instance over the same directory (proving real cross-instance persistence, not just in-process caching) and rejecting `../`-shaped and absolute-path-shaped names. This is a first, narrow slice of ROADMAP-126's broader persistent-memory gap (macro storage specifically, not conversation/knowledge-graph memory) — the rest of ROADMAP-126 remains MISSING. |
| core-agent: ConversationStore (persistent conversation storage, ROADMAP-126) | IMPLEMENTED | Added 2026-09-10 — `ConversationStore.kt` (`InMemoryConversationStore`) and `JsonFileConversationStore.kt`, extending the exact `MacroStore`/`JsonFileMacroStore` pattern (interface, non-persistent in-memory implementation, real file-backed implementation with the same id-allow-list + normalize-then-`startsWith` path-escape defense) to `ConversationContext` instead of `Macro`. The one real difference from `MacroStore`: `ConversationContext` is itself mutable (`append`), unlike the immutable `Macro`/`MacroStep`, so both `save` and `load` return an independent snapshot rather than a live reference — `InMemoryConversationStore` does this explicitly (copies every message into a fresh `ConversationContext`), `JsonFileConversationStore` gets it for free from serialization. Unit-tested incl. that mutating the original context after `save`, or mutating a context returned by `load`, never changes the store's own copy — the aliasing bug this design was written specifically to avoid. This is a second narrow slice of ROADMAP-126 (one conversation's message history) — a knowledge-graph/long-term memory layer across conversations remains MISSING. |
| core-agent: KnowledgeStore (long-term/structured memory, ROADMAP-126, first slice) | IMPLEMENTED (interface + storage + literal retrieval; extraction/indexing/access-control/UI deferred) | Added 2026-09-10 — `KnowledgeStore.kt` (`KnowledgeEntry`, `InMemoryKnowledgeStore`) and `JsonFileKnowledgeStore.kt`, extending the same `MacroStore`/`ConversationStore` pattern to a new, previously-unbuilt memory layer: `docs/REQUIREMENTS_PROMPT.md` §11 names "long-term memory: structured knowledge and historical information" as distinct from conversation memory, and nothing existed for it before this. `KnowledgeEntry` is immutable (unlike `ConversationContext`), so — like `Macro` — neither `save` nor `load` needs the snapshot discipline `ConversationStore` requires. Retrieval is real but deliberately literal, never semantic: `findByTag` (exact, case-sensitive) and `search` (case-insensitive substring against `content` only) — the interface's own doc comment says explicitly that no embedding/LLM call exists on this path, and that both are honest O(n) scans, not backed by any index. `KnowledgeContext.kt`'s `formatKnowledgeContext()` turns query results into one block of text a caller can append to a `ConversationContext`, but is deliberately *not* auto-wired into `ObjectiveEngine`/`DroidCommandSession` — deciding when to retrieve and what to query is an LLM-shaped policy decision belonging to `core-llm`, which `core-agent` has no dependency on. Unit-tested incl. cross-instance persistence, path-escape rejection, tag case-sensitivity, and a negative test proving `search` does not match on meaning. Explicitly out of scope for this slice (see `docs/AUDIT_2026-09-05.md`'s addendum for the full per-criterion table against §11's 9-point audit checklist): automatic extraction of entries from conversations, a real index, access-control/security-policy gating, encryption at rest, UI, and any expiry/pruning lifecycle. |
| core-llm: LlmKnowledgeExtractor (automatic extraction into KnowledgeStore, ROADMAP-126, second slice) | IMPLEMENTED (interface + provider adapter; never exercised against a live provider) | Added 2026-09-10 — `LlmKnowledgeExtractor.kt`, closing the "automatic extraction" gap the `KnowledgeStore` row explicitly deferred. Mirrors `LlmPlanner`'s exact adapter role: bridges `core-agent.KnowledgeStore` (real storage, no LLM dependency) to an `LlmProvider` call, turning a `ConversationContext`'s messages into `KnowledgeEntry` candidates via a system prompt asking the model for a JSON array of `{content, tags}` objects. Returns a typed `KnowledgeExtractionResult` (`Success`/`Malformed`/`ProviderFailed`) rather than throwing, the same pattern `LlmPlanner` uses for `LlmResponse.Error` -> `PlannerDecision.Abort`; a provider hallucinating a tool call despite none being offered is `Malformed`, not a crash. Entry ids come from an injectable generator (default: `UUID.randomUUID()`, whose string form already satisfies `JsonFileKnowledgeStore.ID_PATTERN`) — the model is never trusted to invent a valid, unique id. Deliberately does not call `KnowledgeStore.save` itself and is not auto-invoked from `ObjectiveEngine`/`DroidCommandSession` — same restraint as `formatKnowledgeContext`, since deciding when to extract and whether/how to persist is a caller policy decision. Unit-tested against a scripted `LlmProvider` (matching `LlmPlannerTest`'s convention, not a real HTTP server — that boundary lives one layer down in `core-llm-anthropic`/`core-llm-openai`): valid/empty JSON arrays, malformed text, a provider error, an unexpected tool call, a custom id generator, and that the request carries the conversation's messages with no tools offered. Like `AnthropicLlmProvider`/`OpenAiLlmProvider`, the extraction prompt has never been exercised against a real provider — this environment has no LLM credentials. |
| core-llm: KnowledgeExtractionService (extractor + store wiring, ROADMAP-126, third slice) | IMPLEMENTED | Added 2026-09-10 — `KnowledgeExtractionService.kt`, closing the "wiring `LlmKnowledgeExtractor` + `KnowledgeStore.save` together" gap the prior row's own entry named as the next candidate. `extractAndSave(context, source)` calls `LlmKnowledgeExtractor.extract` and, on `Success`, saves every returned entry via `KnowledgeStore.save`; a `Malformed`/`ProviderFailed` result saves nothing and logs a `WARN` via an optional `Logger` (default `NoOpLogger`) instead of throwing. This is still the "caller policy" wiring named in every prior entry, not automatic end-to-end extraction: a caller still decides *when* to call `extractAndSave` (every turn? end of conversation? on a timer?) — this class only removes the boilerplate of dispatching on `KnowledgeExtractionResult` once that decision is made. Deliberately lives in `core-llm` (which already depends on `core-agent` for `ConversationContext`/`KnowledgeStore`) rather than `core-agent`, preserving `core-agent`'s zero dependency on `core-llm`; not invoked from `ObjectiveEngine`/`DroidCommandSession`. Unit-tested (`KnowledgeExtractionServiceTest`, scripted `LlmProvider` + real `InMemoryKnowledgeStore`): a successful extraction saves every entry with the given source, an empty extraction saves nothing, malformed text and a provider failure both save nothing and log exactly one `WARN` event with the failure detail in its fields, and omitting the logger entirely doesn't throw. |
| core-agent: Task/TaskGraph (domain model + validation, ROADMAP-064/-067) | IMPLEMENTED (first slice) | Added 2026-09-10 — `TaskGraph.kt`: `Task(id, description, dependencies, verificationCriteria)`, and `TaskGraph.from(tasks): TaskGraphResult` (`Valid(graph)`/`Invalid(errors)`), the only way to obtain a `TaskGraph` instance (no public constructor, so an invalid graph can never exist as a value). `from` fails closed and collects *every* structural error in one pass — an empty task list (`EmptyTaskGraph`), repeated ids (`DuplicateTaskId`), and any dependency naming a task that doesn't exist (`UnknownDependency`) are all reported together rather than one at a time; if none of those apply, one DFS pass (white/gray/black) both derives `executionOrder` (a deterministic, dependencies-before-dependents topological order — DFS post-order emission, no reversal needed, since a task's `dependencies` are its prerequisites) and detects cycles (`CyclicDependency`, carrying the actual cycle path; a self-dependency comes out as a length-2 `["a","a"]` path with no special-cased check needed). No LLM dependency — this is pure `core-agent` domain logic; see `core-llm.ObjectiveAnalyzer` below for what actually produces a `Task` list from a real objective. Unit-tested (`TaskGraphTest`): single task, linear chain, a diamond (deterministic ordering when two tasks share one dependency), duplicate ids, unknown dependencies, a self-dependency, a longer 3-node cycle with its real path, duplicate-id and unknown-dependency errors reported together, an empty list, `executionOrder` stability across repeated calls, and `task(id)` lookup. |
| core-agent: TaskGraphExecutor (dependency-ordered execution, ROADMAP-067) | IMPLEMENTED (first slice — sequential, stop-on-first-failure) | Added 2026-09-10 — `TaskGraphExecutor.kt`: `TaskRunner` (a `fun interface` executing one `Task` to an `ObjectiveOutcome`, almost always backed by a real `ObjectiveEngine`), and `TaskGraphExecutor.run(graph, runTask, isCancelled)` -> `TaskGraphOutcome` (`Completed`/`StoppedOnFailure(failedTask, failedOutcome, skippedTasks)`/`Cancelled`), running every task in `TaskGraph.executionOrder`. **First-slice scope, named rather than silently assumed:** a task ending in anything other than `AgentState.Completed`/`AgentState.Cancelled` (almost always `Failed`) stops the *entire* graph — every later task, including ones on an independent branch that didn't actually depend on the failed one, is reported in `skippedTasks` rather than run. This matches `MacroExecutor`'s already-shipped stop-on-first-failure precedent; skipping only a failed task's transitive dependents while continuing independent branches is real, more-correct behavior, deliberately deferred as a named future slice, as is parallel execution of independent tasks (this slice is strictly sequential, mirroring `KnowledgeStore`'s own literal-retrieval-first precedent). **A real constraint this class's own doc comment states explicitly:** `AgentStateMachine.transition` throws once terminal, and `ToolExecutor` itself binds to one `AgentStateMachine` at construction — so a `TaskRunner` backed by a real `ObjectiveEngine` must construct a *fresh* `AgentStateMachine` **and** a fresh `ToolExecutor` per task (only `registry`/`planner` are safe to reuse), the same "dedicated instance per independent task" rule `AgentStateMachine`'s own doc comment already states for `MacroScheduler`. Unit-tested (`TaskGraphExecutorTest`, a `ScriptedTaskRunner` fake matching `MacroExecutorTest`'s convention): full-run `Completed`, a `Failed` task stopping the graph with the correct `skippedTasks` and never invoking later tasks, a `Cancelled` outcome mapping to `TaskGraphOutcome.Cancelled` not `StoppedOnFailure`, the executor's own `isCancelled` stopping before the next task, task identity passed through unchanged, and all four logger events. |
| core-llm: ObjectiveAnalyzer (objective decomposition, ROADMAP-064) | IMPLEMENTED (interface + provider adapter; never exercised against a live provider) | Added 2026-09-10 — `ObjectiveAnalyzer.kt`, mirroring `LlmKnowledgeExtractor`'s exact adapter role: turns a high-level objective string into requirements, constraints, and a `TaskGraph` via a real `LlmProvider` call and a JSON-object system prompt (distinct from `LlmKnowledgeExtractor`'s JSON-array prompt). Returns `ObjectiveAnalysisResult` (`Success`/`InvalidTaskGraph`/`Malformed`/`ProviderFailed`) — a 4th case beyond the usual 3, since a provider returning syntactically valid JSON describing a cyclic or dangling-dependency task structure is a structurally different failure than unparseable text: `TaskGraph.from` is called on every successful parse, so an invalid graph is caught and reported as `InvalidTaskGraph`, never silently accepted as `Success`. Deliberately does not mutate the caller's `ConversationContext` the way `ObjectiveEngine.run` does — builds its own request from a snapshot of `context.messages` plus the objective as a trailing message. Unit-tested against a scripted `LlmProvider` (matching `LlmKnowledgeExtractorTest`'s convention): valid multi-task JSON with dependencies, zero tasks, a cyclic dependency, an unknown dependency id, malformed JSON, a provider error, an unexpected tool call, message/tools shape of the outgoing request, and DTO field defaulting. Like every other `core-llm-*` component, this prompt has never been exercised against a real provider — this environment has no LLM credentials. |
| core-llm: AnalyzedObjectiveRunner (ties ObjectiveAnalyzer to TaskGraphExecutor, ROADMAP-064/-067) | IMPLEMENTED | Added 2026-09-10 — `AnalyzedObjectiveRunner.kt`, the ROADMAP-064/-067 counterpart to `KnowledgeExtractionService`: `run(objective, runTask, context, isCancelled)` calls `ObjectiveAnalyzer.analyze`, and only on `Success` runs the resulting `TaskGraph` via `TaskGraphExecutor`, wrapping both in `AnalyzedObjectiveOutcome.Executed`; any other analysis result logs one `WARN` (`objective_analysis_failed`) and returns `AnalysisFailed` **without ever invoking `runTask`**. Unlike the `KnowledgeStore` -> `LlmKnowledgeExtractor` -> `KnowledgeExtractionService` sequence (three separate sessions to close the wiring loop), this composition class shipped in the same change as `ObjectiveAnalyzer`/`TaskGraphExecutor` since the design was already fully scoped. **Deliberately not auto-wired:** this is a new, separate, caller-chosen entry point a caller picks *instead of* calling `ObjectiveEngine.run` directly with a raw objective string — it touches none of `ObjectiveEngine.kt`/`DroidCommandSession.kt`/`Planner.kt`/`MacroExecutor.kt`, so every existing `ObjectiveEngine.run` caller sees zero behavior change, and `core-agent`'s zero dependency on `core-llm` is preserved. Unit-tested (`AnalyzedObjectiveRunnerTest`): a fully successful run, each of the three analysis-failure cases reporting `AnalysisFailed` with `runTask` invoked zero times, a mid-graph task failure surfacing as `Executed(StoppedOnFailure)`, and the `WARN` log on analysis failure. End-to-end proven by `AnalyzedObjectiveIntegrationTest` — a real `ObjectiveAnalyzer`/`TaskGraph`/`TaskGraphExecutor`/`ObjectiveEngine`/`LlmPlanner`, driven only by a scripted provider, analyzing a two-task objective and running both tasks in dependency order; this is also where the fresh-`AgentStateMachine`/`ToolExecutor`-per-task requirement gets a real, not just documented, test. |
| core-agent: TaskVerifier / TaskVerification + core-llm: LlmTaskVerifier (verification-criteria evaluation, ROADMAP-064/-067 follow-on) | IMPLEMENTED (LLM path never exercised against a real provider) | Added 2026-09-26. `Task.verificationCriteria` was inert free-text until now. `TaskGraphExecutor` takes an optional `TaskVerifier`; a task that reaches `Completed` with non-empty criteria is checked before it counts as done, and `Failed`/`Inconclusive` stops the graph as `TaskGraphOutcome.StoppedOnVerificationFailure` (later tasks skipped, same as `StoppedOnFailure`). No verifier configured means the old behavior, unchanged. `LlmTaskVerifier` asks an `LlmProvider` for one JSON judgment per criterion, given the task, the planner's completion summary, and caller-supplied evidence messages; it fails closed (provider error, tool call, bad JSON, or any criterion left unaddressed is `Inconclusive`, never `Passed`). Unit-tested: `TaskGraphExecutorVerificationTest` (6) and `LlmTaskVerifierTest` (8), against a scripted provider. Not wired into `AnalyzedObjectiveRunner`/`cli` by default. |
| core-agent: ContextManager / DefaultContextManager (CAP-001, first slice) | IMPLEMENTED (generic provider model; see deviation note) | Added 2026-09-10 — `ContextManager.kt`. `docs/CAPABILITY_ROADMAP_PROMPT.md`'s P0.1 specifies a fixed-field `ContextSnapshot` (`userContext: UserContext`, `projectContext: ProjectContext`, `activePersona: Persona?`, `knowledgeGraphContext: KnowledgeGraphSnapshot`, ...) — none of those types exist anywhere in this repository (CAP-005/006/007, all MISSING per `docs/AUDIT_2026-09-05.md`). Rather than defining always-empty structs to satisfy the interface shape, this ships a generic, kind-tagged provider/contribution model instead: `ContextKind` enum names all 11 spec concepts (task/system-instructions/device/tool/execution/user/project/persona/knowledge/summary/conversation) in P0.2's own stated priority order (enum declaration order *is* the priority order, the same explicit-ordering discipline `TaskGraph.from` already documents for its own determinism), `ContextProvider` is the real extension point (`fun interface`, `provide(task): ContextContribution?`), and `DefaultContextManager.buildContext(task, tokenBudget)` aggregates every registered provider's contribution into one `ContextSnapshot` (`included`/`omitted`, `tokenBudgetUsed`/`Remaining`) — `omitted` makes the P0.1/P0.2 "provide token/context visibility where practical" requirement concrete rather than only a total. `ContextKind.TASK`/`SYSTEM_INSTRUCTIONS` are `mandatory`: always included even over budget, the same "never evict the thing that would silence the current turn" rule `ConversationContext.append` already applies to its own just-appended message. `registerProvider` is genuinely ready for all 11 kinds today; `USER`/`PROJECT`/`PERSONA`/`SUMMARY` simply have zero providers registered until CAP-005/006/007 land theirs, with zero change to this interface needed then. Built-in providers shipped in this file: `ConversationContextProvider` (formats `ConversationContext.messages`), `KnowledgeContextProvider` (wraps `formatKnowledgeContext`, taking a `query: (Task?) -> List<KnowledgeEntry>` function rather than a fixed tag — deciding what to retrieve is the same LLM-shaped policy decision `KnowledgeContext.kt`'s own doc comment already keeps out of `core-agent`), and `StaticContextProvider` (task-invariant content, e.g. system instructions). **Not built in this slice, named rather than silently skipped:** the spec's `TokenBudget` profile enum / `TokenBudgetManager` (`selectBudget` by task complexity, CAP-002) — `buildContext` takes a plain `Int` budget, a caller picks the number today; `TOOL`/`EXECUTION` provider adapters (kinds reserved, nothing real to adapt yet — `ObjectiveEngine`'s `lastObservation` already flows into `ConversationContext` as a `Role.TOOL` message, so a parallel path would be duplication, not a new capability); and wiring `ContextManager` into `ObjectiveEngine`/`DroidCommandSession` (deliberately caller-opt-in, matching `AnalyzedObjectiveRunner`/`KnowledgeExtractionService`'s own precedent). Unit-tested (`ContextManagerTest`/`ConversationContextProviderTest`/`KnowledgeContextProviderTest`): registration, priority ordering, budget truncation with `omitted` populated, mandatory-kind over-budget inclusion, multiple providers under one kind, `inspectContext()` reflecting registered counts and the last snapshot, and determinism across repeated calls. |
| core-tools-android: DeviceContextProvider (real ContextManager adapter for CAP-001's DEVICE kind) | IMPLEMENTED | Added 2026-09-10 — `DeviceContextProvider.kt`, a real `core-agent.ContextProvider` composing `DeviceController.getDeviceInfo()`/`getBatteryStatus()`/`getNetworkState()`/`getStorageInfo()` (all already-implemented, real methods) into one `ContextKind.DEVICE` contribution — the cross-module adapter pattern `core-llm.ObjectiveAnalyzer` already establishes (interface in the dependency-free module, adapter in the module with the real capability). Each of the four is independently `Success`/`Failure`; a `Failure` is rendered as `"<field>: unavailable (<reason>)"`, matching `NullDeviceController`'s explicit-failure convention — against it, every line honestly reads "unavailable", never a fabricated default, proven by `DeviceContextProviderTest`'s dedicated `NullDeviceController` case (plus an all-success and a mixed success/failure case, against the existing `ScriptedDeviceController` test fixture). |
| core-agent: TokenBudgetManager / DefaultTokenBudgetManager (CAP-002, first slice) | IMPLEMENTED (heuristic `selectBudget`; see deviation notes) | Added 2026-09-10 — `TokenBudgetManager.kt`, closing the rest of the gap `ContextManager`'s own row above left open. `TokenBudget` enum (`LIGHTWEIGHT`/`BALANCED`/`COMPREHENSIVE`/`FULL`, 1000/3000/8000/16000 tokens) is verbatim from the spec. `AllocatedContext` (the `allocateTokens` return type) is never actually defined anywhere in the roadmap prompt — only referenced — so it was designed here to mirror `ContextSnapshot` scoped to one `TokenBudget`. **`selectBudget(task)`, the real new capability, is a deliberately honest mechanical heuristic, not a classifier:** a deterministic score — `estimateTokens(task.description) + dependencies.size * 200 + verificationCriteria.size * 100` (reusing `estimateTokens`, the same ~4-chars/token approximation `ConversationContext` already documents as inexact) — mapped through constructor-injectable `ComplexityThresholds` (defaults 50/200/600) to one of the four budgets. No semantic understanding of the task; a genuinely LLM-informed classifier is named future `core-llm` work (a second `TokenBudgetManager`, mirroring `ModelRouter`'s multi-`LlmProvider` composition), not attempted here. **`allocateTokens(snapshot, budget)` reuses `allocateByPriority`** — the exact greedy/priority algorithm `DefaultContextManager.buildContext` already runs, extracted into a shared `internal` function in `ContextManager.kt` (a small, behavior-preserving refactor; the existing `ContextManagerTest` suite passed unchanged as the regression check) — to re-slice `ContextSnapshot.included` down to a smaller (or equal) budget. **A stated, honest limitation:** it can only narrow what `buildContext` already gathered — a contribution `buildContext`'s own original budget already excluded can never be recovered by allocating to a larger budget afterward, since it was never fetched into `included` to begin with; a caller wanting reallocation headroom should build once at `TokenBudget.FULL.tokens` and narrow down from there. `overflowStrategy` is always the literal `"truncate"` (one of the spec's own three named strategies) — a contribution that doesn't fit is dropped whole, never summarized (that needs an LLM call this dependency-free module correctly has none of). **A second stated deviation:** `inspectAllocation(): AllocationReport?` is nullable (the spec's signature is not) — `null` before any `allocateTokens` call, mirroring `ContextInspection.lastSnapshot`'s own honest "nothing built yet" signal rather than fabricating a placeholder report. **Not built in this slice:** `ContextManager.buildContext`'s signature is unchanged (still a plain `Int` budget, not the spec's `TokenBudget` — CAP-001's shipped signature was left alone); wiring into `ObjectiveEngine`/`DroidCommandSession` (deliberately caller-opt-in, same precedent as every prior aggregation-layer slice). Unit-tested (`TokenBudgetManagerTest`, 11 cases): budget escalation independently by description length/dependency count/verification-criteria count, determinism, custom thresholds, re-slicing a real snapshot (built via a real `DefaultContextManager` + a registered provider, not a hand-built fixture) down to a smaller budget, mandatory-contribution survival under a very small re-allocation, the "cannot recover an already-omitted contribution" limitation proven directly (not just documented), and `inspectAllocation()`'s null-before/reflects-after behavior. |
| core-agent: Scheduler / ScheduledExecutorServiceScheduler / MacroScheduler (ROADMAP-127's scheduling half) | IMPLEMENTED | Added 2026-09-09 — `Scheduler.kt` (a `Scheduler` interface plus `ScheduledExecutorServiceScheduler`, a real implementation backed by `java.util.concurrent.ScheduledExecutorService` on a daemon-threaded single-thread executor) and `MacroScheduler.kt`, which ties `MacroStore` to `MacroExecutor` via a `Scheduler`. This closes ROADMAP-127's last open half: a saved macro can now actually be made to run on a recurring cadence, not merely stored with a schedule string nothing reads — explicitly avoiding OD-008's documented anti-pattern (OpenDroid's own routine scheduler persisted a `"cron:<expr>"` string that no `WorkManager`/`AlarmManager` equivalent ever fired). The macro is re-loaded from `MacroStore` on every firing rather than captured once at schedule time, so an edit or delete takes effect on the next run without rescheduling. A firing that throws is caught inside `MacroScheduler` rather than allowed to propagate, since an uncaught exception from a `ScheduledExecutorService` task silently suppresses that schedule's every future firing — verified both by a fake-`Scheduler` unit test (deterministic, synchronous firing control) and by `ScheduledExecutorServiceSchedulerTest`, a real (not mocked) integration test proving actual background-thread firing, cancellation, and executor shutdown over real (short) wall-clock time. **Concurrency note (updated 2026-09-10 — see the AgentStateMachine row above):** `AgentStateMachine` is now safe against cross-thread visibility and race conditions in its own right, so a scheduled firing here and a live Pilot/Forge task sharing the same `ToolExecutor` can no longer corrupt or lose a transition. That is not the same as being correct to share: the two remain unrelated logical tasks whose transitions would still interleave into one meaningless sequence on a single shared instance — a `MacroScheduler` should still be given its own dedicated `ToolExecutor`/`AgentStateMachine`, separate from any actively-used session's. |
| app: automation keys, AI slash commands, approvals that show their input (S3 of `docs/APP_FEATURE_SCOPE.md`) | IMPLEMENTED — JVM-TESTED; the debug APK builds; NOT RUNTIME VERIFIED (no device or emulator) | Added 2026-10-12, audit addendum 2026-10-12f. **Automation keys** (`automation/`, `ui/automation/AutomationScreen`): a shell key runs an executable only if the owner has put it on the Allowed executables list, which starts empty. An AI key sends one prompt to a BYOK provider. Every run goes through `core-security.SecureToolExecutor`, so each run asks for approval, and the dialog shows the exact command or prompt. Both tools have an empty `allowedModes`, so the Pilot and Forge planners never see them. Runs go through `core-agent.MacroExecutor`, which now takes the `ToolRunner` interface. **Slash commands** (`core-llm-factory.AiSlashCommands`): `/claude`, `/chatgpt`, `/gemini` and `/groq` send one chat message to that provider. `/claude` reaches the Anthropic API; Claude Code itself is not reachable from the app. **Approvals** (`ComposeApprovalPrompt`): the dialog names the tool and shows each input value, for every tool, not only automation. JVM tests: `AiSlashCommandsTest` 5, `CloudPromptClientTest` 7, `MacroExecutorTest` 9, plus the app's automation and approval suites. Not verified on a device: running a shell key on Android, live provider calls, the Compose screens, and the chat routing (the ViewModels have no unit tests). |
| app (Android shell) | IMPLEMENTED (Phase 0 Compose/Hilt scaffold) — BUILD-VERIFIED; launch smoke + primary screens exercised on an API 28 x86_64 emulator (2026-10-13 / 2026-10-14). Confirm-action dialog, SET, finished Forge run, live LLM, and physical device remain UNVERIFIED. | Updated 2026-10-09t. A real Gradle module exists on disk (`app/build.gradle.kts`, manifest, Hilt DI, Compose navigation). `./gradlew :app:assembleDebug` has now succeeded twice, in two different sessions/containers (2026-10-07e, then independently 2026-10-09t), each installing its own Android SDK from scratch since neither persists across containers — see those audit addenda for the full record. 2026-10-09t also ran the full `./gradlew test --continue` with every opt-in Android module included (1838 tests, 0 failures/errors), the first time Android-module unit tests (Robolectric) have run in this repo's history. It is still **not** in `settings.gradle.kts`'s default `include(...)` list — it's opt-in via `includeAndroid=true` (see root `CLAUDE.md`), because most sessions in this JVM-only environment still have no Android SDK/AGP by default; when a session does install one, the build succeeds. Launch smoke test (2026-10-13): `MainActivityLaunchTest` reached RESUMED on an API 28 x86_64 emulator (see that audit addendum). Everything past first composition is still unexercised on a device. Updated 2026-10-11c: `:app` now passes ktlintCheck locally (CI still does not lint it). Updated 2026-10-11b: embedder download auto-retries with backoff and pauses when the link turns metered (`EmbedderDownloadSupervisor`, JVM-tested; never run on a device). Updated 2026-10-11: the embedder-download metered-data check is now `NetworkLinkChecker` (JVM-tested via a seam; the Android adapter is untested). **Distinct from `cli`:** that module remains the separate device-free entrypoint; this one is the actual Android UI. Updated 2026-10-12: the shell exposes Pilot and Forge as user-facing Mode 1 and Mode 2 (labels editable in Settings, stored in `advanced_prefs`). The top switcher and the second bottom-bar tab open a Pilot screen (`DroidCommandSession.runPilotInstruction`, one tool) or the existing Forge Plan screen. Engine enums and behavior are unchanged. The Android-free label/session classes were compiled and their unit tests run on a host JVM (12 tests); `:app` was not assembled here (no Android SDK) and nothing was run on a device. Tool backends are still the existing Null executors and the empty shell allowlist. Updated 2026-10-14: after Mode 1/2 landed, `:app:compileDebugKotlin` failed on `PilotController` (`parsed.input` is not a member of the sealed `PilotArguments` base type). That is why Emulator Smoke Test run #2 (Actions 38357634068) died at assemble and skipped the emulator. The access is now an exhaustive `when`. `.github/workflows/android-emulator.yml` now runs on `workflow_dispatch`, pushes to `main` (docs-only commits skipped), and PRs that touch `app/**` / the workflow / Gradle files. A green GitHub Actions run of that job after this fix is not claimed here. Updated 2026-10-14b: `.github/workflows/android-apk.yml` (the 4-ABI debug APK artifact `app-debug-apk`) now matches that trigger/retry shape — `workflow_dispatch`, pushes to `main` (docs-only skipped), PRs that touch the workflow / native modules / Gradle files; retries only on transient Maven 429/timeout; SDK CMake ninja on PATH. A green 4-ABI Actions artifact after this wiring is not claimed here. Updated 2026-10-14c: Chat, Tools, Notes, Memory, Settings, Logs, Pilot, Forge (empty), and Metasploit (Null-backend banner) were composed and screenshotted on an API 28 x86_64 emulator — see `docs/images/` and the README table. Notes first crashed on API 28 (`NoSuchMethodError: Stream.toList()`, Java 16); `NoteVault`/`PluginStore` now use `iterator().asSequence()`. The Confirm-action dialog, SET screen, a finished Forge run, live provider chat, and any real `Null*` backend stay UNVERIFIED. CI still gates on `MainActivityLaunchTest`; the screenshot walk is best-effort. Updated 2026-10-15a: optional `-PabiFilter=arm64-v8a` packages only arm64 native libs (skips the x86_64 llama.cpp compile; drops sherpa-onnx x86/x86_64/armeabi-v7a `.so`s via `packaging.jniLibs.excludes`). Unset is the existing 4-ABI APK. `android-apk.yml` `workflow_dispatch` input `abi` (`all` | `arm64-v8a`) uploads `app-arm64-debug-apk` when filtered. Push/PR builds still produce the 4-ABI `app-debug-apk`. Updated 2026-10-15 (review of `a77a06f`; see §14 and that day's audit addendum): the 2026-10-11c statement above that `:app` passes ktlintCheck was not true at `a77a06f` — it reported 12 violations in 7 files — because no workflow ran `:app` ktlint or its 103 unit tests (`ci.yml` builds without `-PincludeAndroid`). Fixed, and `.github/workflows/android-checks.yml` now runs `testDebugUnitTest ktlintCheck` for every Android module (not yet observed on Actions). Also changed: edge-to-edge window with insets and keyboard handled (Android 15+ forces it at targetSdk 36), the Fleet probe can see other apps on Android 11+ (`<queries>`), backup off and cleartext refused by a network security config, a failed chat send gives the typed text back, typed text survives rotation, Notes saves atomically and no longer empties an existing note or drops edits on Up, on-device chat trims old turns to the model's context window, and abandoned `import-*.part` files are deleted. Checked on a real Android SDK: 164 Android-module unit tests, ktlint, Android Lint (0 errors) and the merged manifest of the rebuilt x86_64 debug APK. Still UNVERIFIED: a physical device, arm64, and a green Actions run of the new workflow. |
| app: configurable chat toolbar, Advanced settings, two clipboards (Slice 1 of `docs/APP_FEATURE_SCOPE.md`) | IMPLEMENTED (JVM-tested) — NOT RUNTIME VERIFIED (no device or emulator) | Added 2026-10-12 — `ui/chat/ToolbarLayout.kt` (four hideable chat controls; pure parse/serialize, `ToolbarLayoutTest`); `prefs/AdvancedPrefs.kt` (toolbar set and public-clipboard size, plain SharedPreferences); `clipboard/`: `ClipboardHistory` behind a `PrivateClipStorage` seam, `VaultPrivateClipStorage` (private list as one encrypted vault secret), process-wide `ClipboardRepository`, `ClipboardViewModel`/`ClipboardScreen` reached from Tools (`ClipboardHistoryTest`, 12 tests, incl. vault encryption at rest). Public clips last only for the app process, by design. Not verified: Keystore behaviour and vault round-trip on a device, clipboard access under Android's foreground rules, on-screen layout. |
| app: Chat header stage line (Thinking / Writing / Working: tool / Waiting for you) | IMPLEMENTED (JVM-tested) — NOT RUNTIME VERIFIED (no device or emulator) | Added 2026-12-21 — `ui/chat/ChatStatusLine.kt` (pure label function + `ChatStepToolRunner`, which only reports a tool's start/end), `ChatViewModel` reads `ComposeApprovalPrompt.pending`. Plan: `docs/RIVAL_FEATURE_PLAN.md` R3 step 2. `ChatStatusLineTest`. Not verified on screen or with a live model's tool call. |
| On-device model stage labels (Loading / Reading with time left / Writing) | IMPLEMENTED (JVM-tested) — NOT RUNTIME VERIFIED (no device or emulator) | Added 2026-12-21 — `core-llm` `OnDeviceStage` + `ReadingSpeed`; `LocalLlmProvider` and `LiteRtLlmProvider` take an `onStage` callback (cancellable `stream` overload); `ChatSession.onDeviceStageListener`; Chat header via `ChatStatusLine`. Time left = estimated prompt tokens ÷ this model's reading speed measured on its previous reply (in memory). Tests: `ReadingSpeedTest`, `LocalLlmTest`, `LiteRtLlmProviderTest`, `ChatStatusLineTest`. Not verified with a real model or on a phone. |
| app: Chat request queue (send while a reply is in progress) | IMPLEMENTED (JVM-tested) — NOT RUNTIME VERIFIED (no device or emulator run of the queue) | Added 2026-12-21 — `ui/chat/ChatQueue.kt` (pure FIFO rules, max 5), `ChatViewModel` (`queued`, `queuePaused`, `enqueue`, `sendNextQueued`, `resumeQueue`, `removeQueued`, `clearQueue`), `ChatScreen` (`QueuedMessages` rows; Send stays enabled while a reply runs). A reply sends the next message; a failure or Stop pauses the queue; switching chats clears it; card replies never queue. Each queued message goes through `send` at its turn, so routing, slash commands and approvals apply then. `ChatQueueTest`. |
| app: "Not done" lines under a Chat reply (R1 step 4) | IMPLEMENTED (JVM-tested) — NOT RUNTIME VERIFIED (no device or emulator) | Added 2026-12-22 — `ChatStepToolRunner` reports how each tool of a turn ended (`ToolStepOutcome`: done, partly done, not done; a thrown tool counts as not done and is still thrown). `ChatStepOutcomes.lines` turns refused/failed/unexpected results into "Not done: <tool> (<reason>)" and partial ones into "Partly done: …", reason cut to 80 characters; successful steps get no line. `ChatLine.notDone`, shown in red under the reply in `ChatScreen`. Not persisted with saved chats. `ChatStatusLineTest`. |
| app: Activity for this chat (R3 step 3) | IMPLEMENTED (JVM-tested) — NOT RUNTIME VERIFIED (no device or emulator) | Added 2026-12-22 — Chat header shows an Activity button (Timeline icon) when the chat has an Activity row: `bot:<id>` for a helper bot, `chat:assistant:<id>` for a custom assistant with phone tools (`ChatUiState.activityActorId`). It opens `fleet/activity/chat/{actor}`: `ActivityScreen(initialActorId)` → `ActivityViewModel.showOnly`, listing only that row with its steps open and a "Show everything" button. Assistant turns are recorded through `ActivityRecordingToolRunner` with `LazyTurnRun`, which starts the run at the first tool call (plain answers are not recorded) and ends it with the turn (Replied / Failed / Stopped / Replaced). New `ActivityGroup.CHAT` ("Chat assistants"). Tests: `ActivityStateTest` (+2), `LazyTurnRunTest` (3). |
| Helper-bot tools on the faster engine (LiteRT-LM, R1 step 2) | IMPLEMENTED (JVM-tested) — NOT RUNTIME VERIFIED (no device, no real `.litertlm` model) | Added 2026-12-22 — new capability `FASTER_ENGINE_TOOLS` ("Faster engine tools", Advanced, default OFF, forced off on restore). `LiteRtLlmProvider(toolsAllowed)` + `toolSupport()`; with tools offered it appends `LocalToolProtocol.systemBlock`, sends history through `LocalToolProtocol.render`, holds text back while the reply may be a `<tool_call>`, and parses the finished reply with `LocalToolProtocol.parse` (unknown tool, cut-off or malformed call → error, nothing runs). No grammar on this engine. `ChatSession.sendLiteRt` and the routed on-device path offer tools only when `toolSupport()` says so, otherwise the reply carries the notice. `core-llm-litert` now depends on `core-llm-local`. Tests: `LiteRtToolsTest` (6), `ChatSessionLiteRtTest` (+2), `AssistantCapabilitySettingsStoreTest` (+1). |
| app: Folded thinking in Chat (R2) | IMPLEMENTED (JVM-tested) — NOT RUNTIME VERIFIED (no device) | Added 2026-12-21 — `LlmResponse.Text.reasoning` + `onReasoningDelta`; local/LiteRT `ThinkTagSplitter`; Gemini `"thought": true` kept as reasoning; `ChatLine.reasoning` persisted (JSON + Room v2). Folded Thinking row on the reply bubble when Advanced → Folded thinking is on (`FOLDED_THINKING`, default OFF; restore forces off). Raw `<think>` still stripped from the answer when the switch is off. Reasoning is secret-redacted, never spoken, never sent as history. Header status line / on-device stage labels unchanged. Anthropic/OpenAI reasoning not in this slice. |
| app: user-imported GGUF models run in chat (Slice 2 of `docs/APP_FEATURE_SCOPE.md`) | IMPLEMENTED (JVM-tested) — NOT RUNTIME VERIFIED (no device; no GGUF has run through the native backend from this app) | Added 2026-10-12 — `localmodels/`: `ImportedModel` and its codec; `LocalModelRegistry` (persisted `local-models/registry.txt`, written atomically, loads only records whose file exists); `LocalModelImporter` (one-pass copy, GGUF magic check, SHA-256 taken during the copy, duplicate detection by digest, free-space check, partial copies deleted); `LocalModelRuntime` (singleton owning the core `ModelRepository` and `LocalProviderResources`; a missing native library becomes a failed turn). Chat routes turns to `ChatSession.sendLocal` when an imported model is selected; deletion unloads first and asks for confirmation. JVM tests: `LocalModelImporterTest` (7), `LocalModelRegistryTest` (4), `ImportedModelCodecTest` (2). Not verified: native load and inference on a device, memory use of large models, the file picker with multi-GB files, the Compose flow. **Updated 2026-10-30:** SAF picker is `OpenGgufDocument` (`ACTION_OPEN_DOCUMENT`, `*/*`, persistable read). Name-before-magic reject is gone: GGUF magic is checked first so a `content://` display name like `msf:123` still imports. Optional `MANAGE_EXTERNAL_STORAGE` (off by default, explanation screen) scans Download / Download/models / Documents/models / `/sdcard/models` and can register the file in place (`importExisting` + `externalPath`). RAM-fit and missing-native-lib errors are shown. **Updated 2026-10-31:** Models is a primary tab. Current model is at the top. Empty state is "Pick a .gguf from storage" and "Browse catalog". |
| app: first-run setup and four-tab chrome | ON DISK (UI) / JVM-tested copy — emulator screenshots from PR #263 | Added 2026-10-31. `docs/UX_AUDIT.md` is the before-state. Tabs were Fleet, AI Chat, Models, Settings. **Updated 2026-10-31b:** fifth **Advanced** tab; APK download chip in the top bar. See the APK/Advanced row below. |
| app: APK download chip + Advanced tab | ON DISK (UI) / JVM-tested copy — emulator screenshots from CI when that job runs | Added 2026-10-31b. Top bar: download icon + "Get latest APK" + this install's version. Tap opens `https://github.com/Victorious93/droidcommand-AI/releases` (`ACTION_VIEW`); long-press copies the link. `/releases/latest` exists but GitHub's Latest is the older non-prerelease; CI publishes newer debug APKs as pre-releases on the list page. Fifth tab **Advanced** holds Pilot, plans, memory, extra tools, activity log, remote-control / cert pairing, Shizuku, model-runtime toggles, and developer info. External control stays OFF and now asks before turning on. Settings keeps keys, voice, help, setup replay. Password-pairing PR #262 not touched. **Updated 2026-10-31f:** Advanced Shizuku is now the built-in server/starter card (status, Start, Start on boot OFF by default, setup steps, reboot note). |
| core-tools-metasploit | IMPLEMENTED (structured-input tool + real shell-backed executor) — NOT RUNTIME VERIFIED | Added 2026-09-28 for the HackerAI-port security-tooling request (Metasploit/SET GUI integration, out of band from the `CAP-###` roster, following the `core-prompt-regen` precedent for an out-of-band owner request). `MetasploitTool` mirrors `core-shell.ShellTool`/`core-termux.TermuxTool` exactly: `SecurityLevel.SENSITIVE`/`PermissionCategory.NETWORK`, always confirmed, structured input only (`moduleType`/`modulePath`/`targetHost`/`targetPort`/`payload`/`option.*` — never a raw command string). `MetasploitCommand`'s own validation (not the tool's input parsing) enforces the injection-safety and "no blank/mass target" guarantees. `ShellBackedMetasploitExecutor` delegates the actual process spawn to `core-shell.ShellExecutor` (same reasoning as `core-build-local.LocalProcessBuildExecutor`), building a resource script from validated fields using msfconsole's standard, publicly documented `use`/`set`/`run`/`exit -y` syntax passed via `-x`. `NullMetasploitExecutor` is the only always-present implementation (fails explicitly). No `msfconsole` installation exists in any environment this was built in, so the real executor is honestly `IMPLEMENTED — NOT RUNTIME VERIFIED`. Unit-tested (22 cases): command-construction injection-safety (`;`/newline/NUL rejection in host/payload/option values, modulePath-vs-moduleType prefix enforcement), resource-script content assertions against a scripted `ShellExecutor`, and tool-level input parsing/failure paths. **Updated 2026-09-28:** `cli.buildSession` now selects `ShellBackedMetasploitExecutor` via an opt-in `DROIDCOMMAND_CLI_METASPLOIT` env var (mirroring `AdbTermuxExecutor`'s own `DROIDCOMMAND_CLI_ADB` pattern), reusing `cli`'s shared shell allowlist — see the "real Metasploit/SET executors wired into cli" audit addendum. `cli` still stays on `NullMetasploitExecutor` unless `DROIDCOMMAND_CLI_METASPLOIT` is set (desktop `ShellBackedMetasploitExecutor`). **Updated 2026-10-17:** `app.di.AppModule` now binds `TermuxMetasploitExecutor` (msfconsole `-q -r` inside VictorSuite Kali via `RUN_COMMAND_PENDING_INTENT`). On-device msfconsole round-trip is **UNVERIFIED**. SET stays `NullSetExecutor`. |
| core-tools-metasploit: `TermuxMetasploitExecutor` / `AuthorizedTarget` | IMPLEMENTED — NOT RUNTIME VERIFIED | Added 2026-10-17. Android Metasploit path runs `msfconsole -q -r` inside VictorSuite Kali through `TermuxExecutor` + `ProotDistroKaliEnvelope`. Desktop/CLI `ShellBackedMetasploitExecutor` is unchanged. `AuthorizedTarget` is the shared no-blank/no-mass/no-subnet host rule. A fake-Termux unit test is **not** a live msfconsole run. |
| core-tools-setoolkit | IMPLEMENTED (structured-input tool; executor invocation deliberately unopinionated) — NOT RUNTIME VERIFIED | Added 2026-09-28, same request as `core-tools-metasploit` above. `SetTool` mirrors that same pattern (`SecurityLevel.SENSITIVE`/`PermissionCategory.NETWORK`, always confirmed, structured input: `attackVector`/`targetHost`-or-`targetEmail`/`payload`/`option.*`). **Deliberately more conservative than its Metasploit sibling:** the Social-Engineer Toolkit's non-interactive automation interface (entrypoint name, config-file format, flags) varies across forks/versions and was not verified against a real `setoolkit` installation — `ProcessBackedSetExecutor` writes a real, validated config file to disk but takes its exact CLI invocation as an explicit, caller-supplied `invocationBuilder` parameter rather than asserting unverified flags as fact; the shipped default is labeled `[Guessing]` in its own doc comment. `NullSetExecutor` is the only always-present implementation. Unit-tested (18 cases): the same injection-safety and no-mass-target validation as Metasploit's, config-file content assertions, and a test proving a caller-supplied `invocationBuilder` overrides the unverified default. **Updated 2026-09-28:** `cli.buildSession` now selects `ProcessBackedSetExecutor` via an opt-in `DROIDCOMMAND_CLI_SETOOLKIT` env var, same pattern as Metasploit's above; `app.di.AppModule` stays on `NullSetExecutor` for the same stated reasons. **Updated 2026-11-18 (`TermuxSetExecutor`):** Android's SET path is no longer `NullSetExecutor`. `app.di.AppModule` now binds `TermuxSetExecutor`, which pipes a line sequence into `setoolkit`'s stdin inside the same VictorSuite Kali proot `TermuxMetasploitExecutor` uses (`KaliRunCommandEnvelope.setoolkitStdinSequence`, a new method alongside `msfconsoleResourceScript`) — SET has no official scripting flag, but it is a Python CLI reading `input()`, so stdin substitutes for a keyboard; that mechanical fact, not a guessed config format, is what makes this real. `SetMenuPath` gives best-effort main-menu navigation digits per `SetAttackVector`, graded `[Likely]` (long-stable across SET's publicly documented menu, several years of tutorials) not `[Certain]` — not verified against a real install. `SetCommand` gained `menuAnswers` (ordered, injection-checked) and `useMenuPath`; the `:app` Social-Engineer Toolkit screen now has a "Menu answers" editor and shows the exact stdin sequence about to be sent in its review card before every run, the same confirmation step every tool here already has. `ProcessBackedSetExecutor` (desktop/CLI, config-file guess) is unchanged and still `[Guessing]`-labeled. On-device setoolkit round-trip is **UNVERIFIED** — same honesty level as `TermuxMetasploitExecutor`. See the 2026-11-18 "Real SET backend" audit addendum. |
| core-llm: request/response/error types, LlmProvider interface | IMPLEMENTED | `LlmTypes.kt`, `LlmProvider.kt`, compiles |
| core-llm: LlmPlanner (Planner adapter) | IMPLEMENTED | `LlmPlanner.kt`, unit-tested, and exercised end-to-end with `ObjectiveEngine` in `ObjectiveEngineIntegrationTest` |
| core-llm: concrete provider (Anthropic) | IMPLEMENTED | `core-llm-anthropic.AnthropicLlmProvider`, real HTTP + real JSON, tested against a real local `HttpServer`; see Section 5e |
| core-llm: concrete provider (OpenAI / OpenAI-compatible) | IMPLEMENTED | `core-llm-openai.OpenAiLlmProvider`, real HTTP + real JSON, tested against a real local `HttpServer`; see Section 5f. No local-model-specific (non-OpenAI-shaped) provider exists yet |
| core-llm: ModelRouter (routing/fallback across providers) | IMPLEMENTED | Added 2026-09-05, `ModelRouter.kt` — itself an `LlmProvider`, so it composes with `LlmPlanner` and anything else built against the interface with no other change. Falls back to the next provider only on a transient failure (Network/Timeout/ModelUnavailable); never on Authentication/InvalidResponse/Cancelled, since retrying those against a different provider would mask a real config/bug signal. Unit-tested with scripted providers; never exercised against two real live providers together (would need credentials for both). **Updated 2026-12-26:** `complete` runs `ModelInputGuard.protect` once, then sends that copy to every provider including fallback. |
| core-llm: ModelInputGuard (always-on prompt/payload scrub) | IMPLEMENTED (pattern-based; JVM-tested only) | Added 2026-12-26 — `ModelInputGuard.kt`. Strips password assignments, API/auth tokens, labelled OTPs and financial details (`SensitiveContentClassifier.redactSecrets`) from an `LlmRequest` immediately before dispatch. Also applied by `LlmProvider.completeStreaming`, `LlmPlanner`, `ChatSession`, `CloudPromptClient`, `PolicyInference` and `SupervisedAsk`. Not a user switch. Heuristic, not a guarantee. Never run on a device. |
| core-llm: ProviderType / AiProviderInfo / RegisteredProvider / LocalFirstOrdering (CAP-003, updated 2026-09-11 as part of CAP-004 — see row below) | IMPLEMENTED | `ProviderType.kt`. Originally shipped 2026-09-11 as `ProviderLocality`/`LocatedProvider` (a two-value `LOCAL`/`REMOTE` tag); consolidated the same day into the richer, spec-literal three-value `ProviderType` (`LOCAL`/`SELF_HOSTED`/`CLOUD`) plus the full `AiProviderInfo` CAP-004 needed anyway, rather than shipping two competing provider-metadata concepts — see the CAP-004 row below and `docs/AUDIT_2026-09-05.md`'s dated addenda for the full history. `AiProviderInfo` (id/name/type/maxContextTokens/available/cost/capabilities) is entirely caller-declared — never inferred from `LlmConfig.endpoint`, since a hostname is not a reliable locality signal, and no other field here has a real, introspectable source anywhere in this codebase either. `RegisteredProvider` pairs one `AiProviderInfo` with its real `LlmProvider`. `LocalFirstOrdering.order(providers): List<LlmProvider>` is unchanged in behavior (a pure stable sort, local-first, ties broken by input order) producing exactly the list `ModelRouter`'s constructor already accepts; it now sorts by `ProviderType.ordinal`, so `SELF_HOSTED` sits between `LOCAL` and `CLOUD`. `ModelRouter`/`LlmPlanner` are both untouched — zero changes to either file since this was first shipped. Unit-tested (`LocalFirstOrderingTest`, scripted `LlmProvider` fakes matching `ModelRouterTest`'s convention, no mocking): all-local and all-cloud inputs preserve relative order, a mixed input orders local before self-hosted before cloud preserving relative order within each tier, a dedicated self-hosted-sits-between case, empty input, determinism across repeated calls, and an integration-style case feeding the ordered list into a real `ModelRouter` proving the local provider is tried first and the cloud one is used as fallback. |
| core-llm: AiProviderSelector / DefaultAiProviderSelector / ProviderPreferences (CAP-004, first slice) | IMPLEMENTED (declared-metadata selection; see deviation notes) | Added 2026-09-11 — `AiProviderSelector.kt`, closing the gap the CAP-003 addendum named: `ModelRouter` only does fixed-order fallback on transient failure, with no `AiProviderInfo`/capability-aware, multi-factor *selection* logic. **Two deliberate, stated deviations from the roadmap prompt's literal P0.4 spec:** (1) `selectProvider` is a plain synchronous `fun`, not `suspend fun` — no module in this repository declares a coroutines dependency, direct or transitive, and every sibling interface (`LlmProvider.complete`, `Planner.decide`, `ContextManager.buildContext`, `TokenBudgetManager.allocateTokens`) is already synchronous; adding a new direct `kotlinx-coroutines-core` dependency for one interface would be inconsistent with the rest of the module. (2) `selectProvider` returns `LlmProvider?`, not a separate `AiProvider?` type — `LlmProvider` already is this codebase's provider abstraction; inventing a second, parallel one would be exactly the "second, competing model manager concept" `ModelRouter`'s own doc comment already says this codebase avoids. `ProviderPreferences` (designed fresh — nothing like it existed) is honestly scoped to what's mechanically checkable against a caller-declared `AiProviderInfo` and a real `Task`: `requiredCapabilities` (subset match), `minContextTokens` (explicit, or derived from `Task` via an optional injected `TokenBudgetManager` — real CAP-002 composition, not a fabricated number), `requireLocal` (excludes `CLOUD`), and `maxCostPerMillionInputTokens` (a provider with `cost == null` cannot be verified to meet it and is excluded, never assumed to pass). **Latency and resource (memory/GPU) requirements are deliberately not implemented** — no real measurement of either exists anywhere in this repository. `DefaultAiProviderSelector.selectProvider` filters to every eligible `RegisteredProvider`, returns `preferredProviderId`'s match if eligible, otherwise the local-first-ranked eligible provider (ties broken by registration order, the same determinism `LocalFirstOrdering` already applies) — falling back to normal ranking rather than `null` when the preferred id is unknown or ineligible, treating it as a hint rather than a hard requirement. **Not built in this slice:** config-driven multi-provider construction (`core-config` stays strictly single-provider) and reading `LlmConfig.provider`'s string to auto-construct a concrete provider class (nothing anywhere pattern-matches on it). Unit-tested (`AiProviderSelectorTest`, 13 cases, scripted `LlmProvider` fakes, no mocking): sole-eligible-provider selection, no-providers-registered returns `null`, unavailable-provider exclusion, missing-capability exclusion, explicit-minimum context exclusion, `Task`-complexity-derived minimum via a real `DefaultTokenBudgetManager` excluding a too-small provider, no filtering when no `TokenBudgetManager` is injected and no explicit minimum given, `requireLocal` excluding cloud, a cost ceiling excluding both an over-priced and an unknown-cost provider, `preferredProviderId` winning when eligible, an unknown/ineligible `preferredProviderId` falling back to normal ranking, tie-breaking by registration order, and `listProviders()` returning declared info unchanged in registration order. |
| core-agent: ConversationImporter / DefaultConversationImporter / ConversationParser (CAP-006, first slice) | IMPLEMENTED (two generic formats only; see deviation notes) | Added 2026-09-11 — `ConversationImport.kt`. P0.6's own diagram (File → Format Detection → Parser → Normalization → Validation → Conversation Records → Analyzer → Storage) gives no required Kotlin types, unlike P0.1/P0.2/P0.4/P0.5. `ConversationParser` folds detection and parsing into one interface (`canParse`/`parse`) rather than two competing concepts for what's always used together; `Message` (already `core-agent`'s record shape) is reused as P0.6's "Conversation Record" rather than inventing a parallel type; "Normalization" is implicit — every parser returns the same `List<Message>` regardless of source format. **Deliberately limited to two generic, vendor-neutral formats this codebase can define, parse, and verify entirely on its own terms:** `GenericJsonConversationParser` (a `[{"role":...,"content":...}]` array — the same shape `JsonFileConversationStore`'s own `MessageDto` already round-trips) and `PlainTextTranscriptParser` (`Role: content` line-prefixed transcripts, multi-line replies grouped until the next prefix). **No vendor-specific export parser (ChatGPT/Claude.ai/etc.) is attempted** — building one from training-data memory alone, with no real sample export in this environment to verify against, would be an unverified claim this codebase's honesty convention exists to prevent; named explicit future work once a real sample file is available. **"Analyzer" is scoped to real, structural, non-semantic stats only** (`ImportedConversationSummary`: message count, per-role counts, `estimatedTokens()`) — tone/vocabulary/style analysis is CAP-005 (Persona)'s own job and needs an LLM call this dependency-free module correctly has none of, the same reasoning `TokenBudgetManager.selectBudget`'s own doc comment already applies to its complexity heuristic. `DefaultConversationImporter` tries `parsers` in registration order, validates the parsed messages (non-empty, no blank content) before ever calling `store.save`, and reuses the existing `ConversationStore`/`ConversationContext` for "Storage" unmodified — a caller supplies whichever store they already use (e.g. `JsonFileConversationStore`), matching every prior CAP slice's caller-opt-in composition rather than forcing wiring into `ObjectiveEngine`/`DroidCommandSession`. Unit-tested (`ConversationImportTest`, 16 cases across three test classes, no mocking): `GenericJsonConversationParser` valid parse/order preservation, malformed-JSON and unknown-role failures, `canParse` true/false; `PlainTextTranscriptParser` multi-turn parsing, multi-line reply grouping, case-insensitive role prefixes, no-recognizable-prefix failure; `DefaultConversationImporter` end-to-end success through a real temp-directory `JsonFileConversationStore` (re-loadable after import), `UnrecognizedFormat`/`ParseFailed`/`ValidationFailed` each proven to never touch the store, correct summary counts, and registration-order parser selection. |
| core-agent: Persona / StyleProfile / PersonaStore / InMemoryPersonaStore / PersonaContextProvider (CAP-005, first slice) | IMPLEMENTED (in-memory store only; see deviation notes) | Added 2026-09-11 — `Persona.kt` plus a `PersonaContextProvider` appended to `ContextManager.kt`. P0.5's `Persona`/`StyleProfile` are shipped close to verbatim; `VocabProfile`/`StructureProfile`/`HumorProfile` are never defined by the roadmap prompt (the same "referenced but never defined" gap `AllocatedContext`/`ProviderPreferences`/`AiProvider` already hit) and were designed as small `String`-field data classes, consistent with the spec's own `String`-typed sibling fields (`tone`/`responseStructure`) rather than inventing rigid enums the spec never asked for; `Formality`/`Verbosity` *are* real enums, since the spec treats them as distinct named types unlike its `String` fields — a real signal, not an invented one. `PersonaStore`/`InMemoryPersonaStore` mirror `KnowledgeStore`/`InMemoryKnowledgeStore` exactly (`save`/`load`/`list`/`delete`, `synchronized` map). `PersonaContextProvider` closes the gap the CAP-001 addendum named ("`PERSONA` kind exists with zero adapters shipped") — mirrors `KnowledgeContextProvider`'s exact shape (a mechanical formatter taking an `activePersona: () -> Persona?` supplier, keeping "which persona is active" policy out of `core-agent`); a disabled or absent persona contributes nothing. **Critical Isolation (the spec's own hard requirement — persona must never override security/policy) holds by construction, not an added check:** `core-security`/`core-root` depend on neither `core-llm` nor this file's new types; a persona's `contextContribution` can only ever reach an `LlmRequest.systemPrompt`-shaped value. **Follow-up (2026-09-12, continuation session): `JsonFilePersonaStore` added, closing the gap this row previously named.** Mirrors `JsonFileKnowledgeStore`/`JsonFileMacroStore`'s exact shape — one JSON file per persona under a caller-supplied directory, `Persona.id` validated against the same `[A-Za-z0-9_-]+` `ID_PATTERN`, the resolved path re-checked to stay inside the directory before any read/write/delete (`InvalidPersonaId`, mirroring `InvalidKnowledgeEntryId`). Kept deliberately decoupled from `kotlinx.serialization` the same way `JsonFileMacroStore` already is: `Persona`/`StyleProfile`/`VocabProfile`/`StructureProfile`/`HumorProfile` carry no serialization annotations of their own — a private DTO tree in `JsonFilePersonaStore.kt` converts to/from them, storing every enum (`PersonaCategory`/`Formality`/`Verbosity`) by name and re-parsing via `valueOf` on load; an unrecognized value throws `IOException` naming the persona id, the same honesty `JsonFileKnowledgeStore`'s own unparseable-timestamp handling already applies to its one JSON-hostile field. **`PersonaActivationStatus` remains not built** (unchanged from this slice — still declared for spec completeness only, no staged/background pipeline exists to report interim status for). Unit-tested (`InMemoryPersonaStoreTest`, `PersonaContextProviderTest` in `ContextManagerTest.kt`, and now `JsonFilePersonaStoreTest`, 10 cases): save/load/list/delete/overwrite round-trip; a persona surviving a freshly reopened store instance over the same directory; every `StyleProfile` field (including nested profiles and lists) round-tripping; a path-separator or absolute-path-shaped id rejected without touching the directory; a hand-corrupted enum value on disk throwing `IOException` naming the persona id. |
| core-llm: LlmPersonaExtractor / PersonaManager / DefaultPersonaManager (CAP-005, first slice) | IMPLEMENTED (declared-metadata extraction, no automated style-match judgment; see deviation notes) | Added 2026-09-11 — `LlmPersonaExtractor.kt`/`PersonaManager.kt`, the third instance of the `LlmKnowledgeExtractor`/`KnowledgeExtractionService` two-file extractor/composition-service pattern (`ObjectiveAnalyzer`/`AnalyzedObjectiveRunner` is the second). `LlmPersonaExtractor.extract` concatenates every source `ConversationContext`'s messages (in order) into one request against a JSON-object system prompt, parses a flat DTO, fail-closed maps `formality`/`verbosity` strings to their enums (an unrecognized value is `Malformed`, the same handling `GenericJsonConversationParser` already applies to an unrecognized role), and rejects blank `tone`/`responseStructure`/`contextContribution` as `Malformed` too — kept at the simpler 3-case `KnowledgeExtractionResult` shape (`Success`/`Malformed`/`ProviderFailed`) rather than `ObjectiveAnalysisResult`'s 4-case one, since no graph-validation-shaped step exists here to warrant a 4th; a 4th case, `NoSourceConversations`, exists but is producible only by `DefaultPersonaManager`, never the extractor itself. **Two deliberate, stated deviations from the roadmap prompt's literal signatures**, the same reasoning `DefaultAiProviderSelector`'s own row already documents: every method is a plain `fun`, not `suspend fun` (still zero coroutines exposure anywhere in this repository); and `createPersonaFromConversation(files: List<File>, ...)` becomes `createPersonaFromConversations(sourceConversationIds: List<String>, ...)`, resolving ids via the existing `ConversationStore` rather than taking a raw `java.io.File` — confirmed by grep to have zero precedent anywhere in `core-agent`/`core-llm`/`core-config`, composing with CAP-006's `ConversationImporter` instead of duplicating file-reading. `DefaultPersonaManager.createPersonaFromConversations` resolves only the ids that exist, calling the extractor with just those — `Persona.sourceConversations` on the result honestly reflects only what was actually analyzed, never the full originally-requested list; zero resolved ids short-circuits to `NoSourceConversations` without ever calling the extractor. `setActivePersona`/`testPersona`/`listPersonas` round out the interface; `testPersona` drives one real request per sample prompt using the persona's `contextContribution` as `LlmRequest.systemPrompt` and returns the raw responses — **it deliberately does not judge whether a response matches the persona's style**, which would need a second, separate LLM-as-judge call this slice does not attempt, the same "stays structural, not semantic-judging" restraint CAP-006's own "Analyzer" step already applies to itself. **Not built in this slice:** automated style-match scoring; a version-bump/update method beyond initial creation (`version` is always `"1"`); wiring into `ObjectiveEngine`/`DroidCommandSession` (caller-opt-in, matching every prior CAP slice). Unit-tested (`LlmPersonaExtractorTest`, 11 cases; `DefaultPersonaManagerTest`, 9 cases; scripted `LlmProvider` + real `InMemoryPersonaStore`/`InMemoryConversationStore`, no mocking): full-field mapping from valid JSON, multi-conversation request concatenation, malformed JSON, unrecognized formality/verbosity, blank required fields, provider error, unexpected tool call, custom id generator; manager-level partial/zero conversation resolution, malformed/provider-failure logging, `setActivePersona` true/false verified by re-loading from the store, `testPersona` not-found and real multi-prompt round trip, `listPersonas`. |
| core-agent: EntityType / Entity / Relationship / KnowledgeGraph / InMemoryKnowledgeGraph / JsonFileKnowledgeGraph / GraphContextProvider (CAP-007, first slice) | IMPLEMENTED | Added 2026-09-11 — `KnowledgeGraph.kt`/`JsonFileKnowledgeGraph.kt`, closing the gap the CAP-### reconciliation named for CAP-007: `KnowledgeStore` is a flat id/tag/content store with no distinct entity types and no relationships between entries — "a knowledge *store* exists; a knowledge *graph* does not." Unlike every other P0.x section, P0.7 gives no concrete Kotlin types, only a bulleted "potential entities" list and two requirement sentences (relationships + retrieval, graph-based rather than indiscriminate); this slice designs the concrete shape itself, following the exact `KnowledgeStore`/`JsonFileKnowledgeStore` interface+`InMemory*`+`JsonFile*` precedent. `EntityType` maps the roadmap's 15-item "potential entities" list 1:1 (`NOTE`/`AUTOMATION`/`DEVICE`/`COMMAND`/`LOG`/`PROJECT`/`CONCEPT`/`VARIABLE`/`PLUGIN`/`AI_CONTEXT`/`DOCUMENT`/`CONVERSATION`/`PERSONA`/`TASK`/`EXECUTION_TARGET`), no additions or omissions. `Relationship.type` is a free string, not a closed enum — the spec defines no relationship taxonomy, and `Relationship`/`Entity` mirror `KnowledgeEntry.tags`/`source` in staying free-text rather than inventing one the spec never asked for. `addRelationship` throws `UnknownEntityException` if either endpoint doesn't resolve to a saved `Entity` — a dangling edge would silently break traversal, so it's rejected at write time; `removeEntity` cascades to remove every relationship touching the removed id, in both implementations. **`traverse(startId, maxDepth, relationshipType)` is this slice's concrete answer to P0.7's "graph-based retrieval... instead of indiscriminately loading all stored information"**: direction-agnostic BFS, cycle-safe (visited-set dedup), optionally type-filtered, excluding the start id, deterministic across calls. `JsonFileKnowledgeGraph` persists each `Entity`/`Relationship` as one JSON file under independent `entities/`/`relationships/` subdirectories, reusing `JsonFileKnowledgeStore`'s exact id-allow-list + normalize-then-`startsWith` path-escape guard for both id spaces independently; `entitiesByType`/`searchEntities`/traversal all genuinely re-read from disk, same "no in-process cache" discipline `JsonFileKnowledgeStore.findByTag`/`search` already document. `GraphContextProvider` (appended to `ContextManager.kt`, formatting via a new `formatGraphContext()` in `KnowledgeContext.kt`) registers under the *same* `ContextKind.KNOWLEDGE` slot `KnowledgeContextProvider` already uses — that kind already means "Local Knowledge Graph" per the CAP-001 row's own mapping — taking a `query: (Task?) -> List<Entity>` function rather than owning retrieval policy, the same boundary `KnowledgeContextProvider`/`PersonaContextProvider` already establish. **Not built in this slice:** no new Gradle module (spec's `core-knowledge-graph` folded into `core-agent`, the same call CAP-004/005/006 already made for their own suggested modules); no semantic/embedding retrieval (`searchEntities` stays literal-substring, same honesty posture `KnowledgeStore.search` states for itself); no automatic linkage to existing `KnowledgeEntry`/`Persona`/`Task`/conversation records (a caller may reference one via `Entity.properties` at their own discretion); no UI/visualization; no wiring into `ObjectiveEngine`/`DroidCommandSession` (caller-opt-in, matching every prior CAP slice). Unit-tested (`InMemoryKnowledgeGraphTest`, 19 cases; `JsonFileKnowledgeGraphTest`, 11 cases; `GraphContextProviderTest`, 2 cases in `ContextManagerTest.kt`): entity/relationship CRUD, `UnknownEntityException` on both missing endpoints, cascading delete (both implementations, the file-backed one proven to re-read from disk not a cache), direction-agnostic `neighbors`, multi-hop `traverse` with depth limit, cycle safety, and relationship-type filtering, path-escape rejection for both entity and relationship ids, and cross-instance persistence. |
| core-llm: LlmGraphExtractor / GraphExtractionService (CAP-007, second slice) | IMPLEMENTED (interface + provider adapter; never exercised against a live provider) | Added 2026-09-11 — `LlmGraphExtractor.kt`/`GraphExtractionService.kt`, the 4th instance of the `LlmKnowledgeExtractor`/`KnowledgeExtractionService` extractor/composition-service pattern (`ObjectiveAnalyzer`/`AnalyzedObjectiveRunner` and `LlmPersonaExtractor`/`PersonaManager` are the 2nd and 3rd), giving the graph a real population path rather than shipping an empty structure nobody fills. The prompt asks for one JSON object (`{"entities": [...], "relationships": [...]}`); each entity carries a `key` the model invents purely as a **local, response-scoped** reference to link relationships to entities within that one response — never a real id, and never stored or returned — `LlmGraphExtractor.parse` resolves every `key`/`fromKey`/`toKey` to a real generated id (default `UUID.randomUUID()`, already `JsonFileKnowledgeGraph.ID_PATTERN`-safe) before returning `Entity`/`Relationship` values, the same "model never invents a real id" restraint `LlmKnowledgeExtractor`'s own doc comment states. `GraphExtractionResult` fails closed on invalid JSON, an entity `type` string outside `EntityType.entries` (the same "unrecognized enum value is Malformed" handling `LlmPersonaExtractor` already applies to `formality`/`verbosity`), and a relationship whose `fromKey`/`toKey` doesn't match any entity `key` declared in the same response. `GraphExtractionService.extractAndSave` saves every entity *before* any relationship — load-bearing ordering, since `KnowledgeGraph.addRelationship` requires both endpoints to already exist — logging `INFO`/`WARN` via an optional `Logger` (default `NoOpLogger`), the exact `KnowledgeExtractionService` shape. `source` is logged but not stored on `Entity`/`Relationship` (neither type carries a `source` field the way `KnowledgeEntry` does) — a named gap, not a silently invented field. Deliberately does not call `KnowledgeGraph.addEntity`/`addRelationship` itself (extractor stays storage-free) and is not auto-invoked from `ObjectiveEngine`/`DroidCommandSession`, same restraint as every prior extractor in this codebase. Unit-tested (`LlmGraphExtractorTest`, 10 cases; `GraphExtractionServiceTest`, 5 cases; scripted `LlmProvider`, no mocking): full entity+relationship parse with key-to-id resolution verified, empty-lists `Success`, generated-id pattern match, custom id generator, malformed JSON, unrecognized entity type, a relationship referencing an unknown key, provider error, unexpected tool call, no-tools request shape; service-level entities-before-relationships save ordering (verified against a real `InMemoryKnowledgeGraph`), empty extraction, malformed/provider-failure logging without throwing, and no-logger-given not throwing. Like every other `core-llm` extraction prompt, this has never been exercised against a real provider — this environment has no LLM credentials. |
| core-tools-android: domain model (UiNode/UiTree/Selector/Rect) + UiTreeRenderer | IMPLEMENTED | Compiles, unit-tested — pure Kotlin, no Android dependency |
| core-tools-android: DeviceController + Tool wrappers (tap/swipe/type/pressKey/launchApp/findElement/tapElement/getUiTree/listInstalledApps/takeScreenshot/getDeviceInfo) | IMPLEMENTED | Unit-tested against a scripted `DeviceController` fake, incl. invalid-input paths that never call the device. `get_device_info` (`GetDeviceInfoTool`) added 2026-09-09 — the interface method and result type existed since the original audit, but no `Tool` wrapper exposed it until now |
| core-tools-android: file operations tools (read_file/write_file/move_file/copy_file/delete_file/list_directory) | IMPLEMENTED (interface + wrapper), PLANNED (real device execution) | Added 2026-09-09 (ROADMAP-038) — `FileTools.kt`, `DeviceController` gained `readFile`/`writeFile`/`moveFile`/`copyFile`/`deleteFile`/`listDirectory`; unit-tested against a scripted `DeviceController` fake, incl. invalid-input paths that never call the device. All six are `SecurityLevel.SENSITIVE`. Only `NullDeviceController` backs them so far, same as every other device tool in this package |
| core-tools-android: system tools (get_battery_status/get_network_state/get_storage_info/get_clipboard/set_clipboard/list_notifications/send_broadcast) | IMPLEMENTED (interface + wrapper), PLANNED (real device execution) | Added 2026-09-09 (ROADMAP-037, first 5 tools); completed 2026-09-30 (notifications + broadcast, closing ROADMAP-037 fully). `SystemTools.kt` / `DeviceController` now covers all 7 system-tool types: `getBatteryStatus`/`getNetworkState`/`getStorageInfo`/`getClipboardText`/`setClipboardText` (original), plus `listNotifications` (`DeviceController.listNotifications()` → `NotificationsResult.Success/Failure`; parses `adb shell dumpsys notification` `NotificationRecord` lines into `NotificationSummary(packageName, id, tag?)` — title/text deliberately deferred as too fragile across Android versions; `SecurityLevel.SENSITIVE`, `PermissionCategory.VIEW`) and `sendBroadcast` (`DeviceController.sendBroadcast(action, packageName?, extras)` → `DeviceActionResult`; extras parsed from `"key=value,..."` input string; `SecurityLevel.SENSITIVE`, `PermissionCategory.DEVICE_CONTROL`). All 7 unit-tested against `ScriptedDeviceController` fake (17 cases in `SystemToolsTest`). `AdbDeviceController.listNotifications()` is the **first read-only notification method** with a real implementation (regex-parses `NotificationRecord` lines, 3 new test cases in `AdbDeviceControllerTest`); `sendBroadcast` deliberately returns `Failure("...not yet implemented; requires explicit owner sign-off...")` — the same safety gate as all other mutating `AdbDeviceController` methods. `NullDeviceController` and `ScriptedDeviceController` extended for both new methods. `ToolPermissionCategoryTest` updated. Total `core-tools-android` tests: 163 (up from ~152). |
| core-tools-android: communications tools (send_sms/make_call/list_contacts) | IMPLEMENTED (interface + wrapper), PLANNED (real device execution) | Added 2026-09-09 (ROADMAP-039) — `CommunicationsTools.kt`, `DeviceController` gained `sendSms`/`makeCall`/`listContacts`; unit-tested against a scripted `DeviceController` fake, incl. invalid-input paths that never call the device. All three are `SecurityLevel.SENSITIVE` — SMS/calls have a real-world side effect outside the device, and contacts are real PII, not metadata. Only `NullDeviceController` backs them so far |
| core-tools-android: productivity tools (create_calendar_event/set_alarm/set_timer/set_reminder) | IMPLEMENTED (interface + wrapper), PLANNED (real device execution) | Added 2026-09-09 (ROADMAP-040) — `ProductivityTools.kt`, `DeviceController` gained `createCalendarEvent`/`setAlarm`/`setTimer`/`setReminder`; unit-tested against a scripted `DeviceController` fake, incl. invalid-input paths that never call the device. All four are `SecurityLevel.SENSITIVE` — each schedules something that surfaces to the device owner later. Only `NullDeviceController` backs them so far |
| core-tools-android: media tools (media_play_pause/media_next/media_previous/set_volume) | IMPLEMENTED (interface + wrapper), PLANNED (real device execution) | Added 2026-09-09 (ROADMAP-041) — `MediaTools.kt`, `DeviceController` gained `mediaPlayPause`/`mediaNext`/`mediaPrevious`/`setVolume`; unit-tested against a scripted `DeviceController` fake, incl. `set_volume`'s missing/invalid/out-of-range input paths that never call the device. All four are `SecurityLevel.SENSITIVE`, consistent with every other mutating tool in this package. Only `NullDeviceController` backs them so far |
| core-tools-android: navigation tool (navigate_to) | IMPLEMENTED (interface + wrapper), PLANNED (real device execution) | Added 2026-09-09 (ROADMAP-042) — `NavigateToTool.kt`, `DeviceController` gained `launchNavigation(destination, mode)` (`NavigationMode`: DRIVING/WALKING/BICYCLING/TRANSIT, defaults to DRIVING when omitted); unit-tested against a scripted `DeviceController` fake, incl. missing-destination and unknown-mode paths that never call the device. `SecurityLevel.SENSITIVE`, matching `launch_app`. This closes the last of the six master-prompt Phase 5 device-tool categories (system/file/communications/productivity/media/navigation) — each at least started. Only `NullDeviceController` backs it so far |
| core-tools-android: core-security integration | IMPLEMENTED | `DeviceToolSecureExecutorIntegrationTest` — a denied tap never reaches the device controller |
| core-tools-android: NullDeviceController | IMPLEMENTED (explicitly non-real) | Every method fails explicitly ("no real device is connected"); never fabricates a successful tap, swipe, UI-tree read, file operation, communications action, scheduled productivity action, media control, navigation launch, notification listing, or broadcast send |
| core-tools-android: `AdbDeviceController` (real, adb-backed `DeviceController` — 12 read-only methods) | IMPLEMENTED — RUNTIME VERIFIED (5 of 12 real methods; `takeScreenshot`/`listNotifications`/`getNetworkState`/`readFile`/`listDirectory`/`listContacts`/`getClipboardText` not yet verified against a real device; 12 read-only of 29 total runtime-verified, plus 5 UI-navigation actions implemented-but-gated/unverified as of 2026-11-08; see deviation notes) | **As of 2026-11-08, the five UI-navigation actions `tap`/`swipe`/`typeText`/`pressKey`/`launchApp` are implemented behind an explicit opt-in safety gate** (`AdbDeviceController(allowUiActions = true)`): they run real `adb shell input tap/swipe/text/keyevent` and `monkey -p … -c android.intent.category.LAUNCHER 1`. The gate **defaults to false**, preserving prior behaviour exactly — with the default gate those five return `Failure("… is disabled: … safety gate is closed …")` and never invoke adb (unit-proven). `launchApp` validates the package name against `[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+` before adb is touched (rejects shell metacharacters); `typeText` encodes spaces as `%s` then single-quotes for the device shell; `pressKey` maps `DeviceKey`→numeric `KeyEvent` codes. JVM-tested only (scripted `adb` fixture recording argv; 45 `AdbDeviceControllerTest` cases, 0 failures) — **never run against a real device or emulator** (no device/SDK here); the real-device integration test was deliberately NOT extended to drive these mutating actions. The remaining 12 mutating methods stay unimplemented. See the 2026-11-08 audit addendum. **As of 2026-10-15, `getClipboardText()` is also real** — `adb shell dumpsys clipboard`, parsing the `mPrimaryClip:` line's `ClipData`/`ClipData.Item` `toString()` rendering (MIME type immediately followed by the text in angle brackets, e.g. `ClipData { text/plain<Hello> }`) rather than the earlier 2026-10-13e entry's belief that no shell-reachable path exists — that belief is now superseded; see the 2026-10-15 audit addendum for the format's provenance and honest caveats (not yet verified against a real device; a clip whose text contains a literal `>` is mis-truncated; `mPrimaryClip: null` is reported as a real empty string, not a failure). **As of 2026-10-13e, `listDirectory()` (`ls -1Ap` + best-effort `stat -L` sizes) and `listContacts()` (`content query` on `data/phones`, grouped by `contact_id`) are also real.** **As of 2026-10-13d, `readFile()` is also real** — `adb exec-out cat <path>` via the existing binary-safe `ShellExecutor.executeBinary` (the same transport `takeScreenshot` uses, for the same reason: `exec-out`'s raw byte stream over the adb data channel isn't corrupted by `execute()`'s line-oriented capture), decoding the captured bytes as UTF-8 to satisfy `FileReadResult`'s `String` contract — a genuinely binary file will come back garbled by that decode, a limitation of the result type's shape, not the transport. See that dated audit addendum for the full record. **As of 2026-10-13, `getNetworkState()` is also real** — `adb shell ip route get 1.1.1.1`, classifying the active network by the kernel's own route interface name (`wlan*`→WIFI, `eth*`→ETHERNET, else→CELLULAR as an unverified catch-all); see that dated audit addendum for the full record, including why a routing-table lookup was chosen over parsing `dumpsys connectivity`'s version-unstable text format. Added 2026-09-12/13, the first real `DeviceController` in this repository, using the same PC-drives-a-tethered-phone `adb shell` topology `core-root.AdbRootExecutor` established for root execution. `core-tools-android` gained a `core-shell` dependency to reuse `ShellExecutor`/`ProcessBuilderShellExecutor`/`ShellCommand` (mirroring `core-build-local`'s identical reuse) rather than reinventing process spawning. **Deliberate, safety-driven scope cut:** only read-only, non-mutating methods are implemented for real — `getDeviceInfo` (`adb shell getprop`×3 + `wm size`), `getBatteryStatus` (`adb shell dumpsys battery`, parsing `level:`/`* powered:` lines), `getStorageInfo` (`adb shell df /data`, parsing the `1K-blocks`/`Available` columns), `listInstalledApps` (`adb shell pm list packages -3`; `appName` mirrors `packageName` and `versionName` stays `null` — no per-package label resolution in this slice, named rather than fabricated), `getUiTree` (`adb shell uiautomator dump` to a device-side file, `cat` it back as text, best-effort `rm` cleanup, parsed with the JDK's built-in `DocumentBuilderFactory` into `UiNode`/`UiTree` — no new dependency), and, **added 2026-09-17, `takeScreenshot`** (`adb exec-out screencap -p` via the new `ShellExecutor.executeBinary`, saved to a fresh JVM temp file, real width/height read directly out of the PNG's own IHDR chunk rather than a separate `wm size` call). **Added 2026-09-30: `listNotifications`** (`adb shell dumpsys notification`, line-by-line regex parse of `NotificationRecord` lines for `pkg=`/`id=`/`tag=` fields → `NotificationsResult.Success(List<NotificationSummary>)`; title/text deliberately deferred — fragile across Android OS versions). The other 17 methods (anything that taps, types, launches an app, sends an SMS, makes a call, writes/deletes/moves/copies a file, or sends a broadcast intent) each return an explicit `Failure("<action> is not yet implemented in AdbDeviceController...")` — a **different, honest reason** from `NullDeviceController`'s "no real device is connected," since a device genuinely is connected in this topology; not built because verifying a mutating action for real means actually doing it to a real personal phone, not a decision this session made unilaterally. Unit-tested (`AdbDeviceControllerTest`, 15 cases, scripted real `adb` fixture script mirroring `AdbRootExecutorTest`'s convention, including a real uiautomator-XML fixture proving the DOM-parsing logic against nested nodes/bounds/a checkable-checked pair, and — new — a real PNG fixture generated via `javax.imageio.ImageIO`, `cat`-piped through the fixture script's own `exec-out` branch and proven to decode correctly and match its real dimensions after the round trip; plus 3 new cases for `listNotifications`: real parse of a 2-record `dumpsys notification` fixture, empty-list case, and adb-failure case) plus a dedicated case proving every one of the unimplemented methods never touches the fixture `adb` script at all. **Runtime-verified for real** via `AdbDeviceControllerRealDeviceIntegrationTest` (5 cases, `Assumptions`-gated, skips cleanly with no device — including CI): all 5 ran for real against the connected OnePlus Nord and passed (real manufacturer/model/OS version/screen size; a plausible battery level; total/free storage bytes; a real UI tree with real child nodes under the root) — this suite predates `takeScreenshot` and `listNotifications` implementations and was not extended to cover either in this entry, named as real follow-up work. |
| core-shell: ShellCommand / ShellSecurityPolicy / ShellExecutor | IMPLEMENTED | Compiles, unit-tested |
| core-shell: ProcessBuilderShellExecutor | IMPLEMENTED (real, not mocked) | Tested against real subprocesses (`echo`/`true`/`false`/`sleep`/`pwd`/`env`/`seq`/`cat`) — real timeout, real cancellation, real working-directory containment, real fail-closed executable allow-list, real output truncation. **Updated 2026-09-17:** gained `executeBinary` (declared on `ShellExecutor` itself, default `Failure` for any other implementer), a binary-safe capture path alongside the existing text-oriented `execute` — raw stdout bytes via a `ByteArrayOutputStream`-backed drain loop, no charset decode or line-boundary pass, proven against a real `cat` subprocess piping bytes that aren't valid UTF-8. Closes the "core-shell binary-safe process I/O" gap named as the prerequisite for a real `takeScreenshot` since the `AdbDeviceController` addendum below first shipped; see `docs/AUDIT_2026-09-05.md`'s same-dated addendum for the full record. |
| core-shell: ShellTool + core-security integration | IMPLEMENTED | `ShellToolSecureExecutorIntegrationTest`, using the real executor — a denied command provably never spawns a process |
| core-shell: LocalProcessExecutionTarget (CAP-011, Execution Target Abstraction, first slice) | IMPLEMENTED (see deviation notes) | Added 2026-09-12 — `LocalProcessExecutionTarget.kt`, the P1.3 "refactor the real `ProcessBuilderShellExecutor` behind an abstraction" instruction done as an additive wrapper: delegates every `execute` call to an injected `ShellExecutor` (typically `ProcessBuilderShellExecutor`) rather than changing `ShellExecutor`/`ShellTool` or any existing caller/test. The new `ExecutionTarget`/`ExecutionContext`/`PrivilegeLevel`/`ExecutionResult` types live in `core-security` (`ExecutionTarget.kt`), next to `CapabilityId`/`ExecutionTargetType`/`ExecutionRequest`/`ExecutionResponse` (CAP-008) they're the direct sibling of — `core-shell` already depended on `core-security`, so no new module dependency was needed. **Two deliberate deviations from the roadmap prompt's literal shape, both precedented elsewhere in this document:** (1) `isHealthy`/`execute` are plain synchronous `fun`, not `suspend fun` — no module in this dependency chain declares a coroutines dependency, the identical gap `ai.droidcommand.llm.AiProviderSelector`'s own doc comment already documents for `selectProvider`; (2) `ExecutionResult.timedOut` is derived by matching `ShellExecutionResult.Failure.reason` against the literal `"Command timed out"` prefix `ProcessBuilderShellExecutor` uses, since `ShellExecutionResult.Failure` carries no distinct timeout signal of its own and widening it would ripple through every existing `ShellExecutor` caller/test — an honest, fragile-but-only-available signal, not invented. `ExecutionResult.verified` is honestly always `false`: no target in this repository re-queries state after running a command to confirm the exit code reflects reality. `isHealthy()` always returns `true` — a local process has no external liveness dependency to check, unlike a future Docker/remote-host/Proxmox target. Unit-tested (`ExecutionContextTest`/`ExecutionResultTest`/`ExecutionTargetTest` in `core-security`, 5 cases; `LocalProcessExecutionTargetTest` in `core-shell`, 10 cases): field carriage for the new `core-security` types; `LOCAL_PC` type/`isHealthy() == true`/id-context-capabilities pass-through/empty-argv-fails-without-calling-the-executor/argv-splitting-and-parameter-forwarding/null-env-becomes-empty-map/`Success`-mapping/non-timeout-`Failure`-mapping/timeout-`Failure`-mapping. |
| core-root: RootCommand / RootSecurityPolicy / RootExecutor | IMPLEMENTED | Compiles, unit-tested. `RootCommand` widened 2026-09-12 to carry `workingDirectory: String?`/`environment: Map<String, String>`, mirroring `core-shell.ShellCommand` — see the `RootExecutionTarget` row below for the full record of what changed and why |
| core-root: PolicyEnforcingRootExecutor | IMPLEMENTED | Unit-tested — rejects a command outside its allow-list without reaching the delegate; fail-closed by default (empty allow-list) |
| core-root: RootTool + core-security integration | IMPLEMENTED | `RootToolSecureExecutorIntegrationTest` exercises the full root test matrix (root disabled, root unavailable, user denies, approved-and-executed, command failure) against real `SecureToolExecutor`/`SecurityPolicyEnforcer` |
| core-root: NullRootExecutor | IMPLEMENTED (explicitly non-real) | `isRootAvailable()` truthfully returns false; `execute()` fails explicitly rather than fabricating a successful elevated command |
| core-root: `AdbRootExecutor` (real rooted-device `RootProvider`, over adb) | IMPLEMENTED — RUNTIME VERIFIED | Added 2026-09-12, the day a real Android device (OnePlus Nord, Android 16/API 36, Magisk root granted) first became available over USB/`adb` to this project. Unlike `MagiskProvider` (which assumes the JVM runs *on* the rooted device, spawning `su` as a local process — the right model for an on-device agent, e.g. via Termux), `AdbRootExecutor` is for the PC-drives-a-tethered-phone topology: it runs `adb [-s serial] shell su -c '<command>'` from wherever the JVM actually runs. Reuses `core-root`'s existing internal `runProcess`/`shellQuote` helpers exactly as `MagiskProvider` does — no new module, no new dependency. Same `RootProvider` shape/method set as `MagiskProvider` (`isDeviceConnected()` in place of `isMagiskInstalled()` for the cheap presence-only layer; `getAndroidVersion()` in place of `getMagiskVersion()`; the same cached, `probeShell`-gated root-shell-probe pattern). **One deliberate improvement over `MagiskProvider`'s own honest limitation:** `RootCommand.workingDirectory`/`environment` are folded directly into the remote shell command line (`cd <dir> && VAR=value ... command`) rather than applied to the local `adb` process's own cwd/env, since the latter would silently do nothing remotely (`adb` never forwards its own local environment to the device shell) — this is more correct than `MagiskProvider`'s "outer process env, `su` decides if it survives" caveat. Requires **two** layers of `shellQuote`ing where `MagiskProvider` needs only one: `adb shell` flattens every trailing local argument into one space-joined line before the device's own shell parses it (confirmed empirically against the real connected device), so the compound remote command string must itself be quoted as a single token before being appended to the local `adb` argv, or a multi-word command would be mis-split remotely. Slots into every existing generic `RootExecutor`/`RootProvider` consumer (`RootCapabilityHealthChecker`, `RootExecutionTarget`, `PolicyEnforcingRootExecutor`) with zero changes to any of them — not wired into anything by this slice, matching every prior `RootProvider`-adjacent slice's own additive restraint. Unit-tested (`AdbRootExecutorTest`, 23 cases, mirroring `MagiskProviderTest`'s real-scripted-fixture convention): the fixture `adb` script faithfully reproduces real `adb shell`'s argument-flattening via a real `eval` on the joined line, so the double-quoting design is genuinely exercised — including a crafted argument with shell metacharacters proven neutralized through both quoting layers, `-s <serial>` threading, caching, all `RootProviderState`/`PrivilegeLevel` combinations, and `workingDirectory`/`environment` folding. **This repository's first hardware-dependent test**, `AdbRootExecutorRealDeviceIntegrationTest` (6 cases), was added alongside it — guarded by `org.junit.jupiter.api.Assumptions.assumeTrue(...)` so it skips cleanly (reported SKIPPED, never a false pass) wherever no real authorized adb device is present, CI included — and was then actually run against the real connected phone as part of this same session: all 6 cases ran for real (not skipped) and passed, running only read-only/harmless commands (`id`, `getprop`, `pwd` scoped to `/data/local/tmp`, `echo` of a literal string) — **the first genuine runtime verification of real root execution this project has ever performed**, closing the "IMPLEMENTED — NOT RUNTIME VERIFIED" caveat the `MagiskProvider` row above still honestly carries for its own (different, on-device) topology. Full `./gradlew test ktlintCheck --continue`: **BUILD SUCCESSFUL, 1008 tests / 0 failures, 0 ktlint violations** (up from 979). Not built in this slice, named rather than silently skipped: no adb-backed `core-tools-android.DeviceController` (UI automation over `adb shell input`/`uiautomator`); no adb-backed executor for `core-apk-lifecycle` (ROADMAP-087's own already-named gap); no Shizuku. |
| core-root: RootTool opt-in grant requirement (e.g. distinguishing AI-initiated `ai_root` from device-owner root) | IMPLEMENTED | Added 2026-09-05 — `RootTool(executor, grantCapability = "ai_root")`; `RootToolGrantIntegrationTest` proves a live single-use grant permits exactly one execution then is spent, and that no grant/no store denies without ever reaching the executor. Opt-in (defaults to `null`, so existing `RootTool(executor)` callers are unaffected) |
| core-root: `RootProvider` (generic root abstraction) + `NullRootProvider` | IMPLEMENTED | Added 2026-09-10 — `RootProvider` extends `RootExecutor` (adds `info`/`isAuthorized()`/`getPrivilegeLevel()`/`checkHealth()`/`getCapabilities()` on top of the existing `isRootAvailable()`/`execute()` contract, so every `RootProvider` plugs into `PolicyEnforcingRootExecutor`/`RootTool`/`SecurityPolicy.rootAvailable` with zero adapter code). `NullRootProvider` is the explicit-failure default, matching the `Null*` convention |
| core-root: `MagiskProvider` | IMPLEMENTED (real detection/execution logic; real on-device Magisk verification IMPLEMENTED — NOT RUNTIME VERIFIED, no rooted device/Magisk install in this environment) | Added 2026-09-10 — real `ProcessBuilder`-backed detection: `isMagiskInstalled()` (marker file/dir presence OR a `magisk` executable that actually starts — presence only, never treated as proof root is functional, per this addition's own governing rule), `getMagiskVersion()` (parses real `magisk -v` output), a cached (60s TTL, DP-011's already-recommended cadence) root-shell probe (`su -c "id -u"`, accepts only exact `0`) backing `isRootAvailable()`/`isAuthorized()`/`getPrivilegeLevel()`, `checkHealth(probeShell)` (defaults to a passive, non-probing check — a caller must opt in to actually spawning `su`, since that can trigger a real Magisk authorization prompt on a device), and real privileged command execution via `su -c` with every argument individually shell-quoted (`shellQuote`, proven injection-safe by `MagiskProviderTest`). Module list/inspect/enable/disable/install/remove are deliberately NOT implemented — cannot be verified without a real Magisk install, so none are stubbed. Tested against real, controlled fixtures (temp-dir marker files, real fake `su`/`magisk` shell scripts spawned as real subprocesses) — 26 new tests (`NullRootProviderTest`, `MagiskProviderTest`, `MagiskProviderSecureExecutorIntegrationTest`, the last proving the real `MagiskProvider` — not a scripted double — flows through the existing `SecureToolExecutor`/`SecurityPolicyEnforcer` gate unchanged). Built-in Terminal integration and UI are correctly not built — no UI (`app` module) exists anywhere in this repository yet; `CapabilityRegistry`/`ExecutionRouter` integration is now real, see the `RootCapabilityHealthChecker` row below (see `docs/AUDIT_2026-09-05.md`'s CAP-020 row for the remaining Terminal/UI gap) |
| core-root: `RootCapabilityHealthChecker` (CAP-009 registry integration, first real `CapabilityHealthChecker`) | IMPLEMENTED (see deviation notes) | Added 2026-09-12 — `RootCapabilityHealthChecker.kt`, wrapping any `RootProvider` (Magisk today; a future KernelSU/APatch provider without any change here, per `RootProvider`'s own "core application depends on the abstraction" design) as a real `core-security.CapabilityHealthChecker` — the first non-scripted-fake implementation of that interface, closing the gap the CAP-009 entry above named. `verify` calls `RootProvider.checkHealth(probeShell = false)` by default, matching `RootProvider.checkHealth`'s own "never silently trigger a root-authorization prompt from a routine check" rule (a caller can opt into `probeShell = true` via the constructor for a deliberate on-demand full re-verify). `RootProviderState`'s 8 values map exhaustively (no `else` branch needed) onto `CapabilityState`'s larger 11-value set — a total, lossless mapping. `riskTier` defaults to `RiskTier.DESTRUCTIVE` (real, but arbitrary — a first reasonable default, the same honesty `RiskApprovalPolicy`'s own defaults already claim for themselves) and is caller-overridable; `reverifyIntervalMs` defaults to 60 seconds, matching `MagiskProvider`'s own root-shell probe cache TTL (DP-011's recommended cadence). A `null` `RootProviderInfo.version` becomes the literal string `"unknown"` rather than a fabricated value. **Not built in this slice:** no wiring into `CapabilityRegistry.register`/any default capability set — a caller must still construct and register a `CapabilityMetadata` naming this checker itself; `core-root` does not itself depend on anything new (`CapabilityHealthChecker`/`CapabilityId`/`CapabilityMetadata`/`CapabilityState`/`RiskTier` all come from `core-security`, which `core-root` already depended on). Unit-tested (`RootCapabilityHealthCheckerTest`, 14 cases): the full 8-state mapping table; null-version fallback and real-version passthrough; `lastError` passthrough; a healthy result carrying no `lastError`; `lastVerifiedAt` set to a real, recent timestamp; description naming the provider; `riskTier` default and override; the given `providerId` used verbatim rather than the provider's own `info.providerId`; `probeShell` defaulting to `false` and being forwarded when set; `suggestedReverifyIntervalMs` default and override. Also integration-tested against a real `MagiskProvider` (`RootCapabilityHealthCheckerMagiskIntegrationTest`, 2 cases, matching `MagiskProviderSecureExecutorIntegrationTest`'s "real component, not a scripted double" discipline): no marker present → `UNAVAILABLE`; a marker present but never probed → `REQUIRES_PERMISSION` — both real `MagiskProvider` behavior against temp-dir fixtures, no `su`/`magisk` script needed for either case. |
| core-root: `RootExecutionTarget` (CAP-011, second real ExecutionTarget implementation) | IMPLEMENTED (see deviation notes) | Added 2026-09-12 — `RootExecutionTarget.kt`, the second real `core-security.ExecutionTarget` in this repository (`core-shell.LocalProcessExecutionTarget` was the first) — wraps any `RootExecutor` (typically `MagiskProvider`), giving `DefaultExecutionRouter` (CAP-012) a genuinely different second target type (`ExecutionTargetType.ANDROID`, versus `LocalProcessExecutionTarget`'s `LOCAL_PC`) and privilege level to route between, rather than only ever exercising its least-privilege selection against scripted fakes. `isHealthy()` delegates to `RootExecutor.isRootAvailable()` — genuinely checks, unlike `LocalProcessExecutionTarget`'s unconditional `true` (a local process has no external liveness dependency; root does). `timedOut` is derived the same way `LocalProcessExecutionTarget`'s already is: matching `RootExecutionResult.Failure.reason`'s literal `"Command timed out"` prefix, since `MagiskProvider.execute` reports a timeout via that same string pattern (confirmed by reading `MagiskProvider.kt` directly) and `RootExecutionResult.Failure` carries no distinct timeout field either. `verified` stays honestly `false`. **Follow-up (2026-09-12, continuation session): `RootCommand` widened to carry `workingDirectory`/`environment`, closing the limitation this row originally documented.** `RootCommand` gained `workingDirectory: String? = null` and `environment: Map<String, String> = emptyMap()`, matching `core-shell.ShellCommand`'s shape exactly. `ProcessRunner.runProcess` (internal, shared by every `MagiskProvider` probe and its real `execute`) gained matching optional parameters, applied to the `ProcessBuilder` it starts exactly like `ProcessBuilderShellExecutor` already does for `ShellCommand` — every pre-existing caller (the three detection probes) is unaffected since both new parameters default to `null`/empty. `MagiskProvider.execute` now threads `RootCommand.workingDirectory`/`environment` through to `runProcess`, applied to the outer `su` process it starts. **Honest caveat, stated rather than overclaimed:** whether a given `su` binary actually preserves the calling process's working directory/environment once it elevates to root is a property of that `su` implementation, not of this code — no implementation in this repository guarantees it, and `MagiskProviderTest`'s new cases prove only what this JVM-only environment can prove (a real subprocess, real `ProcessBuilder.directory()`/`environment()`, a real nested shell invocation — not a real rooted device's actual `su`). `RootExecutionTarget.execute` no longer refuses a non-null `workingDir`/`env`: both now flow straight into the `RootCommand` it constructs, exactly like `LocalProcessExecutionTarget` already does for `ShellCommand`. `RootTool` also gained `workingDirectory` input parsing, mirroring `core-shell.ShellTool`'s existing input shape (its own `environment` field stays constructor/`ExecutionTarget`-only, matching `ShellTool`'s identical choice not to expose `ShellCommand.environment` as flat tool input either). **Not built in this follow-up:** a cross-module integration test exercising `LocalProcessExecutionTarget` and `RootExecutionTarget` together through one `DefaultExecutionRouter` — still blocked on the same `core-shell`/`core-root` sibling-module fact this row has named since it was first written, unrelated to this widening (since resolved — see the new `core-integration-tests` module row below). Unit-tested (`RootExecutionTargetTest`, 9 cases, updated: the two former "fails outright" cases replaced by one proving `workingDir`/`env`/`timeoutMs` are all forwarded into the real `RootCommand` and one proving a `null` `env` forwards an empty map, not `null`, matching `LocalProcessExecutionTargetTest`'s identical cases; `MagiskProviderTest` gained 3 cases: a real `pwd` reflecting a supplied `workingDirectory`, a real nested shell invocation seeing an injected environment variable, and the no-argument defaults matching the JVM process's own cwd; `RootToolTest` gained 2 cases: `workingDirectory` parsed from tool input and forwarded, and defaulting to `null` when absent). |
| core-root: `RootCapabilityRegistryIntegrationTest` (CAP-009 registry ↔ RootCapabilityHealthChecker, end-to-end) | IMPLEMENTED | Added 2026-09-12 — no new production code, only a test proving `core-security.InMemoryCapabilityRegistry` and `RootCapabilityHealthChecker` genuinely work together through a real `MagiskProvider` (pointed at fixture paths that guarantee "not installed," since no real Magisk exists in this environment), not just two pieces that happen to compile against each other — matching every `*SecureExecutorIntegrationTest`'s "real component, not a scripted double" discipline. Three cases: registering a `root.shell` `CapabilityMetadata` then `reverify`-ing it through the real checker updates and persists the new state; `invalidate` followed by `CapabilityMetadata.isStale` (using the checker's own `suggestedReverifyIntervalMs`) correctly flags a previously-fresh capability as due for recheck; `listCapabilities(CapabilityFilter(riskTier = ...))` finds the registered capability by its `RiskTier`. |
| core-termux: `TermuxCommand` / `TermuxExecutionResult` / `TermuxExecutor` | IMPLEMENTED | Added 2026-09-13 — new 19th module. Mirrors `core-root.RootCommand`/`RootExecutionResult`/`RootExecutor`'s shape exactly, but as a distinct interface: Termux execution is a different capability from root, even though `AdbTermuxExecutor` (below) happens to depend on root for one implementation detail. Compiles, unit-tested. |
| core-termux: `NullTermuxExecutor` | IMPLEMENTED (explicitly non-real) | `isAvailable()` truthfully returns false; `execute()` fails explicitly rather than fabricating a successful command, matching `NullRootExecutor`'s convention |
| core-termux: `TermuxExecutionTarget` (fills `core-security.ExecutionTargetType.TERMUX`) | IMPLEMENTED | Structured identically to `core-root.RootExecutionTarget`/`core-shell.LocalProcessExecutionTarget` — a thin translation from `ExecutionTarget.execute`'s argv/workingDir/env/timeoutMs shape into `TermuxCommand`, delegating to an injected `TermuxExecutor`. `type = ExecutionTargetType.TERMUX`, a slot the enum has declared since CAP-011 with no real backing until now. `verified` stays honestly `false`, matching every other target. Unit-tested (`TermuxExecutionTargetTest`, 9 cases, mirroring `RootExecutionTargetTest`'s exact case set). |
| core-termux: `TermuxTool` + core-security integration | IMPLEMENTED | Mirrors `core-shell.ShellTool` (not `RootTool`): `SecurityLevel.SENSITIVE`/`PermissionCategory.TERMINAL`, `requiresRoot = false` — the capability this tool grants is "run a command in Termux's userland," not root, regardless of what any specific backend needs internally. `TermuxToolSecureExecutorIntegrationTest` proves a denied invocation never reaches the underlying `TermuxExecutor`, mirroring `ShellToolSecureExecutorIntegrationTest`. Registered in `cli` alongside `ShellTool`/`RootTool`/`BuildTool`, backed by `NullTermuxExecutor` there (this device-free CLI has no adb/Termux to configure a real backend against). |
| core-termux: `AdbTermuxExecutor` (real Termux backend, over adb) | IMPLEMENTED — NOT RUNTIME VERIFIED | Added 2026-09-13, surfaced by a first-time survey of `android-code-studio` (AndroidIDE) — see the "Termux ExecutionTarget" audit addendum. Dispatches Termux's publicly documented external-command API (`com.termux.RUN_COMMAND` intent, component `com.termux/com.termux.app.RunCommandService`) via `adb shell am startservice`, wrapping the requested command in a real local `ProcessBuilder` call (mirroring `AdbRootExecutor`'s local-process-invocation style) rather than copying any code from `android-code-studio`'s vendored (GPLv3) Termux app tree — only the public intent protocol is reproduced, clean-room. **Root dependency, named honestly as one backend's own tradeoff, not the abstraction's:** dispatch itself needs no root, but reading the command's real stdout/stderr/exit code back does, since Android's app-sandboxing blocks a plain non-root `adb shell` from reading another app's private data directory (Termux's home) — so `AdbTermuxExecutor` takes an injected `RootExecutor` used only for `cat`/`rm` against redirected-output marker files, composing with the one real, already-runtime-verified root topology this project has (`AdbRootExecutor`) rather than inventing a second unverified access path. Three layers of encoding are genuinely required in `dispatchRunCommand` (each named in the class's own doc comment): per-token `shellQuote`ing for the wrapped `bash -c` script; `am`'s own `--esa` comma-separated array encoding; and a second, outer `shellQuote` layer because real `adb shell` flattens all trailing local arguments into one line before the device's shell parses it — the same reason `AdbRootExecutor` double-quotes. No cancellation of an in-flight remote command (a timeout here stops *waiting*, not the remote process) — a named, real limitation, not a hidden one. **Honesty label, matching `MagiskProvider`'s own precedent before `AdbRootExecutor` verified its adjacent topology:** the exact `RUN_COMMAND` intent extras were reproduced from training knowledge, not a live lookup, and this environment has no `adb` binary at all (`which adb` failed) — real on-device verification against an actual Termux install is named as real follow-up work, not glossed over. Unit-tested (`AdbTermuxExecutorTest`, 17 cases, mirroring `AdbRootExecutorTest`'s real-scripted-`adb`-fixture convention): device/Termux/root presence checks against a real scripted `adb` subprocess; every precondition failure dispatching nothing; a full successful round trip with argv/workingDirectory/environment correctly folded into the dispatched RUN_COMMAND arguments (verified by reversing the real quoting/encoding layers, not asserting against their escaped form); poll-retry and poll-timeout behavior against a fake `RootExecutor`; best-effort cleanup not failing an otherwise-successful result. |
| core-termux: `ClientBackedTermuxExecutor` / `RunCommandContract` / `ProotDistroKaliEnvelope` (on-device PendingIntent path) | IMPLEMENTED — NOT RUNTIME VERIFIED | Added 2026-10-17. On-device VictorSuite results use `RUN_COMMAND_PENDING_INTENT` (not ADB, not root, not terminal scraping). `RunCommandRequest` forces `RUN_COMMAND_BACKGROUND=true` and `RUN_COMMAND_RUNNER=app-shell`. Kali wrap is isolated in `ProotDistroKaliEnvelope`: PATH=`proot-distro`, ARGUMENTS=`login kali --` + tool argv, or `bash -lc` for pipelines. JVM-tested against a fake `RunCommandClient`. The Android client (`app.termux.AndroidPendingIntentRunCommandClient`) has never completed a live round-trip. PC-over-adb `AdbTermuxExecutor` is unchanged. See `docs/VICTORSUITE_KALI_RUN_COMMAND.md`. |
| core-termux: `TerminalSelector` / `selectTerminalTarget` (terminal priority) | IMPLEMENTED — NOT RUNTIME VERIFIED | Added 2026-09-27 for the owner's terminal priority (Termux, then VictorSuite, then built-in). VictorSuite keeps the `com.termux` package name, so only one of the two can be installed; the selector uses whichever `com.termux` app is installed and able to run commands, else the caller's built-in target, and says why. Termux vs. VictorSuite is identified by `versionName` shape (a heuristic; signing-certificate checking is a named follow-up). `AdbTermuxExecutor` reads `versionName` via `adb shell dumpsys package`. 6 tests; no device exercised |
| core-termux: `VictorSuiteCapabilitiesProbe` / `VictorSuiteCapabilitiesTool` (`victorsuite_capabilities`) | IMPLEMENTED — NOT RUNTIME VERIFIED | Added 2026-10-19. Fills the `"plugin IPC + shared command schema (planned)"` transport `FleetCatalog.VICTORSUITE` names. One `bash -lc "<script>"` `TermuxCommand` over the existing RUN_COMMAND path (same pattern as `ProotDistroKaliEnvelope`'s `msfconsoleResourceScript`) — **no VictorSuite-side code change**, no new bundled asset, no new bound service; VictorSuite stays `FleetIntegrationClass.TERMUX_IPC`. Read-only, bounded: reports Termux prefix/home, proot-distro presence, Kali presence, Kali's nmap/msfconsole presence, and whether ZTSocketService's port (19951) is listening, via `command -v`/`proot-distro login <distro> -- which <tool>`/a `/proc/net/tcp` read. Output is `key=value` lines (no new serialization dependency). Registered in `cli.buildSession` alongside `TermuxTool`, same `NullTermuxExecutor` default. Unit-tested (`VictorSuiteCapabilitiesProbeTest`, `VictorSuiteCapabilitiesToolTest`); never run against a real VictorSuite install. See the audit addendum. |
| core-shizuku: `ShizukuState` / `ShizukuStateResolver` / `ShizukuManager` / `ShizukuCopy` | IMPLEMENTED (JVM-tested; never run against live Shizuku/Sui) | Added 2026-10-19 — CAP-018 first slice, fleet-standard four-state machine (GRANTED / DENIED / NOT_INSTALLED / NOT_RUNNING). `Shizuku.pingBinder()` equivalent is an injected `ShizukuHost` probe so JVM tests cover every state, including Sui's "binder alive, no visible manager APK" topology. Permission is requested only on an explicit UI tap, and only from DENIED. |
| core-shizuku: `PrivilegedShell` / `NullPrivilegedShell` / `PrivilegedProcessRunner` / `ShizukuTool` / `ShizukuExecutionTarget` | IMPLEMENTED (JVM-tested; UserService path NOT RUNTIME VERIFIED) | `PrivilegedShell` is the only interface the rest of the app uses. Eight tools (`run_shizuku_command`, `shizuku_read_device_state`, `shizuku_read_package_info`, `shizuku_read_crash_lines`, `shizuku_install_apk`, `shizuku_pm_grant`, `shizuku_grant_runtime_permission`, `shizuku_revoke_runtime_permission`) are `SENSITIVE` / `DEVICE_CONTROL`, names contain `shizuku` so `ActionRiskClassifier` always asks (YOLO may waive like shell/root/Termux; Kali/pentest tokens are unchanged and still never auto-approved). `ShizukuToolSecureExecutorIntegrationTest` proves a denied confirmation never reaches the shell. `verified` on the execution target stays false. Process runner never logs stdout/stderr. |
| :app `ai.droidcommand.app.shizuku`: `AndroidShizukuHost` / `BoundPrivilegedShell` / `PrivilegedUserService` / `IPrivilegedShell.aidl` / Settings+Tools status card | IMPLEMENTED — NOT RUNTIME VERIFIED | Canonical Android layout other fleet apps should copy. Deps `dev.rikka.shizuku:api`+`provider` 13.1.5 (MIT; same API for Shizuku and Sui). Manifest registers `rikka.shizuku.ShizukuProvider` per official setup, queries both manager packages, declares `moe.shizuku.manager.permission.API_V23`. UserService runs privileged argv off a worker thread; bind is lazy on the first *approved* op. Missing/not-running Shizuku never crashes — `NullPrivilegedShell` / unavailable failure, rest of the app works. Package name and signing unchanged. |
| :app built-in Shizuku fork (server + starter + Advanced Start / Start on boot) | ON DISK (UI) / JVM-tested policy — NOT RUNTIME VERIFIED on a phone | Added 2026-10-31f. Embeds official RikkaApps/Shizuku v13.6.0 APK (Apache-2.0; SHA-256 pinned; LICENSE+NOTICE in `third_party/shizuku` and app assets). Start from Advanced: Android 11+ pair code + port via the vendored Shizuku Adb client (`libadb.so`, Apache-2.0), or root `su -c libshizuku.so --apk=…`. External Shizuku/Sui still wins if that binder is already up. Start on boot toggle defaults OFF. `BOOT_COMPLETED` receiver is exported=false. Boot order: root → WRITE_SECURE_SETTINGS + Wi-Fi + saved pairing → notification with a Start tap. The one-time grant command is shown verbatim. Start never calls `requestPermission`. Destructive confirms, `externalControlEnabled` default OFF, cert gating, and the 13/4 inbound list are unchanged. Never tested on a real phone. |
| core-integration-tests: `RouterCrossModuleIntegrationTest` (`DefaultExecutionRouter` across two real, independently-built `ExecutionTarget`s) | IMPLEMENTED | Added 2026-09-12 — the 16th module, new-created, test-only (no `src/main`). Closes the "cross-module integration test putting `LocalProcessExecutionTarget` and `RootExecutionTarget` through one `DefaultExecutionRouter` together" candidate named in every addendum entry since `RootExecutionTarget` first shipped, blocked purely on the module-boundary fact that `core-shell` and `core-root` are siblings (neither depends on the other) and no existing module depended on both. **Scoped before implementing** (three options weighed: a new dedicated module; a `testImplementation` edge from `core-security` onto both; a `testImplementation` edge from one sibling onto the other) — the dedicated module was chosen because `core-security` is the module every concrete `ExecutionTarget` provider depends on, and P2–P6 plan several more of them (Termux, Docker, WireGuard, Proxmox, VNC/X11, SSH); making `core-security`'s own test classpath grow to know about each one as it ships would invert that foundational-module shape, and a `testImplementation` edge between `core-shell` and `core-root` would make the "neither depends on the other" invariant this document has repeated false, even if only in test scope. Confirmed a `testImplementation` edge does not create a Gradle cycle before choosing between options: module A's test configuration depending on module B's main configuration, while B's main depends on A's main, is a valid DAG (no edge points back into A's own test configuration). **A correction to the framing carried by every prior entry naming this candidate, found by reading `ExecutionRouter.kt` directly before writing the test:** `DefaultExecutionRouter.routeExecution` filters `availableTargets` to `it.type == request.targetType` *before* any least-privilege comparison — and `LocalProcessExecutionTarget`'s type (`LOCAL_PC`) differs from `RootExecutionTarget`'s (`ANDROID`), so a single `routeExecution` call never actually makes these two targets race for least-privilege against each other the way earlier entries' framing implied; whichever type wasn't requested is filtered out immediately. What this test proves instead, and what was genuinely untested before it: the router, given a heterogeneous list of real targets built from two modules that know nothing about each other, correctly isolates the one matching the request and ignores the other — using two genuine implementations (`ProcessBuilderShellExecutor`+`ShellSecurityPolicy` for the shell target, `MagiskProvider` against a real scripted `su` fixture for the root target) rather than `DefaultExecutionRouterTest`'s scripted `RoutableFakeTarget`. Unit-tested (`RouterCrossModuleIntegrationTest`, 3 cases): a `LOCAL_PC` request with both real targets in `availableTargets` routes to the shell target and its real `execute()` genuinely runs `echo`; an `ANDROID` request with the same list routes to the root target and its real `execute()` genuinely runs through the scripted `su`; a request for a type neither target declares (`DOCKER`) yields `NoSuitableTarget`. |
| core-build: domain model (BuildRequest, ProjectType, BuildTarget, ArtifactType, BuildError, BuildResult, BuildEvent) | IMPLEMENTED | Compiles, unit-tested; see docs/CORE_BUILD.md |
| core-build: WorkspaceManager / WorkspacePathValidator (real filesystem, path security) | IMPLEMENTED | Real java.nio.file operations, unit-tested incl. traversal/absolute-escape/symlink-adjacent cleanup containment. **Updated 2026-09-17:** `WorkspaceManager.importSource` now rejects (fails closed, `WorkspaceImportResult.Failure`, never touches the filesystem beyond the check) a `sourceDir` that nests with the workspace's own `source` destination in either direction — closes the source/workspace-root-nesting hazard named as real, general, caller-independent follow-up work by `docs/AUDIT_2026-09-05.md`'s "wiring cli's build_project" addendum (2026-09-12), which had worked around one instance of it (requiring `cli`'s own `sourceDir` input) without fixing the underlying `core-build` gap. See that addendum's 2026-09-17 follow-up entry for the full record. |
| core-build: BuildPipeline (orchestrator) | IMPLEMENTED | Unit-tested for every stage's success/failure path, cancellation, and a simulated timeout via a fake clock |
| core-build: SystemBuildEnvironmentDetector / PathExecutableDetector | IMPLEMENTED | Real detection (env vars, file existence, PATH scan — no process spawning), unit-tested against fixtures |
| core-build: DryRunPlanner | IMPLEMENTED | Unit-tested incl. "performs no filesystem mutation" |
| core-build: BuildTool + core-security integration | IMPLEMENTED | `BuildToolSecureExecutorIntegrationTest` — a denied build never creates a workspace, verified on disk |
| core-build: MockBuildExecutor | IMPLEMENTED (explicitly non-real) | Never performs a real build; default outcome is zero artifacts with an output message saying so |
| core-build: JsonFileBuildEventSink (persistent, queryable build-log storage, ROADMAP-078) | IMPLEMENTED | Added 2026-09-10 (open as PR #47, ported onto current main 2026-09-26) — `BuildEventSink`'s own doc comment already named this as the intended extension point ("a future ... build-history store consumes it by implementing this interface, not by this module growing a database"); `JsonFileBuildEventSink` is that implementation. Every `BuildEvent` for a given build is appended as one JSON-Lines record to its own file under a directory, keyed by `buildId` (the same id-allow-list + normalize-then-`startsWith` path-escape defense this module's own `WorkspacePathValidator` established, mirrored by every `JsonFile*` store elsewhere in the codebase), surviving a process restart — extending `core-security.JsonFileAuditLog`'s append-only pattern (no delete/rewrite path at all) to build logs instead of security events. `list()` returns every build id with at least one recorded event; `load(buildId)` re-reads and returns its events oldest-first, genuinely from disk each call. `core-build`'s first dependency on `kotlinx.serialization` (plugin + `kotlinx-serialization-json` 1.7.3, matching every other module's pin). Unit-tested (`JsonFileBuildEventSinkTest`): events for one build recorded in order, events for different builds never mixing, `list()` sorted correctly, metadata round-tripping, events surviving a fresh sink instance over the same directory, and `../`-shaped/absolute-path-shaped build id rejection. |
| core-build: BuildFailureClassifier + failure diagnostics capture (ROADMAP-089 first slice: evidence + classify) | IMPLEMENTED (first slice) | Added 2026-09-26. Fixes a real gap: `BuildPipeline` threw away a failing executor's output, so `BuildResult.Failure.diagnostics`/`exitStatus` were always null; both are now filled from `BuildExecutionResult.Failure`. `BuildFailureClassifier.classify` maps a `BuildResult.Failure` to a `BuildDiagnosis` (category, up to 10 numbered evidence lines, `retryUnchanged`, summary): a specific `BuildError` decides first, and a generic `BuildFailed` falls through to pattern-matching the output against well-known JDK/Gradle/Maven/kotlinc/javac/gcc/clang/rustc/ktlint messages, most decisive first (out of memory, then network, then dependency resolution, then compilation, then tests, then lint). No match means `UNKNOWN`, never a guess. Unit-tested (`BuildFailureClassifierTest`, 14) plus a `BuildPipelineTest` case. Proposing, applying, rebuilding and re-verifying a fix (the rest of ROADMAP-089) is not built. |
| core-build: a real BuildExecutor for JVM/NATIVE/GENERIC projects | IMPLEMENTED | `core-build-local.LocalProcessBuildExecutor`, real subprocess execution via `core-shell.ShellExecutor`, tested against a real `javac` invocation; see Section 5g |
| core-build: a real BuildExecutor delegating to a remote build server (RemoteBuildExecutor) | IMPLEMENTED | `core-build-remote.RemoteBuildExecutor`, real HTTP over `core-remote.RemoteClient`, tested against a real local `HttpServer`; never refuses ANDROID (the remote server is expected to carry the SDK/AGP); see Section 5h |
| core-build: a real BuildExecutor for ANDROID projects running on-device/on-host (AndroidGradleBuildExecutor) | PLANNED | Needs the Android SDK/AGP this environment does not have |
| core-build-local: LocalProcessBuildExecutor (real, not mocked) | IMPLEMENTED | Refuses ANDROID outright before spawning anything; command/artifact declarations come entirely from `BuildRequest.metadata`, never guessed; delegates spawning to `core-shell.ShellExecutor`; real SHA-256 checksum + size + workspace-containment validation on every reported artifact |
| core-build-local: BuildPipeline composition | IMPLEMENTED | `LocalProcessBuildExecutorPipelineIntegrationTest` — a real `javac` build runs end to end through `WorkspaceManager` + `BuildPipeline` + this executor, producing a pipeline-validated artifact |
| core-build-remote: RemoteBuildExecutor (real, not mocked) | IMPLEMENTED | Never refuses ANDROID; owns a self-defined synchronous request/response protocol (no vendor API exists to conform to); archives the real workspace source directory into a real ZIP; a returned artifact's bytes are decoded, written to disk, and given a locally recomputed SHA-256 checksum rather than trusting the server's own claims; a path-traversal `fileName` or an artifact over `maxArtifactBytes` is rejected; tested against a real local `HttpServer`, never a real build service; see Section 5h |
| core-apk-lifecycle: domain model (InstallRequest/Result, LaunchResult, LogEntry, TestCaseResult, ApkLifecycleError/Event) | IMPLEMENTED | Compiles, unit-tested |
| core-apk-lifecycle: ApkLifecyclePipeline | IMPLEMENTED | Unit-tested for every stage's success/failure path, incl. best-effort log collection vs. fatal install/launch/test-harness failures |
| core-apk-lifecycle: ApkLifecycleTool + core-security integration | IMPLEMENTED | `ApkLifecycleToolSecureExecutorIntegrationTest` — a denied deployment never reaches the executor |
| core-apk-lifecycle: NullApkLifecycleExecutor | IMPLEMENTED (explicitly non-real) | Every method fails explicitly ("no real device/adb is connected"); never fabricates a successful install, launch, or test run |
| core-apk-lifecycle: AdbApkLifecycleExecutor (ROADMAP-087) | IMPLEMENTED — NOT RUNTIME VERIFIED | Real `adb install`/`uninstall`/`resolve-activity`+`am start`/`pidof`+`logcat`/`pm list instrumentation`+`am instrument -w -r` command sequences, proven against a real scripted `adb` subprocess (12 new tests); no real device connected in this environment to verify against |
| core-remote: RemoteEndpoint / HttpTransport / RemoteClient | IMPLEMENTED | `RemoteEndpoint.kt`, `HttpTransport.kt`, `RemoteClient.kt`, unit-tested against a fake transport |
| core-remote: JdkHttpTransport (real HTTP client) | IMPLEMENTED | `JdkHttpTransport.kt`, tested against a real local `HttpServer` on loopback — a genuine network round trip and a genuine timeout, not mocked |
| core-remote: mutual TLS (client certificates) | IMPLEMENTED | `MutualTlsConfig.kt`, wired into `JdkHttpTransport`'s optional constructor param; tested against a real TLS handshake with a real `keytool`-generated private CA and server/client certificate chain |
| core-remote: certificate pinning | IMPLEMENTED | Added 2026-09-05: `CertificatePinner.kt` pins a peer's SubjectPublicKeyInfo (SHA-256) — the same "pin the key, not the CA chain" approach as OkHttp's `CertificatePinner` — rejecting construction with zero pins. Wired into `JdkHttpTransport` as a second optional constructor param, composable with `mutualTls`: pinning takes precedence for server validation when both are set (mTLS's own trust store is a fallback, its client-certificate presentation is always independent), and the platform default CA trust applies when neither is set. `CertificatePinnerIntegrationTest` proves this against a real TLS handshake with a real `keytool`-generated self-signed certificate: a correct pin completes the handshake, a wrong one fails it for real, no pinner falls back to ordinary CA trust (and correctly rejects the same self-signed certificate), and pinning's precedence over an mTLS trust store is proven both ways (a correct pin succeeds despite an empty mTLS trust store; a wrong pin fails despite an mTLS trust store that would have accepted the certificate) |
| core-remote: device pairing and encrypted sessions | IMPLEMENTED — NOT WIRED TO A TRANSPORT | Added 2026-09-26 (ROADMAP-094/-101, DP-014..018): `pairing/` package. `PairingSecret` (32 random bytes, constant-time compare, redacted `toString`), `Hkdf` (RFC 5869, checked against its test vectors), `PairingHandshake` (three-message mutual HMAC challenge-response; auth happens inside the handshake, before any session keys exist; per-direction keys from HKDF over both nonces), `SecureChannel` (AES-256-GCM records with strictly increasing counter nonces, replayed/reordered/tampered records rejected) and `AuthGate` (5 failures in 60 s locks a peer out for 5 min). 27 unit tests. As of 2026-09-26 (later), `PairingRegistry` adds per-controller pairings on the device side (pair with an optional TTL, list, revoke, expire), `PairingHandshake.Device` takes a per-peer secret lookup and rejects unknown, revoked or expired controllers, and `SecureChannel.close()` lets a revocation cut open channels (8 more tests). The registry is in memory only, since secrets need Keystore-backed storage from the PLANNED `:app` module. As of 2026-09-26 (later still), `PairedSocketServer`/`PairedSocketClient` carry the handshake and records over real TCP (length-prefixed frames, loopback-bound by default, handshake timeout, failures counted per remote address, revocation closes the socket), tested on loopback (8 tests). Nothing in `cli` or `RemoteClient` uses them yet. As of 2026-09-27, `PairingRegistry` takes an optional `PairingStore`; `FilePairingStore` saves pairings to an owner-only (0600) file and refuses to load one that others can read, so pairings, expiry and revocations survive a restart on the JVM `cli` (8 tests). Android Keystore storage is still for the PLANNED `:app` |
| core-remote: a concrete LlmProvider using RemoteClient | IMPLEMENTED | `core-llm-anthropic.AnthropicLlmProvider` consumes `RemoteClient`/`HttpTransport` directly; `core-build-remote.RemoteBuildExecutor` is the build-server client on top of `RemoteClient` |
| core-remotecontrol | SKELETON (JVM-tested; live execution NOT implemented) | Added 2026-10-20; frozen top-level envelope 2026-10-20g; FO clarifications 2026-10-20h. One contract, three encodings (EXTERNAL_NODE JSON / BOUND_COMPANION logical `BoundCompanionCommand` map — EDL `CommandEnvelope`/`ResultEnvelope` parcelables vs HackerAI/Pentest JSON-string AIDL / TERMUX_IPC JSON-blob extra). Top-level `nonce` / `timestampMs` / `ttlMs` / `destructive` (nested `auth` superseded). `requestId` is BridgeRequest `request_id`. Envelope fields camelCase; outer BridgeRequest/BridgeResponse snake_case. ReplayGuard is a seen-nonce cache keyed by `(sourceNodeRef, nonce)`; 120s is **future-skew only** (past validity is TTL-only). `targetNodeRef`: blank/malformed → `invalid_parameters`, unknown → `not_found`, known but unpaired → `not_paired`. Trust order: pairing → external-control OFF-default → replay → policy. `capabilities.get` advertises `BRIDGE_PROTOCOL_MINOR=1` + `OpDescriptor`s. Node `macro.run`/`macro.step` sequential, partial, no rollback. VictorSMS is a `remote.command` target/pairing row (`sms.remote_command.forward`, [planned/pending-merge], debug cert documented unenforced) and `trigger{}` is informational (not authorization). VictorSpoof is `KnownFleet.VICTOR_SPOOF` (wiring 11, isolated from destructive, certs TBD). KYC-AuditLab companion (`com.identityshield.companion`) is a `remote.command` EXTERNAL_NODE registry row ([provisional/pending-stable-cert], fail-open; `remote.command` OFF-by-default; PII `remoteAllowed:false`). Status-tray consume+publish ([CONTRACT] FROZEN `docs/specs/STATUS_TRAY.md`, `node.status.get` standalone op) and versioned local backup (macros+mappings+pairings; frozen `docs/specs/UNIFIED_BACKUP.md`; `config.export`/`config.import` standalone ops) are JVM-tested. Tool names contain `remote`; WIPE/POWER_OFF/LOCK/flash/bootloader never YOLO-waive. Kali/pentest tokens untouched. Spec: `docs/specs/REMOTE_CONTROL.md`. `:app` Settings + Help/Manual skeleton. **2026-10-20s:** controller-side `TermuxIpcTransport` sender + `BridgeResponse` parser for VictorSuite TERMUX_IPC (PENDING / not device-tested; node PR #48 `a6f4e2a`). Never run against VictorSMS/RustDesk/a device. **2026-10-20s:** controller-side `TermuxIpcTransport` sender + `BridgeResponse` parser for VictorSuite TERMUX_IPC (PENDING / not device-tested; node PR #48 `a6f4e2a`). **2026-10-27a:** `HackerAiEnvelopeTransport` is the hub dispatcher for HackerAI `executeEnvelope` / one-shot `getTaskResult` (frozen `BoundCompanionCommand` JSON). Destructive `actionRef`s stay `confirmation_required`. No live privileged execution; never bound against a companion APK in this environment. **2026-10-28a:** `TrustPipeline.pairingMatches` fail-closes against catalogued expected certs (`KnownNodeSigningCatalog` / `FleetMemberDescriptor.expectedSigningCertSha256`): a blank or mismatched source cert is rejected even when the saved pairing pin is empty. `suggestedPairing()` copies the first catalogued pin (VictorSuite debug). UNENFORCED documented constants (VictorSMS, KYC) and genuinely-unknown packages stay unpinned; `MissingExpectedCertPolicy` default remains ALLOW. |
| core-llm-anthropic: AnthropicRequest/AnthropicResponse JSON mapping | IMPLEMENTED | `AnthropicMessagesApi.kt`, kotlinx.serialization, unit-tested against a real local server's real JSON |
| core-llm-anthropic: AnthropicLlmProvider (real HTTP LlmProvider) | IMPLEMENTED (real, not mocked) | Real request encoding/response parsing over `RemoteClient`; x-api-key auth read fresh per call, never cached; status-code -> LlmError mapping (401/403 Authentication, 429/5xx ModelUnavailable, other non-2xx InvalidResponse); tested against a real local `HttpServer`, never api.anthropic.com |
| core-llm-openai: OpenAiChatRequest/OpenAiChatResponse JSON mapping | IMPLEMENTED | `OpenAiChatApi.kt`, kotlinx.serialization, unit-tested against a real local server's real JSON |
| core-llm-openai: OpenAiLlmProvider (real HTTP LlmProvider) | IMPLEMENTED (real, not mocked) | Real request encoding/response parsing over `RemoteClient`, reusing its built-in bearer-token auth; status-code -> LlmError mapping identical to core-llm-anthropic; tested against a real local `HttpServer`, never api.openai.com or a self-hosted server |
| Streaming responses (ROADMAP-058): core-remote `StreamingHttpTransport` / `ServerSentEventParser` / `RemoteClient.sendStreaming` + core-llm `StreamingLlmProvider` / `completeStreaming` + `AnthropicLlmProvider.stream` / `OpenAiLlmProvider.stream` | IMPLEMENTED (never exercised against a live API) | Added 2026-09-26. `JdkHttpTransport` streams a 2xx body line by line (`BodyHandlers.ofLines`) and collects a non-2xx body whole. `ServerSentEventParser` is a spec-following incremental `text/event-stream` parser. `RemoteClient.sendStreaming` keeps `send`'s retry rules but never retries once any line has reached the caller, so output is never duplicated. Both real providers implement `StreamingLlmProvider.stream`: text deltas go to the caller as they arrive, streamed tool-call fragments are accumulated into one `ToolCall` (never sent as text), and in-stream error events become `LlmResponse.Error`. `completeStreaming` falls back to `complete` for non-streaming providers. Tested against real loopback servers sending the real SSE shapes (`StreamingTransportTest`, `AnthropicStreamingIntegrationTest`, `OpenAiStreamingIntegrationTest`) plus unit tests. `ModelRouter`, `LlmPlanner`, and `cli` do not stream yet. |
| Structured output (ROADMAP-060): core-llm `LlmRequest.responseFormat` / `ResponseFormat.Json` / `ResponseFormat.Schema` + both real providers | IMPLEMENTED (never exercised against a live API) | Added 2026-09-26. The OpenAI-compatible provider maps it to the API's own `response_format` (`json_object`, or `json_schema` with an opt-in `strict`). Anthropic's Messages API version used here has no JSON mode, so `AnthropicLlmProvider` sends the schema as a single tool's `input_schema` with a forced `tool_choice`, and returns that tool call's input as the JSON text rather than as a `ToolCall`. Both return `LlmResponse.Text` holding a JSON object, check that it parses as one (including after streaming), and reject a request that combines `responseFormat` with `tools` before sending. The response is not validated against the schema itself. Tested against real local servers (`AnthropicStructuredOutputTest`, `OpenAiStructuredOutputTest`). No existing caller (`ObjectiveAnalyzer`, `LlmTaskVerifier`, the extractors) opts in yet. |
| core-security: ActionRisk / ActionRiskClassifier / AutoApprovalPolicy / DefaultActionRisks / YoloMode | IMPLEMENTED (JVM-tested; never run on a device) | Added 2026-10-18 (opendroid design, Apache-2.0, reimplemented against `ToolSpec`). Default: auto-approve only declared READ_ONLY with no hard gate. `YoloMode` is an explicit opt-in (`yoloMode = true`, default false) that also waives shell / Termux / Shizuku / root / grant-gated / fleet confirmations; Kali/Metasploit/SET/Pentest-Swarm authorization (the `I confirm these targets are authorized` phrase and per-step ACTIVE/EXPLOIT `ApprovalPrompt` calls) is never waived. Every YOLO waiver is audited with `YoloMode.AUDIT_REASON`. `YoloMode.WARNING` is the UI copy; no Settings toggle is shipped. |
| core-security: SecureToolExecutor (controlled execution boundary) | IMPLEMENTED | `SecureToolExecutor.kt`, unit-tested incl. "denied tool is never invoked" and "AwaitingApproval before prompting". As of 2026-09-05, also enforces an optional grant lifecycle and audit-log fail-closed behavior (both additive, default off). As of 2026-09-12, implements `core-agent.ToolRunner` (so it can stand in for `ToolExecutor` inside `DroidCommandSession`/`ObjectiveEngine`) and enforces `ToolSpec.allowedModes` for real — see `core-agent`'s `ToolRunner` row for the full record of the bug this closed and the fix |
| core-security: real root detection / real Android permission grants | PLANNED | `rootAvailable`/`grantedPermissions` are injected functions, now exercised end-to-end by `core-root.RootToolSecureExecutorIntegrationTest` — but still only against fixtures, not a real device |
| core-security: Grant / GrantStore (authorization-grant lifecycle: issue, single-use consumption only on success, expiry, revocation) | IMPLEMENTED | Added 2026-09-05, `Grant.kt`/`GrantStore.kt`; `InMemoryGrantStore` fails closed at capacity (refuses a new grant rather than evicting an older one). Deliberately avoids DroidPilot's own documented single-use-grant bug (PHASE_3_BUGS.md P3-01) by consuming only after the delegate call actually succeeds, never merely once every gate passes |
| core-security: AuditLog (security-relevant decision trail) | IMPLEMENTED | Added 2026-09-05, `AuditLog.kt`; `InMemoryAuditLog` fails closed at capacity; `SecureToolExecutor` denies a SENSITIVE/ROOT invocation it cannot record rather than running it unaudited. |
| core-security: ApprovalRequest / ApprovalResponse / RiskTier / ApprovalProvider / RiskApprovalPolicy / TimeoutApprovalProvider (CAP-014, first slice) | IMPLEMENTED (see deviation notes) | Added 2026-09-12 — `ApprovalFlow.kt`/`TimeoutApprovalProvider.kt`, closing the concrete gap the CAP-014 reconciliation row named: "a hung `ApprovalPrompt` implementation today has no timeout at all." `RiskTier` (`READ_ONLY`/`REVERSIBLE`/`DESTRUCTIVE`/`IRREVERSIBLE`) is a new, separate type from `ai.droidcommand.agent.SecurityLevel` rather than folding a 4th value into that existing 3-value enum, matching the reconciliation's own observation that `SecurityLevel` "isn't targeted at execution routing." `ApprovalRequest.targetType`/`capabilityId` were originally plain `String` (CAP-008/CAP-009/CAP-011 were still MISSING at the time) and have since been migrated to the real `ExecutionTargetType`/`CapabilityId`, per the 2026-09-12 follow-up entry below. `ApprovalPrompt` itself is unchanged (every existing `SecureToolExecutor` caller/test is unaffected); `TimeoutApprovalProvider` is an additive bridge from `ApprovalPrompt` to the new `ApprovalProvider` contract, enforcing `ApprovalRequest.timeoutMs` by running the prompt call on a daemon thread and bounding the wait with `Thread.join(timeoutMs)` — the same pattern `core-shell.ProcessBuilderShellExecutor` already uses to bound a blocking external call, rather than a new `ExecutorService` dependency. Honestly documented limitation: since `ApprovalPrompt.requestApproval` has no cancellation hook, a genuinely hung prompt implementation keeps running on its background thread after `TimeoutApprovalProvider` returns `TimedOut` to the caller — the caller sees a bounded, default-deny outcome, but the hung call itself isn't stopped; a non-positive `timeoutMs` (e.g. `RiskApprovalPolicy`'s own `READ_ONLY` default of `0`) never calls `Thread.join` at all, avoiding its `0`-means-wait-forever semantics. Four new `AuditEventType` entries (`APPROVAL_APPROVED`/`APPROVAL_DENIED`/`APPROVAL_TIMED_OUT`/`APPROVAL_UNAVAILABLE`) let an optional audit log distinguish all four outcomes, including the two (`TimedOut`/`Unavailable`) a plain `Boolean`-based trail could never previously record. **Not built in this slice:** wiring `ApprovalProvider`/`TimeoutApprovalProvider` into `SecureToolExecutor` itself (which still calls `ApprovalPrompt` directly) — left for a follow-up so this slice doesn't ripple through every existing `SecureToolExecutor` call site and test. Unit-tested (`ApprovalFlowTest`, 12 cases): `RiskApprovalPolicy`'s requires-approval and default-timeout tables; `TimeoutApprovalProvider` returning `Approved`/`Denied`/`Unavailable`; a hung prompt returning `TimedOut` promptly rather than blocking (measured elapsed time); a non-positive timeout returning immediately; and audit events recorded per outcome, including `TimedOut` and `Unavailable` as distinct event types. |
| core-security: CapabilityId / ExecutionTargetType / ExecutionRequest / ExecutionResponse (CAP-008, Agent↔Router Interface, first slice) | IMPLEMENTED (see deviation notes) | Added 2026-09-12 — `AgentRouterInterface.kt`, shipped close to the roadmap prompt's P1.0 shape verbatim, with one deliberate deviation: the prompt's own P1.0 section re-declares a 4-value `RiskTier` enum (`READ_ONLY`/`REVERSIBLE`/`DESTRUCTIVE`/`IRREVERSIBLE`) identical in name and every value to the `RiskTier` this module already shipped for CAP-014 — `ExecutionRequest`/`ExecutionResponse.RequiresApproval` reuse that existing type rather than declaring a duplicate, since the two are the same type, not a deliberately-distinct axis the way `RiskTier` and `ai.droidcommand.agent.SecurityLevel` already are. Placed in `core-security` (not a new module) to sit next to `RiskTier`/`ApprovalRequest`, which this type set is the direct successor to — `ApprovalRequest.targetType`/`capabilityId` and `SecretsVault`'s `capabilityId` parameter are exactly the `String`-typed stand-ins the CAP-013/CAP-014 rows above already named as waiting on this type. `CapabilityId` enforces the prompt's own `^[a-z0-9][a-z0-9._-]*$` format via an `init` block `require`. **Not built in this slice, named rather than silently skipped:** no `CapabilityManager`/registry (CAP-009, still MISSING — nothing yet proves an `ExecutionRequest.capabilityId` refers to a live capability), no `ExecutionTargetAbstraction`/`ExecutionRouter` (CAP-011/CAP-012, still MISSING — nothing yet turns an `ExecutionRequest` into a real dispatched call, so these types are a pure contract with no implementation behind them yet); `ApprovalRequest`/`SecretsVault` are left with their existing `String`-typed fields rather than migrated to consume `CapabilityId`/`ExecutionTargetType` here, matching CAP-013/014's own "additive, no ripple through existing call sites" restraint — that migration is real follow-up work, not done speculatively in the same slice that defines the types being migrated to. Unit-tested (`AgentRouterInterfaceTest`, 12 cases): `CapabilityId` accepting valid namespace-qualified/mixed-character ids and rejecting empty/uppercase-leading/separator-leading/whitespace-containing ones, plus value equality; `ExecutionRequest` field carriage; all four `ExecutionResponse` subtypes' field carriage including `Denied`'s optional `suggestedAlternative` defaulting to `null`. |
| core-security: JsonFileGrantStore / JsonFileAuditLog (persistent grant + audit storage, ROADMAP-048/-049) | IMPLEMENTED | Added 2026-09-10 — extends the `JsonFileMacroStore`/`JsonFileConversationStore`/`JsonFileKnowledgeStore` pattern (`core-agent`) to `core-security`'s two in-memory-only stores, closing a gap earlier addenda flagged as blocked on "the still-missing memory/persistence layer" — that layer has since shipped three times over in `core-agent`, and this applies the same pattern here. **`JsonFileGrantStore`:** one JSON file per grant under a directory, with the same id-allow-list + normalize-then-`startsWith` path-escape defense `JsonFileKnowledgeStore` uses. The one real difference from the keyed `JsonFile*Store`s before it: a grant's `consumed`/`revoked` flags are lifecycle state, not immutable data, so persistence would be security theater if they didn't survive a restart too (a revoked grant reverting to live, or a single-use grant becoming reusable) — both flags are stored as fields on the same record file, and `consume`/`revoke` are read-modify-write operations on it rather than a separate in-memory set. `issue()` fails closed at capacity by counting existing grant files fresh (not an in-process counter), so capacity is enforced correctly across a restart too. **`JsonFileAuditLog`:** append-only JSON-Lines file — deliberately no delete/rewrite path, since an audit trail's purpose is proving something happened even after the process is gone. `record` fails closed at capacity by counting the file's lines fresh on every call, the same "re-read from disk, never just cached" discipline `JsonFileKnowledgeStore` already documents — the only way capacity stays correct if more than one instance (or process) appends to the same file. Unit-tested (`JsonFileGrantStoreTest`/`JsonFileAuditLogTest`): every `InMemoryGrantStore`/`InMemoryAuditLog` test case reproduced against the file-backed version, plus cross-instance persistence of revocation/consumption/recorded-events over the same directory/file, path-escape rejection, and capacity enforcement staying correct across separate instances over the same file. |
| core-security/core-root: AI_ROOT-style initiator-scoped permission category (ROADMAP-051) | IMPLEMENTED | Added 2026-09-05: `core-agent.Initiator` (`AI`/`DEVICE_OWNER`/`REMOTE`) and `ToolSpec.requiredInitiator`; enforced by both `ToolExecutor.run` and `SecureToolExecutor.run` (initiator check runs before the grant check, so a mismatched initiator is denied even with no grant store configured at all), and `ToolRegistry.list(initiator = ...)` filters a planner's own candidate list the same way `allowedModes` already does. `ObjectiveEngine` always plans/acts as `Initiator.AI`; `DroidCommandSession.runPilotInstruction` defaults to `Initiator.DEVICE_OWNER`. Explicitly documented, matching DroidPilot's own disclosure, as a self-declared policy boundary, not a cryptographic one — nothing here defeats a hostile caller who simply passes a different `Initiator` value |
| core-config: ConfigSource / ConfigReader | IMPLEMENTED | `ConfigSource.kt`, `ConfigReader.kt`, compiles, unit-tested |
| core-config: LlmConfigLoader | IMPLEMENTED | `LlmConfigLoader.kt`, unit-tested incl. that `authToken()` re-reads the source on every call rather than caching |
| core-config: MultiLlmConfigLoader / ConfiguredLlmProvider (config-driven multi-provider construction, config-loading half) | IMPLEMENTED (see deviation notes) | Added 2026-09-12 — `MultiLlmConfigLoader.kt`, closing the gap named repeatedly across the CAP-004/005/006/007 addenda: `LlmConfigLoader` builds exactly one `LlmConfig`; this builds a `List<ConfiguredLlmProvider>` (each pairing an `LlmConfig` with the `core-llm.AiProviderInfo` `AiProviderSelector`/`RegisteredProvider` need), driven by a new `ConfigKeys.LLM_PROVIDER_IDS` (comma-separated ids) plus per-id `DROIDCOMMAND_LLM_PROVIDER_<ID>_*` keys (`_PROVIDER`/`_MODEL`/`_TYPE`/`_MAX_CONTEXT_TOKENS` required; `_NAME`/`_ENDPOINT`/`_TEMPERATURE`/`_MAX_OUTPUT_TOKENS`/`_API_KEY`/`_AVAILABLE`/`_CAPABILITIES`/`_COST_INPUT_PER_MILLION`+`_COST_OUTPUT_PER_MILLION` optional). Additive throughout: `LlmConfigLoader`/`ConfigKeys`'s existing single-provider keys are completely unchanged, and an absent/blank `LLM_PROVIDER_IDS` yields an empty list. A new `InvalidLlmProviderConfigException` is used only for a present-but-invalid value (unrecognized `_TYPE`/`_CAPABILITIES` entry, non-numeric `_MAX_CONTEXT_TOKENS`, or exactly one of the two `_COST_*` keys present without the other) — a genuinely absent required key still throws the existing `MissingConfigException`. **Only the config-loading half of the named gap, stated plainly rather than silently narrowed:** the other half those same addenda name — reading `LlmConfig.provider`'s string to auto-construct a concrete `AnthropicLlmProvider`/`OpenAiLlmProvider` — cannot live in `core-config`, which depends on neither `core-llm-anthropic`/`core-llm-openai` (each needing a real `core-remote.HttpTransport` to construct) nor `core-remote` itself; giving it those dependencies would invert this repository's existing leaf-module shape for `core-config`. That factory step needs an assembly-root module this repository does not yet have (confirmed: no `fun main()` exists anywhere in it) — named here as real, separate future work, not built. Unit-tested (`MultiLlmConfigLoaderTest`, 21 cases): absent/blank `LLM_PROVIDER_IDS` yielding an empty list; one fully-configured provider's every field (`LlmConfig` and `AiProviderInfo` both); `_NAME`/`_AVAILABLE`/`_CAPABILITIES`/cost defaults when absent; two providers loading independently with order preserved; whitespace/blank entries in `LLM_PROVIDER_IDS` trimmed and skipped; a hyphenated id mapping to the correct upper-cased/underscored key prefix; each of the four required keys' absence throwing `MissingConfigException`; an unrecognized `_TYPE`/`_CAPABILITIES` value, a non-numeric `_MAX_CONTEXT_TOKENS`/cost value, and exactly one `_COST_*` key present without the other all throwing `InvalidLlmProviderConfigException` naming the bad value; `_API_KEY`/`authToken()` re-reading the source on every call. |
| core-llm-factory: LlmProviderFactory (provider-construction factory, config-driven multi-provider construction, construction half) | IMPLEMENTED | Added 2026-09-12, per the same-day scoping addendum's design, built without deviation: `LlmProviderFactory.kt` (module `core-llm-factory`, depending on `core-agent`/`core-llm`/`core-config`/`core-remote`/`core-llm-anthropic`/`core-llm-openai`). `build`/`buildAll`/`load` switch on `ConfiguredLlmProvider.config.provider` case-insensitively to construct a real `AnthropicLlmProvider`/`OpenAiLlmProvider` over a caller-supplied, shared `HttpTransport`, pairing each with its own `AiProviderInfo` into a `RegisteredProvider`; a new `UnknownLlmProviderException` names the bad value for anything else, and `buildAll` fails the whole call on one bad entry rather than returning a partial list. This closes the provider-construction-factory half named across the CAP-004/005/006/007 addenda and `MultiLlmConfigLoader`'s own doc comment — `core-config.MultiLlmConfigLoader`/`ConfiguredLlmProvider` (config-loading half, already IMPLEMENTED above) plus this module now together take a `ConfigSource` all the way to a real, running `List<RegisteredProvider>` in one `LlmProviderFactory.load` call. **Same-day follow-up (2026-09-12, "wire LlmProviderFactory into AiProviderSelector/ModelRouter"):** added `createSelector(source, transport, tokenBudgetManager = null): AiProviderSelector` (`load`s then wraps in a real `DefaultAiProviderSelector`) and `createModelRouter(source, transport): ModelRouter` (`load`s then wraps in `ModelRouter(LocalFirstOrdering.order(...))`, the exact composition `LocalFirstOrdering`'s own doc comment already names) — this module now composes with `core-llm`'s own selection/routing layer directly from a `ConfigSource`, closing the "reachable but not yet invoked anywhere else" gap this row named a same-day entry earlier. **Not built, named rather than silently assumed:** no `fun main()`/CLI/app entrypoint (still the PLANNED `app` module's job, or a future device-free CLI); no caching/pooling/singleton lifecycle for constructed providers; no third provider implementation beyond `"anthropic"`/`"openai"`; `createModelRouter`'s only "failure mode" for an unconfigured source is `ModelRouter`'s own pre-existing `require(providers.isNotEmpty())`, not a new bespoke check — an empty `ConfigSource` surfaces as `IllegalArgumentException`, not a silently-empty router. Unit-tested (`LlmProviderFactoryTest`, 14 cases, no real network — an inline fake `HttpTransport` never actually receives a call in any case): the original 10 (construction/`build`/`buildAll`/`load` cases, see below) plus 4 new — `createSelector` exposing every loaded provider's `AiProviderInfo` via `listProviders()`; `createSelector` over an unconfigured source having nothing to select (`selectProvider` returns `null`); `createModelRouter` ordering providers local-first regardless of declaration order (a `CLOUD`-typed provider declared first, a `LOCAL`-typed one second — proven via `router.config.provider` matching the local provider's own `config.provider`, since `ModelRouter.config` is always its first-tried provider's config); `createModelRouter` over an unconfigured source throwing `IllegalArgumentException` rather than building an empty router. Original 10 cases: `"anthropic"`/`"openai"` building the correct concrete provider; case-insensitive matching; an unknown provider throwing `UnknownLlmProviderException` naming the bad value; `build` pairing the real provider with the exact same `info`/`config` instances passed in; `buildAll` preserving order and producing one `RegisteredProvider` per entry; a single unknown provider among valid ones failing the whole `buildAll` call; `buildAll` constructing distinct provider instances over one shared transport without error; `load` round-tripping a `MapConfigSource` through `MultiLlmConfigLoader` into real constructed providers, and returning an empty list when nothing is configured. **Same-day follow-up (2026-09-12, "wire it into ObjectiveEngine/DroidCommandSession next"):** added `createPlanner(source, transport): Planner` — `createModelRouter`s `source` and wraps the result in a real `ai.droidcommand.llm.LlmPlanner`, producing the exact `ai.droidcommand.agent.Planner` `core-agent`'s `ObjectiveEngine`/`DroidCommandSession.runForgeObjective` take as a parameter. No change to `core-agent` itself, and none was needed or made: `core-agent` depends on none of `core-llm`/`core-config`/`core-remote`/`core-llm-anthropic`/`core-llm-openai` and must not gain such a dependency — `Planner` was already the seam that lets a caller hand either of them a real LLM-backed planner without `core-agent` ever knowing a concrete provider exists (`core-llm.ObjectiveEngineIntegrationTest` already proved this composition by hand with a scripted `LlmProvider`); `createPlanner` is that same composition's other end, reachable directly from a `ConfigSource`. Integration-tested (`LlmProviderFactoryPlannerIntegrationTest`, 2 cases, real request-encoding/response-parsing through the real `AnthropicLlmProvider` construction this module already does — only the socket itself is scripted, at the HTTP-transport layer, not the `LlmProvider` layer, matching `AnthropicLlmProviderIntegrationTest`'s own real-JSON-not-real-network precedent): a full Forge Mode objective (tool call, then completion) run end to end through a real `DroidCommandSession.runForgeObjective` call using a planner built entirely by `createPlanner`, reaching `AgentState.Completed`; a scripted HTTP 401 response correctly classified by the real `AnthropicLlmProvider` into `LlmError.Authentication`, then `PlannerDecision.Abort`, then `AgentState.Failed` — proving the failure path survives the full real stack, not just the scripted-provider version `ObjectiveEngineIntegrationTest` already covered. **Still not built, unchanged:** nothing constructs a `createPlanner`/`createSelector`/`createModelRouter` call from any actual running entrypoint (`app` module, a CLI) — this row's own composition is complete and tested, but nothing in this repository invokes it outside test code, since no such entrypoint exists yet. |
| core-llm-factory: xAI (Grok) and OpenRouter providers, opt-in auto-remember | IMPLEMENTED — JVM-TESTED; NOT LIVE-VERIFIED | Added 2026-10-19, audit addendum 2026-10-19. `LlmProviderFactory` builds `xai` (alias `grok`) and `openrouter` as `OpenAiLlmProvider` with a default base URL; `CloudProviderCatalog` lists both; `/grok` and `/openrouter` slash commands. `ChatSession(autoRememberEveryTurns)` runs `rememberConversation()` every Nth successful cloud reply (default off; no `:app` toggle yet). API-key only: no Claude, ChatGPT or Grok subscription login (see the addendum for why). Never called against a live API. |
| app: memory edit and auto-remember toggle | ON DISK — controller JVM-tested; Compose/ViewModel code NOT COMPILED here, never run on a device | Added 2026-10-19, audit addendum 2026-10-19b. `MemoryController.update` (label, type and `key=value` properties; relationships kept; `rename` delegates to it) with an Edit dialog on the Memory screen (2026-10-19c). A Chat options switch turns on `ChatSession.autoRememberEveryTurns` (every 6 replies, one extra request each, applies next time Chat opens). |
| cli: device-free CLI entrypoint (`Main.kt`/`EchoTool.kt`) | IMPLEMENTED (first slice; see deviation notes) | Added 2026-09-12, closing the "not built, named rather than silently assumed" gap the `core-llm-factory` row above ends on: a new module `cli` (depending on `core-agent`/`core-config`/`core-remote`/`core-llm-factory`), the `application` Gradle plugin, `fun main(args)` dispatching three commands — `list-tools`, `pilot <tool> [key=value ...]` (calls `DroidCommandSession.runPilotInstruction`), and `forge <objective text>` (switches the session to `AgentMode.FORGE`, builds a `Planner` via `LlmProviderFactory.createPlanner(EnvConfigSource(), JdkHttpTransport())`, then calls `runForgeObjective`). The `Planner` is built lazily, only inside `forge`, so `pilot`/`list-tools` need no LLM configuration at all. Every constructor/factory call is real, matching `LlmProviderFactoryPlannerIntegrationTest`'s own established assembly exactly (same `ToolRegistry`/`AgentStateMachine`/`ToolExecutor`/`DroidCommandSession` shape) — nothing in this module is mocked. Both `pilot`/`forge` catch every exception the real stack can throw (`MissingConfigException`/`InvalidLlmProviderConfigException`/`UnknownLlmProviderException`/`IllegalArgumentException`/`UnknownToolException`/a bad `key=value` pair) and print a one-line explanation plus a non-zero exit code, never a raw stack trace — proven directly by `MainTest`'s "without any configured LLM provider" and "against an unregistered tool" cases. **A deliberate, stated scope limit, not an oversight:** this first slice registers only one tool, a harmless side-effect-free `EchoTool` (`NORMAL` security level) — it does **not** wire `core-shell.ShellTool`/`core-root.RootTool`/`core-build.BuildTool`/any other `SENSITIVE`/`ROOT`-level tool into this CLI. Investigated directly before writing anything: every one of those is designed to run behind `core-security.SecureToolExecutor`'s policy/approval/audit gate (see `ShellTool`'s own doc comment — "gated ... exactly like `core-build.BuildTool`"), but `DroidCommandSession`/`ObjectiveEngine` both take a concrete `ai.droidcommand.agent.ToolExecutor`, not an interface `SecureToolExecutor` could substitute for — confirmed by reading both constructors directly, not assumed. No file anywhere in this repository currently composes `SecureToolExecutor` with `DroidCommandSession`; every existing `*SecureExecutorIntegrationTest` calls `SecureToolExecutor.run` directly instead. Wiring a confirmation-requiring tool straight into this CLI's plain, unguarded executor would silently bypass the approval/audit layer this codebase built for exactly that purpose — for Forge mode, an LLM-driven planner deciding on its own to run an allow-listed shell command with no human confirmation and no audit record — so this slice deliberately does not do that instead of building an unreviewed capability-escalation path. **Real, named follow-up work, not built here:** (1) either widening `DroidCommandSession`/`ObjectiveEngine` to accept a `SecureToolExecutor`-compatible executor (a `core-agent` change, needs its own scoping pass) or composing `SecureToolExecutor` in front of this CLI's dispatch by hand, whichever a future session scopes; only then should `ShellTool`/`RootTool`/etc. be registered here; (2) no interactive/REPL mode — one command per process invocation only; (3) no persistent `ConversationStore`/`KnowledgeStore` wiring between invocations, so each `forge` call starts a fresh `ConversationContext`; (4) no `--config <file>` flag — only `EnvConfigSource` (process environment), matching `LlmProviderFactory.createPlanner`'s own `ConfigSource` parameter with no CLI-specific config format invented. Unit-tested (`MainTest`, 9 cases, mirroring `LlmProviderFactoryPlannerIntegrationTest`'s own `MapConfigSource`/scripted-`HttpTransport` fixtures for the `forge` cases rather than touching real environment variables or the network): the echo tool being registered; `pilot`/`forge` each failing cleanly with no arguments; a successful `pilot echo` round-trip; an invalid `key=value` pair and an unregistered tool name each failing cleanly rather than throwing; `forge` failing cleanly with no LLM provider configured; a full Forge objective (tool call, then completion) driven end to end through a real `DroidCommandSession.runForgeObjective` call using a planner built entirely by `LlmProviderFactory.createPlanner` over a scripted HTTP transport, reaching `AgentState.Completed`; and a scripted HTTP 401 surfacing as a failed run (non-zero exit), not a crash. Manually smoke-tested via `./gradlew :cli:run --args="..."` for `list-tools`, `pilot echo text=...`, `help`, and `forge` with no LLM configured (clean error, no stack trace) — real process invocations, not just the unit tests above.
| cli: `device-serve` / `device-send` (remote Pilot over a paired link) | IMPLEMENTED — LOOPBACK VERIFIED | Added 2026-09-26: `DeviceCommands.kt`. `device-serve` starts a `core-remote` `PairedSocketServer` (loopback unless `--bind`), pairs one controller for the process lifetime (optional `--ttl-minutes`), prints the controller id and a one-time secret, and runs each received request as one Pilot instruction through the same `SecureToolExecutor` gate as local `pilot`, so sensitive tools still need approval on the serving machine. `device-send` reads the secret from `DROIDCOMMAND_PAIRING_SECRET` (never an argument) and prints the result. `DeviceCommandsTest` (7) runs both over loopback TCP; the installed binary was also run as two separate processes. Never run between a PC and a real phone. As of 2026-09-26 (evening), `device-forge` sends a whole Forge objective, planned by the serving machine's own LLM configuration; remote Pilot requests now run as `Initiator.REMOTE` (previously `DEVICE_OWNER`, a bug), and each request gets a fresh session so a finished objective can't wedge the server (`DeviceCommandsTest` now 11). As of 2026-09-26 (night), `device-serve --discoverable` also answers LAN discovery (`core-remote` `discovery/`, UDP port 7101) and `device-discover` lists devices that answer; discovery reveals only a name and port (`DeviceCommandsTest` now 14, plus 7 in `DeviceDiscoveryTest`). As of 2026-09-27, `device-forge` prints each step as the device runs it (step number, tool and outcome only), and an objective stops early when its controller disconnects (`DeviceCommandsTest` now 16). Later on 2026-09-27, a controller can also cancel a running objective over the same connection (`@cancel`); Ctrl-C in `device-forge` sends it and waits for the final state (`DeviceCommandsTest` now 19). Also on 2026-09-27, `device-serve` saves pairings to `~/.droidcommand/pairings` and reuses them after a restart (`--new-pairing`, `--pairings`, `--no-persist`), and `device-pairings` lists or revokes them (`DeviceCommandsTest` now 21). Later on 2026-09-27, a running `device-serve` re-reads the pairings file every 5 seconds, so a `device-pairings revoke` cuts that controller off without a restart, and expired pairings' connections are closed (`DeviceCommandsTest` now 23) |
| cli: `device-terminal` and adb-backed `run_termux_command` | IMPLEMENTED — NOT RUNTIME VERIFIED | Added 2026-09-27. `device-terminal [--adb] [--serial]` reports which terminal (Termux, VictorSuite, or none) an adb-connected phone would run commands in, via `core-termux.TerminalSelector`; read-only. `run_termux_command` uses `AdbTermuxExecutor` only when `DROIDCOMMAND_CLI_ADB=1` (plus optional `_SERIAL`/`_PATH`), still behind the `SecureToolExecutor` approval gate; otherwise `NullTermuxExecutor` as before. No built-in terminal over adb yet. `TerminalCommandsTest` (5) against a scripted `adb`; no real phone |
| core-prompt-regen: PromptRegenerator (Prompt Regenerator — new capability, not a `CAP-###`) | IMPLEMENTED (first slice; see deviation notes) | Added 2026-09-13, requested directly by the project owner, out of band from the `CAP-001`..`CAP-036` roster — the same situation the Magisk-support addendum was in, and documented that way rather than as a fabricated `CAP-037`. New module `core-prompt-regen` (depends only on `core-agent`, reusing `Message`/`Role` for conversation history — no new duplicate type), package `ai.droidcommand.promptregen`. Implements the full spec pipeline (Input -> Context Discovery -> Intent Detection -> Missing Information Analysis -> Task Construction -> Model Optimization -> Verification Criteria -> Final Prompt) as real, deterministic, **LLM-free** logic — no LLM credentials exist in most environments this project runs in (every existing audit addendum states this), and nothing in the core pipeline actually needs a model call: `RepoContextScanner` reads real on-disk state only (`CLAUDE.md`/`AGENTS.md`/`README.md` presence, `docs/*.md` file names, the branch name parsed straight out of `.git/HEAD` — deliberately no `git` subprocess, to avoid a process-execution dependency this module doesn't otherwise need); `FailureClassifier` pattern-matches a previous AI response's text against the spec's own twelve named failure categories (`MISSING_CONTEXT`, `AMBIGUOUS_TASK`, `REPOSITORY_NOT_INSPECTED`, `INCORRECT_ASSUMPTION`, `OVERLY_BROAD_CLARIFICATION`, `INCOMPLETE_IMPLEMENTATION`, `INCORRECT_TECHNICAL_INTERPRETATION`, `REFUSAL`, `UNSUPPORTED_CAPABILITY`, `HALLUCINATED_REQUIREMENT`, `FAILURE_TO_VERIFY`, `PREMATURE_CONCLUSION`), returning `null` (never a forced guess) when nothing matches; `IntentAnalyzer` classifies via keyword/shape heuristics, and for the spec's own worked example — a bare `?` with prior conversation history naming an in-progress feature — recovers the likely subject from the most recent substantive prior message instead of treating the input as context-free (a bare `?` with **no** history at all is honestly classified `AMBIGUOUS`, since nothing exists to recover); `MissingInformationAnalyzer` names only genuinely absent information (a request already naming a file/expected-behavior gets no spurious entry); `PromptComposer` builds the final prompt from fixed templates — a shared anti-hallucination clause block (phrased generically; never emits an invented `ROADMAP-###`/`CAP-###`/file/API name, proven by a dedicated test asserting no output ever contains one) on every prompt, plus per-`TargetModel` guidance: distinct, detailed sections for `CLAUDE_CODE` (CLAUDE.md, git state, tests, real build/tool execution) and `CODEX` (AGENTS.md, minimal scope, lint/type/test checks), and one shared "General AI" role/objective/context/constraints/output/uncertainty/verification template for `GPT`/`GEMINI`/`LOCAL_MODEL`/`GENERAL` — matching the spec's own three-tier depth. `PromptRegenerator.regenerate` runs the full pipeline; `PromptRegenerator.refine` implements the spec's "Make shorter / Make more detailed / Make more technical / Adapt for X" actions as deterministic template re-selection (never an LLM rewrite — documented plainly, since this module takes no LLM dependency at all). Wired into `cli` as a new `regenerate-prompt <input...>` subcommand (`--target`, `--repo` — defaults to the process's working directory, `--previous-response-file`, `--shorter`/`--more-detailed`/`--more-technical`, `--adapt`), printing the spec's seven-part output (Optimized Prompt / Target Model / Recovered Intent / Context Used / Assumptions / Missing Information / Acceptance Criteria) to stdout; the spec's copy/regenerate/adapt UI *buttons* are a UI concept this device-free CLI doesn't have (named out of scope, matching `cli`'s existing "no interactive REPL" limitation), but every underlying operation they'd trigger is reachable via those flags. **Not built in this slice, named rather than silently assumed:** no LLM-backed intent classifier (deliberately deferred — no credentials exist in this environment; a future slice could add one as a strictly optional upgrade composed the same way `core-llm-factory.LlmProviderFactory.createPlanner` composes an LLM into `core-agent`'s LLM-agnostic `Planner` seam, without touching this module); `git` state is read from `.git/HEAD` only (branch name), not full `git log`/status/diff; no persistent history of prior regenerations across CLI invocations; no interactive UI (gated on the same `app` module every other UI-shaped gap in this repository is). Unit-tested (`RepoContextScannerTest`, `IntentAnalyzerTest`, `FailureClassifierTest`, `MissingInformationAnalyzerTest`, `PromptComposerTest`, `PromptRegeneratorTest`, plus `RegeneratePromptCommandTest`/`MainTest` in `cli`) — see `docs/AUDIT_2026-09-05.md`'s dated addendum for the full test count and verification record. |
| core-agent.memory: Second Brain memory layer (2026-10-09; owner prompt "Second Brain Knowledge Graph & Universal Prompt Optimizer", Parts 1/4) | IMPLEMENTED (JVM slice; unit-tested only; no UI, no chat/agent wiring, no embeddings) | Layered over the existing `KnowledgeGraph` interface — **no second graph, database or context manager**. Memory fields (class, content, scope, origin, verification, sensitivity, confidence, pin, subject, summary, source, tags, retention) live in `Entity.properties` under a `mem.` prefix (`MemoryMetadata`), so the in-memory, JSON-file and Room (`core-knowledge-android`) stores hold them with no schema migration. `SensitiveContentClassifier` (pattern-based: credential-like content is rejected, personal data needs an explicit user save; findings never echo the matched text). `MemoryWriter` pipeline: validate → sensitivity → provenance (a `MODEL` origin can never exceed `MODEL_INFERRED`; only a `TOOL` origin can be `VERIFIED`) → duplicate detection (token Jaccard ≥ 0.9, same class+scope; a more-trusted duplicate reinforces the record) → conflict detection by `subject` (a less-trusted claim against a more-trusted one is returned as `Conflict` and nothing is written; an explicit user correction wins) → store → `FACT_SUPERSEDES` edge, with the superseded original kept. `MemoryAdmin`: inspect/list/pin/edit (re-checks sensitivity)/forget/forgetScope/JSON export, with an `onForgotten` hook for future indexes. `MemoryRetriever`: hybrid keyword + optional `SemanticScorer` + graph proximity + recency + confidence + reliability + pinning, configurable `RetrievalWeights`, hard scope filter (no all-scopes default), superseded/expired/secret excluded, hard token budget, progressive budgets, one-line item flattening and an untrusted-data heading. `ContextBudgetPlanner` (1024/3072/8192/16384/AUTO capped by the model window minus system/tools/prompt/output) and `TokenUsageTracker` (estimates and provider-reported counts kept in separate fields; cache-hit rate is `null` when no cache was consulted). **Not built:** embeddings/FTS index, Room-level full-text index, Second Brain and Prompt Studio UI, graph visualization, encryption at rest, a retrieval cache, a retrieval-quality benchmark. Duplicate/retrieval scans are O(n) over stored memories (unmeasured beyond small sizes). See the 2026-10-09 audit addendum. **As of 2026-10-09w/x, this is stale — candidate extraction and `ChatSession` read/write integration are now wired**: `core-llm.MemoryExtractionService` runs `LlmGraphExtractor` and feeds `MemoryWriter`, and `core-llm-factory.ChatSession` takes optional `memory`/`memoryWriter` parameters for read/write. **As of 2026-10-13, extracted relationships are also stored**, not dropped: `MemoryWriter.writeRelationship` remaps each extracted entity's id to its final stored (or deduplicated) id before writing the edge; see that dated audit addendum. |
| core-prompt-regen: quality, change summary, refusal diagnostics (2026-10-09; same owner prompt, Part 2) | IMPLEMENTED (JVM slice; heuristics, unit-tested only; no UI, not yet wired into `cli` or chat) | `PromptQualityEvaluator`: eight explainable 0–100 dimensions (clarity, completeness, technical specificity, internal consistency, provider compatibility, context efficiency, actionability, testability), each with named reasons and a standing disclaimer that scores are surface heuristics, not predictions of provider behaviour. `PromptChangeSummarizer`: compares original vs regenerated text and marks each detected requirement PRESERVED / CLARIFIED (close reword) / FLAGGED (no match found), plus ADDED lines — conservative token-overlap heuristics, not semantic equivalence. `RefusalDiagnostics`: separates AUTH_FAILURE / RATE_LIMITED / CONTEXT_OVERFLOW / UNSUPPORTED_FEATURE / API_ERROR / POLICY_REFUSAL / NEEDS_CLARIFICATION / SUCCESS from HTTP status and body text; suggestions never advise concealing intent or asserting unstated authorization. `RetryGuard`: attempt limit, user-approval requirement, and a block on resending a materially unchanged prompt after a non-transient failure; it decides, it never sends. **Not built:** the other regeneration modes in the owner prompt (Research, Agent, Token Saver, Provider Adaptation as separate modes — the existing `RegenerationOperation`s cover shorter/more-detailed/more-technical/adapt-for-target only), the 12 bundled dev templates with Second Brain provenance, Prompt Studio UI, `ChatSession` integration. |

**As of 2026-09-12 (continuation session), the "real, named follow-up work" item (1) above is closed:** `cli` now depends on `core-security`/`core-shell`/`core-root`/`core-build` and `buildSession()` builds a real `core-security.SecureToolExecutor` (via the `core-agent.ToolRunner` interface `DroidCommandSession` now accepts) instead of the plain `ToolExecutor`, with a new `ConsoleApprovalPrompt` (this repo's first console-based `ApprovalPrompt`, reading a `y`/`n` line from stdin) as the default, caller-injectable `approvalPrompt` parameter. Three real tools are now registered alongside `EchoTool`, each denied-by-default until explicitly configured or approved: `ShellTool` (`ProcessBuilderShellExecutor` with an empty `allowedExecutables` list unless the operator sets `DROIDCOMMAND_CLI_SHELL_ALLOWED_EXECUTABLES`, comma-separated — fail-closed by default rather than this CLI inventing an arbitrary "safe commands" list; `allowedWorkingDirectories` fixed to the process's own working directory); `RootTool` (`NullRootExecutor` — denied outright by `SecurityPolicy.rootEnabled = false` and `PermissionCategory.ROOT` not being in `grantedCategories`, before the approval prompt is ever reached, since no rooted device exists in any environment this CLI runs in); `BuildTool` (`MockBuildExecutor` — the same honest, non-executing placeholder `core-build`'s own doc comment already describes, not `core-build-local.LocalProcessBuildExecutor`, deliberately avoiding a new module dependency and a real subprocess-spawning path this slice doesn't need; workspace root defaults to the process's current working directory). `SecurityPolicy(grantedCategories = setOf(PermissionCategory.TERMINAL))` is the only category granted — `ShellTool`/`BuildTool` both declare `TERMINAL` (so they reach the approval step at all) while `ROOT` stays ungranted (so `RootTool` is denied at the category gate specifically). No `GrantStore`/`AuditLog` is wired: neither tool declares a `grantCapability`, and this CLI is one command per process invocation with no persistence across runs, so an in-memory audit log nobody ever reads back would be inert plumbing — named as a follow-up, not silently added. `EchoTool` (`NORMAL`) is unaffected — it stays in `SecurityPolicy`'s default `autoApprove` set, so it still runs with no prompt exactly as before. Unit-tested: `MainTest` gained 4 new cases (`run_shell_command` failing cleanly with no executable allow-listed even when approved; denied and never reaching the executor when approval is refused; `run_root_command` denied outright regardless of the approval prompt's answer; `build_project` failing cleanly and touching no filesystem when approval is refused) plus the existing tool-registration test extended to assert all four tool names. Manually smoke-tested via real process invocations (`./cli/build/install/cli/bin/cli`, built via `:cli:installDist` — `./gradlew :cli:run` does not forward stdin to the process, a Gradle `JavaExec` limitation unrelated to this code, so the installed-distribution binary was used instead to actually exercise the interactive prompt): `list-tools` now lists all four tools with real specs; `pilot run_shell_command executable=echo` approved still fails cleanly ("not in the allowed executable list", no process spawned) and denied fails with the authorization-denied message; `pilot run_root_command executable=id` denied outright with no prompt shown at all; `pilot build_project` denied cleanly; `pilot echo text=hello` still succeeds with no prompt. Full `./gradlew test ktlintCheck --continue` across all 18 modules: **BUILD SUCCESSFUL, 979 tests / 0 failures, 0 ktlint violations** (up from 975). **Not built in this slice, named rather than silently skipped:** no `core-build-local.LocalProcessBuildExecutor`/real compiler wiring; no `GrantStore`/`AuditLog` wiring; no interactive REPL (unchanged from this module's original scope — one command per process invocation).

**As of 2026-09-12 (continuation session), `build_project`'s `MockBuildExecutor` is replaced with the real `core-build-local.LocalProcessBuildExecutor`, closing that "not built" item above.** `cli` now depends on `core-build-local` too. `buildPipeline()` wraps `LocalProcessBuildExecutor` around the exact same `ProcessBuilderShellExecutor(shellSecurityPolicy())` `ShellTool` already uses — `run_shell_command` and `build_project` now share one allowlist (`DROIDCOMMAND_CLI_SHELL_ALLOWED_EXECUTABLES`) rather than this CLI inventing a second, separate "build allowlist," since a build command is, at the OS level, just another shell command. `buildRequestFromInput` threads `command.executable`/`command.args`/`artifact.paths` straight through from tool input to `BuildRequest.metadata` unchanged (`LocalProcessBuildExecutor` never invents a build command from `ProjectType`; with none supplied it fails via that class's own "No build command configured" message). **A real bug found and fixed during manual verification, not a hypothetical:** `buildRequestFromInput` previously defaulted `sourceDir` to the same working directory `buildPipeline()`'s `WorkspaceManager` creates its workspace under — since `WorkspaceManager.importSource` copies the source tree into a fresh subdirectory of the workspace root, defaulting source to that same root made the newly-created workspace subdirectory part of the very tree being copied into it, recursing until the OS refused with "File name too long." Reproduced with a real approved `build_project` invocation before being fixed. Fixed by making `sourceDir` a required input (no default), matching the exact same "never invent a dangerous/silent default" precedent `command.executable` already sets — `WorkspaceManager`/`BuildPipeline` themselves are unchanged and behave exactly as documented; the hazard was only in this CLI's own default, not in `core-build`. (The more general hazard — `WorkspaceManager`/`BuildPipeline` having no guard against a caller supplying a source path that nests with or equals its own workspace root — is a real, more general `core-build` risk affecting any caller, not just this CLI; out of scope for this CLI-wiring slice, named rather than silently patched over.) Re-verified manually after the fix: a real `sourceDir` distinct from the workspace root, with `command.executable=echo`, produces a genuine `BuildResult.Success` with a real workspace directory created and cleaned up, exit code 0; the same call with `sourceDir` omitted now fails cleanly with "Missing required input 'sourceDir'," no stack trace, no filesystem touched. Unit-tested: the existing `pilot build_project` denial test extended to also supply a `command.executable`, proving the approval gate still denies before ever reaching the real executor regardless of build-command input (deliberately not testing the approved/success path in `MainTest` itself — it creates a real workspace directory under the process's actual working directory; that path is what the manual verification above exercised instead, and `core-build`/`core-build-local`'s own test suites already cover `LocalProcessBuildExecutor`'s logic in temp directories). Full `./gradlew test ktlintCheck --continue`: **BUILD SUCCESSFUL, 1008 tests / 0 failures, 0 ktlint violations** (unchanged count from the `AdbRootExecutor` entry — no new automated test cases were added, only the existing one extended, per the reasoning above). |
| core-config: SecurityPolicyLoader | IMPLEMENTED | `SecurityPolicyLoader.kt`, unit-tested |
| core-config: a real, deployed configuration source (device settings UI, secure storage) | PLANNED | Only `EnvConfigSource`/`MapConfigSource`/`CompositeConfigSource` exist; no Android-backed source (e.g. EncryptedSharedPreferences) has been built |
| core-security: ExecutionRouter / DefaultExecutionRouter / RoutingDecision (CAP-012, Execution Router, first slice) | IMPLEMENTED (see deviation notes) | Added 2026-09-12 — `ExecutionRouter.kt`. `DefaultExecutionRouter.routeExecution` filters `availableTargets` to the requested `ExecutionTargetType`, then to ones declaring the requested `CapabilityId`, then to healthy ones, and picks the survivor with the lowest `PrivilegeLevel` ordinal (least-privilege-first, per P1.4's own "Router logic" list), pairing it with whatever `SecurityPolicyEnforcer.authorize` decides. **Three deliberate deviations from the roadmap prompt's literal shape, stated plainly:** (1) `routeExecution`'s fourth parameter is a real `ToolSpec`, not the prompt's own `toolId: String` — `SecurityPolicyEnforcer.authorize` (the only thing this router can consult for a `PolicyDecision`) requires a full `ToolSpec`, and no id-to-`ToolSpec` registry exists anywhere in this repository to resolve a plain string into one (that lookup is exactly what the still-MISSING Capability Manager, CAP-009, would provide) — a `toolId` parameter this method could not actually use would be dead weight, not a thinner-but-honest stand-in; (2) both interface methods are synchronous `fun`, not `suspend fun`, the same "no coroutines dependency anywhere in this chain" reasoning `AiProviderSelector` and `ExecutionTarget` (CAP-011) already document; (3) `routeExecution` returns `RoutingDecision` directly rather than the prompt's own `RoutingDecision?` — `RoutingDecision.NoSuitableTarget` already names "no target found" as its own case, so a nullable return type on top of it would let the identical condition be expressed two different ways. A `PolicyDecision.Deny` is still returned wrapped in `RoutingDecision.Route` naming the target that *would* have run it, per the prompt's own "return the target + required policy decision" wording — the caller decides whether to actually invoke `ExecutionTarget.execute` based on `RoutingDecision.Route.decision`. `verifyResult` combines `ExecutionResult.verified` (honestly `false` from every target in this repository today) with a routing-specific sanity check that the result's `target` matches the request's `targetType` — not independent state re-verification, which no target here performs. **Not built in this slice:** no `CapabilityManager`/registry (CAP-009, still MISSING) — target capability declarations are still caller-supplied, not populated from anything live; no second `ExecutionTarget` implementation to actually route between (CAP-011 shipped exactly one, `LocalProcessExecutionTarget`); no wiring of this router into any existing `Tool`/`SecureToolExecutor` call site — additive and reachable only by a caller that opts in. Unit-tested (`DefaultExecutionRouterTest`, 9 cases): no-target-of-requested-type, right-type-wrong-capability, capable-but-unhealthy, least-privilege selection among multiple viable targets, an unhealthy least-privileged target correctly skipped in favor of a healthy more-privileged one, `Allow`/`Deny`/`RequireApproval` decisions correctly threaded through from `SecurityPolicyEnforcer`, and `verifyResult`'s three truth-table cases (verified+matching, verified+mismatched target, unverified). |
| core-security: CapabilityState / CapabilityMetadata / CapabilityFilter / CapabilityRegistry / InMemoryCapabilityRegistry / CapabilityHealthChecker (CAP-009, Capability Manager, first slice) | IMPLEMENTED (in-memory only, no auto-reverify-on-access; see deviation notes) | Added 2026-09-12 — `CapabilityRegistry.kt`. `CapabilityState`'s 11 values and `CapabilityMetadata`'s fields are verbatim from the roadmap prompt's P1.1 section; `CapabilityFilter` is not defined by the prompt itself (the same "referenced but never defined" gap `ProviderPreferences`/`AllocatedContext` already hit elsewhere) and was designed as the minimal `state`/`providerId`/`riskTier` filter `CapabilityMetadata`'s own fields support, `null` meaning "don't filter on this" per `ProviderPreferences`' own convention. **Deliberate deviation from the prompt's own "re-verification logic"** ("on access, ... kick off an async re-verify; return current state immediately but tag it with staleness"): this registry does not auto-trigger a background re-verify from `getCapability`/`listCapabilities`, and does not tag a read with staleness — `CapabilityMetadata`'s own literal shape has no staleness field to carry that tag, and no module in this dependency chain has a general async/background-execution primitive (only the narrow bounded-wait pattern `TimeoutApprovalProvider` already uses for one blocking call). Instead, a new `CapabilityMetadata.isStale(reverifyIntervalMs, now)` extension function is exposed as a plain, composable check a caller can run against a read result to decide for itself whether to call `reverify` — the registry supplies the building block rather than imposing an async policy, matching `PersonaContextProvider`'s own "which persona is active" restraint. `reverify`/`CapabilityHealthChecker.verify` are synchronous `fun`, not `suspend fun` — the same "no coroutines dependency anywhere in this chain" reasoning `AiProviderSelector`/`ExecutionTarget`/`ExecutionRouter` already document. `InMemoryCapabilityRegistry`'s `healthChecker` constructor parameter is nullable (`null` default) rather than a `Null*` object: `CapabilityHealthChecker.verify`'s return type is a *required*, fully-populated `CapabilityMetadata` with no honest placeholder for `version`/`description` a null-object implementation could fabricate without misrepresenting real data (unlike `NullRootExecutor`, whose result type has a genuine "cannot do this" case) — `reverify` fails loudly with `IllegalStateException` instead when no `healthChecker` is configured. A separate, narrower `ai.droidcommand.root.RootProviderState` already exists in `core-root` (predating this type, added for the Magisk support work) and is deliberately left as-is rather than folded into `CapabilityState`: root-specific vocabulary a single provider needs today, versus the umbrella vocabulary a multi-provider registry needs — the same "distinct axis, not a competing model" relationship `RiskTier`/`SecurityLevel` already have. **Not built in this slice:** no persistence (in-memory only, unlike `JsonFileGrantStore`/`JsonFileAuditLog`); no real `CapabilityHealthChecker` implementation for any provider (e.g. a `MagiskCapabilityHealthChecker` wrapping `core-root.MagiskProvider`) — every test uses a scripted fake; no wiring into `ExecutionRouter`/any `Tool`. Unit-tested (`CapabilityMetadataIsStaleTest`, 4 cases; `InMemoryCapabilityRegistryTest`, 13 cases): never-verified/within-interval/at-boundary/past-interval staleness; get/register/upsert; list with no filter and with each filter field individually and combined; reverify on an unknown id, with no health checker configured, and with one configured (provider id threaded through, result stored); invalidate on an unknown id (no-op) and on a known one (clears `lastVerifiedAt` only). |
| core-security: KnownFleet / FleetMemberDescriptor / StaticFleetHealthChecker / PlannedFleetTool (room-fleet catalog) | IMPLEMENTED (catalog + honest stubs; no live control) | Added 2026-10-14 — `FleetCatalog.kt`. Maps the nine room-fleet members onto existing classes (`BOUND_COMPANION` / `EXTERNAL_NODE` / `TERMUX_IPC` / `HOST_PROCESS_TOOL`) without a parallel protocol. Wiring order: Pentest (when repo exists) → RootForge Messenger deepen → VictorSuite RUN_COMMAND → EDL companion APK → KYC last → File Manager (when their identity/default-off PR lands) → Keyboard (catalog only; direction open) → Mesh (catalog only; own signing keys) → Browser (catalog only; own signing keys). Constructor requires AIDL+`DependencyGuard` only on `BOUND_COMPANION` (Pentest, EDL) and forbids both on everyone else — RootForge/File Manager/Keyboard/Mesh/Browser Messenger is not that pair, and must never get a shared signing key. `StaticFleetHealthChecker` never returns `AVAILABLE` (none is LIVE): RootForge → `REQUIRES_CONFIGURATION`, VictorSuite → `REQUIRES_TERMUX`, Pentest/EDL/KYC/File Manager/Keyboard/Mesh/Browser → `REQUIRES_EXTERNAL_SERVICE`. Planned stubs `pentest_swarm_status` / `edl_commander_status` / `kyc_auditlab_status` / `filemanager_status` / `keyboard_status` / `mesh_status` / `browser_status` always `ToolResult.Failure`. RootForge live APK path on *their* main is already Messenger + shared JSON (`action ai.rootforge.os.action.BRIDGE`, `protocol_major` 1); this repo's `core-rootforge` still speaks SSH fallback only. File Manager (`Victorious93/VictorFiles`, `ai.victorious.filemanager`, action `ai.victorious.filemanager.action.BRIDGE`) is EXTERNAL_NODE **PLANNED** — their main already has the Messenger stub (`dca_required:false`); this repo does not bind it. Keyboard (`Victorious93/Victorious-Keyboard`, `com.victorious.keyboard`, planned action `com.victorious.keyboard.action.BRIDGE`) is EXTERNAL_NODE **PLANNED** — this repo does not bind it and never forwards typed text/keystrokes. Mesh (`Victorious93/victorious-mesh`, `com.victorious.mesh`, planned action `com.victorious.mesh.action.BRIDGE`) is EXTERNAL_NODE **PLANNED** — debug==release package, own signing keys; this repo does not bind it. Browser (`com.victorious.browser`, planned action `com.victorious.browser.action.BRIDGE`) is EXTERNAL_NODE **PLANNED** — own signing keys (release CI-only, [planned/unverified]); this repo does not bind it. CLI: `list-fleet`. `:app` Tools screen lists the nine plus HackerAI (ON DISK, package probe + pairing). See `docs/FLEET_CONTROL.md`. **2026-10-18:** each descriptor may carry `androidPackages` + `expectedSigningCertSha256` (controller-side node pin). Empty certs = `[Unknown]`. Mesh debug + own RELEASE certs are catalogued (`KnownNodeSigningCatalog.VICTORIOUS_MESH_DEBUG_SHA256` / `VICTORIOUS_MESH_RELEASE_SHA256`). Browser debug cert is catalogued (`KnownNodeSigningCatalog.VICTORIOUS_BROWSER_DEBUG_SHA256`). **2026-10-20m:** Victorious Flash (`com.victorious.flash.android`, action `com.victorious.flash.android.FLEET_BRIDGE`) is the 12th member — EXTERNAL_NODE **PLANNED**, debug cert enforced (`KnownNodeSigningCatalog.VICTORIOUS_FLASH_DEBUG_SHA256`); `gadget.expose` is DESTRUCTIVE (always confirmation_required + on-phone ERASE). Stub `victorious_flash_status`. |
| core-security + :app: FleetThemeClient (FLEET_THEME reader, schemaVersion 1) | IMPLEMENTED (JVM-tested parse/pin/fallback; Android query/observer/receiver ON DISK, never device-run) | Added 2026-10-27. Reader only of VictorLaunch's published theme (`content://com.victorious.launch.theme/current`, broadcast `com.victorious.launch.action.FLEET_THEME_CHANGED`). `core-security.FleetThemeClient` verifies the publisher is `KnownFleet.VICTOR_LAUNCH` (package + `expectedSigningCertSha256`; revoked `1B:06:A8:…` pin is not accepted), rejects `schemaVersion != 1` (keep current theme), and never invents colors (missing/invalid `palette.*` stay at `:app` `Color.kt` defaults). `SecurityException` → default theme + dismissible "Trust installed fleet share apps" hint. `:app` `AndroidFleetThemeClient` queries on start, registers a `ContentObserver`, and an exported `FleetThemeChangedReceiver` re-queries (extras ignored). No second theme picker; insert/update/delete are never called. [Certain] JVM tests. [Guessing] live provider/broadcast/Material You on a phone. |
| core-security: NodeSignatureVerifier / NodeSignatureGuard / KnownNodeSigningCatalog (controller-side node cert pin) | IMPLEMENTED (JVM-tested; Android observer ON DISK, never device-run) | Added 2026-10-18. Before bind/command, the controller compares the target package's installed signing-cert SHA-256 to catalogued expected value(s). Pure comparison in `core-security` (no Android types). Thin PackageManager adapter in `:app` / `core-companion`. Default `MissingExpectedCertPolicy.ALLOW` so `[Unknown]` members keep working; `DROIDCOMMAND_NODE_CERT_MISSING_EXPECTED=refuse` is fail-closed. Catalogue is **partial** (fail-closed only once complete). Enforceable: DCA / Mesh / Browser / Flash / VictorLaunch / Pentest / EDL / HackerAI / RootForge / Keyboard (not `.bench`) / VictorSuite debug certs, plus HackerAI firsthand-verified shared-fleet RELEASE `9E:A7:…`, VictorSuite's own RELEASE, and Mesh's own RELEASE `76:E9:…`. File-Manager debug is `[unstable/CI-secrets]` for **outbound** Messenger (documented, not in `expectedSigningCertSha256`). **Inbound CODE_ASSIST** enforces the same debug pin via `KnownNodeSigningCatalog.codeAssistCallerIdentities` (both `ai.victorious.filemanager` and `.debug`; RELEASE cert TBD — do not invent). VictorLaunch debug is catalogued and enforced (`KnownNodeSigningCatalog.VICTOR_LAUNCH_DEBUG_SHA256`; node PR #6 merged; previous `1B:06:A8:…` pin revoked). DCA/Pentest/EDL release `9E:A7:…` stays `[planned/unverified]`. Browser RELEASE is own-key `[planned/unverified]` (cert TBD). Victorious Flash debug is catalogued and enforced (`KnownNodeSigningCatalog.VICTORIOUS_FLASH_DEBUG_SHA256`; flash PR #18 merged). Flash RELEASE is TBD. Adds a check; does not replace DependencyGuard / signature permissions / Kali gates. See `docs/FLEET_CONTROL.md` and `COMPANION_PROTOCOL.md`. |
| app: CodeAssistActivity (inbound `ai.droidcommand.action.CODE_ASSIST`) | ON DISK — JVM contract tested; Activity/Compose never run on a device | Added 2026-10-28. File-Manager PHASE17 §1: exported Activity, `startActivityForResult`, extras `REQUEST_JSON` / `RESULT_JSON`. JVM-tested `core-security.CodeAssist` parses `v`/`task`/`fileName`/`language`/`code`/`instruction`/`prompt`/`truncated`, rejects `code` over 60 000 chars, serializes `ok`/`explanation`/`revisedCode`/`error`. Caller package + cert go through `NodeSignatureGuard` + `CodeAssist.callerVerifier()` (File-Manager debug SHA-256 `8C:1F:…:F2` only; unknown caller / mismatch / missing identity → `RESULT_CANCELED`). Consent screen is a real Allow/Deny tap; the model is not called before Allow. After Allow, `CloudPromptClient` or `ChatSession.sendLocal` using the chat screen's last provider/model (`chat_prefs`); one-shot, not written into stored chats. Deny / bad input / failed caller check → `RESULT_CANCELED`. Success or model error after Allow → `RESULT_OK` + PHASE17 JSON. TODO: File-Manager RELEASE cert (do not invent). Never device-run. |
| core-agent/core-security: PermissionCategory / ROOT_EQUIVALENT_CATEGORIES / SecurityPolicy.isCategoryGranted / EscalationTier / ToolSpec.permissionCategory (CAP-010, Policy & Permission Engine extension, wired into ToolSpec) | IMPLEMENTED (see deviation notes) | Added 2026-09-12 — `PermissionCategory.kt` plus one new optional constructor parameter on `SecurityPolicy`. `PermissionCategory`'s 13 values are verbatim from the roadmap prompt's P1.2 list (an earlier CAP-010 audit row above miscounted this as 12; corrected here rather than perpetuated). **Deliberate deviation from a literal reading of the prompt's own "extend the existing `SecurityLevel` enum" heading:** `SecurityLevel` itself is unchanged — `PermissionCategory` is a new, separate type. Folding 13 category values into the existing 3-value `SecurityLevel` (a confirmation-requirement axis every `ToolSpec`/`SecurityPolicyEnforcer.authorize` call site already depends on) would conflate two orthogonal concepts, the same "distinct axis, not a competing model" relationship `RiskTier`/`SecurityLevel` already have. The prompt's own "CRITICAL: Docker/container socket access is root-equivalent... Document this explicitly in the policy engine" instruction is made an executable gate, not just a comment: `ROOT_EQUIVALENT_CATEGORIES = {ROOT, CONTAINER}`, consulted by `SecurityPolicy.isCategoryGranted(category)`, which fails closed — `CONTAINER` (or `ROOT`) listed in `SecurityPolicy.grantedCategories` is still denied unless `rootEnabled` and a true `rootAvailable()` both hold. **This entry's own follow-up (2026-09-12, continuation session): `PermissionCategory` and `ROOT_EQUIVALENT_CATEGORIES` moved from `core-security` to `core-agent`** (alongside `SecurityLevel`/`Initiator`, which already lived there) — `core-security` depends on `core-agent`, not the reverse, and `ToolSpec` (`core-agent`) needed to reference the type directly, so the type declaration had to live on the `core-agent` side of that boundary; `isCategoryGranted` and `EscalationTier` stay in `core-security/PermissionCategory.kt`, now importing the moved type. `ToolSpec` gained `permissionCategory: PermissionCategory? = null` (`core-agent/Tool.kt`) — nullable, default `null`, so every existing tool definition across the codebase (`ShellTool`, `BuildTool`, `RootTool`, every `core-tools-android` device tool) is unaffected and none was touched. `SecurityPolicyEnforcer.authorize` now consults it as a fourth hard-`Deny` check (alongside root/permissions, before confirmation): a non-null `permissionCategory` the policy's `isCategoryGranted` refuses is denied outright, exactly like a missing `requiredPermissions` entry. `EscalationTier` (7 values, declaration order = the prompt's own preference order, lowest-privilege first) still captures the escalation sequence only; `TERMUX`'s "not a privilege tier, a separate execution environment" and `SHIZUKU`'s "requires ADB or root to bootstrap, it's the API surface not the grant" caveats from the prompt's own "Note" remain as doc comments, since a bare enum value can't express them. **Follow-up (2026-09-12, continuation session): every real tool in this repository now has a non-null `permissionCategory`.** All 38 real `ToolSpec` construction sites across `core-shell.ShellTool` (`TERMINAL`), `core-root.RootTool` (`ROOT`), `core-build.BuildTool` (`TERMINAL` — no dedicated "build" category exists in the roadmap prompt's 13-value list, and a build ultimately spawns an external compiler process via `core-build-local.LocalProcessBuildExecutor`, the same execution shape as `ShellTool`), `core-apk-lifecycle.ApkLifecycleTool` (`DEVICE_CONTROL`), and all 34 `core-tools-android` tools (`VIEW` for read-only queries; `NETWORK` for `GetNetworkStateTool` specifically; `FILES` for all six file tools including reads and directory listing, since `FILES` is its own named category rather than a `VIEW` subset; `AUTOMATION` for UI-level tap/swipe/type/press-key/find-and-tap actions; `DEVICE_CONTROL` for everything else that mutates or actuates a device feature — clipboard writes, launch/productivity/media/navigation/SMS/call tools — with a read counterpart, where one exists, assigned `VIEW` instead, e.g. `GetClipboardTool`/`VIEW` vs. `SetClipboardTool`/`DEVICE_CONTROL`, `ListContactsTool`/`VIEW` vs. `SendSmsTool`/`MakeCallTool`/`DEVICE_CONTROL`) were assigned a category by direct read-vs-write/domain judgment, since the roadmap prompt's P1.2 section gives only a bare 13-value list with no per-category definitions to mechanically apply. **Test fixtures updated to match, not just left to silently start failing:** 7 existing test files that construct a real tool against a real `SecurityPolicyEnforcer` with a bare `SecurityPolicy()` (`ShellToolSecureExecutorIntegrationTest`, `RootToolSecureExecutorIntegrationTest`, `RootToolGrantIntegrationTest`, `MagiskProviderSecureExecutorIntegrationTest`, `BuildToolSecureExecutorIntegrationTest`, `ApkLifecycleToolSecureExecutorIntegrationTest`, `DeviceToolSecureExecutorIntegrationTest`) would otherwise have started failing the moment their tool gained a non-null category, since `SecurityPolicy()`'s default `grantedCategories = emptySet()` would now deny outright before ever reaching the approval-flow behavior each test actually exists to prove — each was updated to grant the one category its tool now declares (two of `RootToolSecureExecutorIntegrationTest`'s five cases and one of `MagiskProviderSecureExecutorIntegrationTest`'s three needed no change, since they already deny earlier at the `requiresRoot` check, before the category check is ever reached). New/extended tests: `core-tools-android/ToolPermissionCategoryTest` (7 cases, new) asserts every remaining tool's category; `RootToolTest`, `ShellToolSecureExecutorIntegrationTest`, `BuildToolSecureExecutorIntegrationTest`, `ApkLifecycleToolSecureExecutorIntegrationTest`, and `DeviceToolSecureExecutorIntegrationTest` each gained one `permissionCategory` assertion alongside their existing spec-shape test. Unit-tested (`core-agent/PermissionCategoryTest`, 3 cases, moved verbatim from `core-security`; `core-security/PermissionCategoryPolicyTest.kt`'s `SecurityPolicyIsCategoryGrantedTest`, 7 cases, and `EscalationTierTest`, 3 cases, unchanged; `SecurityPolicyEnforcerTest` gained 6 cases in the prior entry): category count and root-equivalent-set correctness; granted/not-granted for an ordinary category; `CONTAINER`/`ROOT` denied when root disabled, denied when root enabled-but-unavailable, granted only when both the root gate and `grantedCategories` membership hold, and denied when the root gate holds but membership doesn't; escalation tier ordering and the `TERMUX`-before-`SHIZUKU`/`ROOT`-last invariants; a `null` `permissionCategory` tool unaffected by `grantedCategories`; a `FILES`-category tool denied when ungranted and allowed when granted; a `CONTAINER`-category tool denied despite being granted when root is disabled, and allowed when granted with root enabled and available; the category check confirmed to deny outright rather than merely require approval; every real tool's actual assigned category. **Not built in this follow-up:** no wiring of `EscalationTier` into any real escalation logic (P2's Shizuku/Termux/ADB targets still don't exist) — unrelated to this category-assignment slice and still correctly deferred. |
| core-security/core-config: ApprovalRequest and SecretsVault migrated to real CapabilityId/ExecutionTargetType | IMPLEMENTED | Added 2026-09-12, a follow-up named by both the CAP-013 and CAP-014 entries above once CAP-008 shipped the real types. `ApprovalRequest.targetType`/`capabilityId` (`core-security/ApprovalFlow.kt`) and `SecretsVault.putSecret`/`listSecretIds`'s `capabilityId` parameter (`core-config/SecretsVault.kt`) now take the real `ExecutionTargetType`/`CapabilityId` instead of a plain `String` stand-in. Both migrations were small and contained: `ApprovalRequest` is constructed only in `ApprovalFlowTest.kt` (not yet wired into `SecureToolExecutor`), and `SecretsVault` only in `SecretsVaultTest.kt` — `core-config` already depended on `core-security`, so no new module dependency was needed. `toolId` on `ApprovalRequest` stays `String`: it identifies a `Tool`, a distinct concept CAP-008 doesn't define a type for. No behavior changed — this is a type-safety migration only, verified by the full suite staying at 862 tests (no new tests needed; every existing case just now exercises the real types). |
| core-config: SecretsVault / InMemorySecretsVault / EnhancedConfigSource / VaultBackedConfigSource (CAP-013, first slice) | IMPLEMENTED (in-memory only; see deviation notes) | Added 2026-09-12 — `SecretsVault.kt`. `capabilityId` was originally plain `String` (the Capability Registry, CAP-008/CAP-009, was still MISSING) and has since been migrated to the real `CapabilityId`, per the 2026-09-12 follow-up entry below. The prompt's own `putSecret(secretId, value)` has no `capabilityId` parameter even though `listSecretIds(capabilityId)` needs one to filter by — resolved by giving `putSecret` an optional `capabilityId` (default `null`, excluded from every `listSecretIds` result) since put time is the only point a vault ever observes an owning capability at all. `InMemorySecretsVault` wires an optional `core-security.AuditLog` (additive, matching `SecureToolExecutor`'s own optional collaborators) and logs secret *use* — every `getSecret` call, found or not — plus revocation, naming only the secret id and owning capability, never the value; two new `AuditEventType` entries (`SECRET_ACCESSED`/`SECRET_REVOKED`) were added for this. `VaultBackedConfigSource` composes an existing `ConfigSource` with a `SecretsVault` per the prompt's own `EnhancedConfigSource` shape. **Not built in this slice:** persistence (no `JsonFileSecretsVault` yet, unlike `JsonFileGrantStore`/`JsonFileAuditLog`); wiring into `LlmConfigLoader`/`SecurityPolicyLoader` or any tool. Unit-tested (`SecretsVaultTest`, 12 cases): get/put/revoke round-trip, unknown-id lookup, no-op revoke of an unknown id, capability-scoped listing (including an unscoped secret never appearing), audit records on access (found and not-found) and revoke never containing the secret value, and `VaultBackedConfigSource` delegation. |
| Pilot Mode (end-to-end) | PARTIAL | `DroidCommandSession.runPilotInstruction` is implemented and tested against `core-tools-android`'s real `Tool` wrappers, but every one of them is backed by `NullDeviceController` — no real Android-backed `DeviceController` exists yet |
| Forge Mode (end-to-end) | PARTIAL | The objective loop itself (planning/tool-selection/execution/observation/bounded iteration) is implemented and tested; it has never run against a real LLM or a real device tool; core-build's pipeline/workspace scaffolding now exists but has no real BuildExecutor to actually compile anything |
| Mode switching (Pilot <-> Forge) | IMPLEMENTED | `DroidCommandSession.switchMode`, unit-tested for the idle case and for rejection during an active task. Mode also now genuinely scopes tool availability: `ToolSpec.allowedModes` (default: both) is enforced by `ToolExecutor.run` and filters what `ObjectiveEngine` offers its planner — a mode-restricted tool is neither invocable via the other mode's Pilot call nor ever presented to the other mode's planner. Added 2026-09-05 to close a gap `docs/AUDIT_2026-09-05.md` found: previously mode was a dispatch-shape/task-lifecycle switch only, with no capability difference. |
| Root capabilities | PARTIAL | `core-root`'s Tool/gate/policy wiring is implemented and tested end-to-end against `core-security`; no real root command has ever executed, since that requires a rooted test device this environment does not have |
| LLM integration | PARTIAL | The abstraction, the planner adapter, and two real HTTP-backed `LlmProvider`s (Anthropic-shaped and OpenAI-shaped) are all implemented and tested (each provider against a real local server, not a fake); neither has ever made a live call to a real provider endpoint, since this environment has no LLM credentials |
| APK build/install/test pipeline | PARTIAL | `core-build.BuildPipeline` now has real executors for JVM/NATIVE/GENERIC builds (`core-build-local.LocalProcessBuildExecutor`, proven against real `javac`) and for delegating to a remote build server (`core-build-remote.RemoteBuildExecutor`, proven against a real local test server) — the latter never refuses `ProjectType.ANDROID`, but has never been run against an actual build service, so no real Android APK has been produced by either executor; `core-apk-lifecycle.ApkLifecyclePipeline` still only has `NullApkLifecycleExecutor`, and installing/launching still needs a connected/emulated device this environment does not have |
| core-n8n: N8nServerUrl / N8nClient / N8nTool / N8nResultWords | IMPLEMENTED (JVM-tested; never run against a live n8n) | Added 2026-10-31. Self-hosted n8n only. HTTPS always; HTTP only for LAN / loopback / `.local` (warning). API key vault id `n8n.api.key` — never logged, never committed. List: `GET /api/v1/workflows` + `X-N8N-API-KEY`. Trigger: webhook POST, no API key on that call. AI tools `n8n_list_workflows` / `n8n_run_workflow` are SENSITIVE / NETWORK, always confirm, refuse while the Advanced gate is off (default). `:app` Advanced → n8n screen. See `docs/N8N.md`. |
| MCP integration (ROADMAP-123 / DP-001) | IMPLEMENTED | Added 2026-09-09 — `core-mcp.McpToolServer` wraps a `core-agent.ToolRegistry`/`ToolExecutor` and exposes every tool available to a fixed `mode`/`initiator` (default `Initiator.REMOTE`, the existing initiator-scoping category for an external caller) as a real MCP tool, using the official `io.modelcontextprotocol:kotlin-sdk-server` SDK rather than a hand-rolled protocol implementation. `runStdio()` runs it over real process stdin/stdout via `StdioServerTransport`. Proven end to end by `McpToolServerTest`, which drives a real `Client`/`Server` handshake over that same `StdioServerTransport`/`StdioClientTransport` pair wired through in-process pipes (not a mock, and deliberately not the SDK's own `ChannelTransport` test helper — that class is `@ExperimentalMcpApi` and was verified, directly, to race on a `tools/call` round trip under this SDK version): `tools/list` correctness (name/description/permissive input schema, and that an `Initiator.DEVICE_OWNER`-scoped tool is invisible to a `REMOTE`-scoped server), `tools/call` for all four `ToolResult` variants mapped through the same `describe()` this codebase already uses for `ObjectiveEngine`'s conversation context, and argument mapping. Adding this dependency required bumping the whole repository's Kotlin toolchain from 2.0.21 to 2.4.10 (Section 7b) — every other module's own status above is unaffected, confirmed by the full suite passing unchanged after the bump. **Updated 2026-10-07 (Kai integration, Foundation phase — see Section 9):** `executor` is now typed as `core-agent.ToolRunner` rather than the concrete `ToolExecutor` (a pure widening — `ToolExecutor` already implemented `ToolRunner`), so a caller can pass a `core-security.SecureToolExecutor` and get MCP-originated calls gated by its full policy/approval/grant/audit pipeline instead of only the bare mode/initiator checks. A JSON array/object argument is no longer dropped; it is re-serialized to its compact JSON text form and passed through (a compatibility adapter — the `Tool.execute(Map<String,String>)` contract itself is unchanged). `McpToolServerTest` grew from 8 to 10 tests covering both changes, including a real `SecureToolExecutor` driven end to end over the same stdio transport. **Added 2026-11-10: `McpToolClient` (the client half).** The reverse of the server — it connects *this* process to an external MCP server over the official `io.modelcontextprotocol:kotlin-sdk-client` SDK, lists that server's tools, and surfaces each as a `RemoteMcpTool` implementing `core-agent.Tool`, so the agent calls a remote tool exactly like a local one. **Fail-closed security:** every `RemoteMcpTool` is `SecurityLevel.SENSITIVE` (so `requiresConfirmation` defaults true) and is reached only through the same `SecureToolExecutor` policy/approval/grant/audit gate as any other tool — never a parallel trusted path — and each is namespaced (`mcp_<name>` by default) so a remote server can't shadow a built-in. The SDK is coroutine-based and keeps a live connection; a `Tool.execute` is synchronous, so the client holds the connection open on one dedicated thread (suspending on a close signal, never blocking it, so the SDK receive loop keeps running) while `listRemoteTools`/`call` issue requests with their own `runBlocking` from the caller thread and the shared `Client`'s internal state resolves them across threads. Proven by `McpToolClientTest` (5): a real `McpToolClient` drives a real in-process `McpToolServer` over the same piped `StdioServerTransport`/`StdioClientTransport` pair (server session on its own thread), covering namespacing + `SENSITIVE`, remote `tools/list`, `execute`→`Success`, failure→`Failure`, and argument forwarding. Honest first-slice scope: the transport is injected (works against any transport a caller builds, including stdio over a spawned process), but the client does **not** itself spawn/manage external server *processes*, exposes only MCP *tools* (not prompts/resources), maps arguments as a flat string map, and is not built for concurrent calls on one client — process launching, `cli` wiring, typed arguments, and prompts/resources are deliberate follow-ups. |

## 7. Environment constraints recorded for this implementation pass

Verified 2026-09-04 in this sandboxed session:
- JDK 21.0.10, Gradle 8.14.3, Kotlin 2.0.21 toolchain: present (see Section
  7b for the later project-wide bump to 2.4.10).
- `ANDROID_HOME`/`ANDROID_SDK_ROOT`: unset. No `adb`, `emulator`, `sdkmanager`,
  `avdmanager` on PATH. No `~/Android/Sdk` or `/opt/android-sdk`.
- Network reachability to `dl.google.com` and `maven.google.com` confirmed
  (HTTP 200/301), so an Android SDK *could* be provisioned in a session with
  time/disk budget for it — but no physical or emulated device exists here to
  install or launch an APK on regardless of SDK presence.
- No LLM provider credentials configured in this environment.
- No root-capable Android device attached.

## 7b. Kotlin toolchain: 2.0.21 -> 2.4.10 project-wide (2026-09-09)

Every module's `kotlin("jvm")`/`kotlin("plugin.serialization")` plugin
version moved from 2.0.21 to 2.4.10, root `build.gradle.kts` included. This
was required, not optional, to add `core-mcp`:

- `io.modelcontextprotocol:kotlin-sdk-server:0.15.0` (and its transitive
  `kotlinx-io`/`kotlinx-serialization`/Ktor jars) is published with Kotlin
  metadata newer than a 2.0.21 compiler can read — verified directly:
  `compileKotlin` against it under 2.0.21 fails with "Module was compiled
  with an incompatible version of Kotlin" across more than a dozen
  transitive jars, not just one.
- Gradle resolves a single version of a given plugin ID for the whole
  build; `core-mcp` cannot privately pin its own newer Kotlin version while
  every other module stays on 2.0.21 — attempting that fails with "the
  plugin is already on the classpath with a different version," confirmed
  directly as well.
- 2.4.10 was chosen (not a guess) because it's the exact Kotlin version the
  SDK's own samples (e.g. `samples/weather-stdio-server`) pin against this
  same SDK release, per its committed `gradle/libs.versions.toml`.

Verified safe: the full `./gradlew test --continue` (58 tasks, all 15
modules) and `./gradlew ktlintCheck` both passed unchanged after the bump,
before `core-mcp`'s own code was even written — i.e., the version change
alone regressed nothing. The bump did surface a small number of new,
harmless compiler warnings in existing modules ("Unnecessary non-null
assertion", "No cast needed") from 2.4.10's improved smart-casting;
left as-is (warnings, not failures, and out of scope for this change) but
worth a cheap cleanup pass in a future session.

These are session facts, not permanent project constraints — a developer
machine or CI runner with the Android SDK and a connected/emulated device
removes most of them. They are recorded here so that "PLANNED" status above
is auditable rather than asserted.

## 7c. CI: audit header-count guard (2026-09-28)

`.github/workflows/ci.yml` gains a new step — **"Check docs/AUDIT_2026-09-05.md
header count does not drop"** — that runs before the Gradle build on every push
to `main` and every pull request. It counts `^### ` headers in
`docs/AUDIT_2026-09-05.md` on the current commit and on its base (the base
branch for a PR; the previous commit for a push to `main`) and fails the build if
the count on the current commit is lower.

`actions/checkout` is bumped from the default shallow clone to `fetch-depth: 2`
so both the current commit and its immediate parent are available without an
additional fetch.

This closes the "three occurrences" gap named in `docs/AUDIT_2026-09-05.md`: all
three silent-drop instances (PRs #83, #89, #91) would have failed this check,
since each reduced the header count relative to its base branch. The check is
cheap (a single `grep -c` per side), has no false-positive risk for any PR that
correctly appends rather than overwrites, and lives in the same CI run that
already verifies tests and lint.

## 8. Companion APK modules (added 2026-09-29 — Phase 3 / Phase 4 / Phase 6)

These modules are part of the companion APK integration work. The two JVM
modules (`core-hackerai`, `core-pentest-swarm`) are in `settings.gradle.kts` and
verified by `./gradlew test`. The Android module (`core-companion`) is opt-in via
`includeAndroid=true` (same as `:app`) — it contains the AIDL contracts and
Android-SDK-dependent glue that only builds with an Android SDK.

| Component | Status | Notes |
|---|---|---|
| core-hackerai | IMPLEMENTED | JVM module. Kotlin port of HackerAI ETC's agent orchestration logic: `SubagentContracts`, `SecurityFindingResult`, `EvidenceReference`, `SkillCatalog` (loads bundled `strix-skill-catalog.generated.json`), `SkillRanker` (TF-IDF over skill name + description), `DoomLoopDetector` (warn at 3, halt at 5), `RuntimeRecovery` (`ProviderErrorCategory`, exponential backoff), `StepBudgetGate`, `DelegationBudget`, `AgentProfile`. `HackerAiTool` implements `Tool`; with no channel it still returns `ToolResult.Failure` ("not connected"). With a bound `HackerAiEnvelopeChannel` it dispatches frozen envelope v1.1 JSON through `HackerAiEnvelopeTransport` (`executeEnvelope` / one-shot `getTaskResult`). Destructive `actionRef`s stay `confirmation_required`. `:app` still registers the no-channel stub (AIDL bind is not started in that module). JVM-tested. |
| core-pentest-swarm | IMPLEMENTED | JVM module. `SwarmClient` (`JdkHttpTransport`-backed REST client for the Go binary at `http://127.0.0.1:18080`; sends `X-API-Key` header); `SwarmApiTypes` (`@Serializable` data classes matching the Go API); `ChainCatalog` / `PlaybookCatalog` (load bundled YAML catalogs compiled to JSON); `SwarmTool.*` (three `Tool` implementations: `pentest_swarm_scan`, `pentest_swarm_run_chain`, `pentest_swarm_run_playbook`); `SwarmCapabilityHealthChecker`. `SwarmClient.getCampaignStatus` added 2026-09-29. **Updated 2026-10-17:** local (in-process) `LocalKaliPlaybookRunner` + `KaliAuthorizedScanTool` run the `kali-authorized-scan` YAML playbook inside VictorSuite Kali via `core-termux` / `TermuxMetasploitExecutor`. Does **not** call `SwarmClient` or the Go companion. Safety gates (exact confirmation phrase, single-host, required `scope_file`, per-step ACTIVE/EXPLOIT approval) are mandatory. On-device msfconsole round-trip is UNVERIFIED. Fully unit-tested. |
| core-companion | IMPLEMENTED (opt-in Android library) | Android library module; in the `includeAndroid` block (same as `:app`). Contains the AIDL contract source of truth: `ICompanionService.aidl`, `IHackerAIService.aidl` (synced 2026-10-20u to HackerAI-Commander PR #23 / merge `e8d2bbcc`: additive `getTaskResult` + `executeEnvelope`), `IPentestSwarmService.aidl`, `CompanionCapabilityParcel.aidl`, plus EDL's `ai.edlcommander.companion.aidl` (`IEdlCompanion`, `CommandEnvelope`, `ResultEnvelope`) copied from EDL main. Kotlin glue: `CompanionCapabilityParcel.kt`, `CompanionDescriptor.kt`, `CompanionRegistry.kt`, `CompanionCapabilityHealthChecker.kt`, `CompanionTool.kt`. `CompanionTool` talks to `IHackerAIService` (the type `getHackerAiService()` returns) and dispatches via `HackerAiEnvelopeTransport` — it no longer casts the HackerAI binder to `ICompanionService`. `AndroidCompanionRegistry` binds EDL with action `ai.edlcommander.companion.BIND`. First AGP compile on the Fleet Orchestrator branch (`RiskTier.SENSITIVE` → `REVERSIBLE`; `buildFeatures.aidl`; parcelize plugin). Needs Android SDK; skipped by the default JVM build. |
| HackerAI companion APK | IMPLEMENTED (source only — NOT BUILD-VERIFIED) | `hackeraiETC/android/`. Standalone Android Gradle project. Package: `ai.hackerai.companion`. AIDL: `IHackerAIService.aidl` (copy of core-companion's). Bound service: `HackerAIBoundService`; permission: `ai.droidcommand.permission.BIND_HACKERAI`. Consumes `core-hackerai:0.1.0-SNAPSHOT` via `mavenLocal()`. JVM tests pass. |
| Pentest-Swarm companion APK | IMPLEMENTED (source only — NOT BUILD-VERIFIED) | `Pentest-Swarm-AI/android/`. Standalone Android Gradle project. Package: `ai.pentestswarm.companion`. Bundles Go binary as `res/raw/pentestswarm_<abi>` (gitignored; built by CI). AIDL: `IPentestSwarmService.aidl` (copy of core-companion's). Bound service: `PentestSwarmBoundService`; permission: `ai.droidcommand.permission.BIND_PENTESTSWARM`. Go process managed by `SwarmProcess` (per-session API key) + `SwarmForegroundService`. Consumes `core-pentest-swarm:0.1.0-SNAPSHOT` via `mavenLocal()`. JVM tests pass. |
| VictorSuite | COVERED BY `core-termux` — no new module | [`Victorious93/VictorSuite`](https://github.com/Victorious93/VictorSuite) (Termux/ZeroTermux-derived, GPL) still ships as `com.termux` on the live path. **Updated 2026-10-20t:** VictorSuite PR #51 (draft, pending Victorious) will rename `applicationId` to `com.victorious.suite`. DCA is ready behind `DROIDCOMMAND_VICTORSUITE_REPACKAGE` / `VictorSuiteRepackageFlag` (**default off**). Live default stays `com.termux` + `com.termux.RUN_COMMAND` until FO go-signal + bootstrap rebuild. Envelope extras `ai.droidcommand.REMOTE_ENVELOPE_JSON` / `REMOTE_RESPONSE_JSON` are unchanged either way. No new signing cert. Fleet dashboard **PENDING-REPACKAGE**. **Updated 2026-10-17:** on-device `:app` uses `ClientBackedTermuxExecutor` + `RUN_COMMAND_PENDING_INTENT`. **Updated 2026-10-20s:** controller-side `TermuxIpcTransport` against VictorSuite PR #48 `a6f4e2a`. Default sender unwired; no live privileged execution. Still PARTIAL / UNVERIFIED, not LIVE. Device config and Kali bootstrap: `docs/VICTORSUITE_KALI_RUN_COMMAND.md`. |

See `COMPANION_PROTOCOL.md` (repo root) for the companion AIDL protocol and
`docs/FLEET_CONTROL.md` for the nine-member room-fleet map. Bound companions
in that map: Pentest-Swarm (PLANNED envelope) and EDL-Commander (PLANNED;
`IEdlCompanion` AIDL copied under `ai.edlcommander.companion.aidl`, bind
action `ai.edlcommander.companion.BIND`, hub `uses-permission`
`ai.edlcommander.companion.permission.BIND_COMPANION`; Fleet orchestrator
does not auto-bind; never device-verified). KYC-AuditLab is a
host-process simulator slot; its companion APK `com.identityshield.companion`
is a `remote.command` EXTERNAL_NODE ([provisional/pending-stable-cert],
fail-open; PII never remote-allowed). RootForge is an EXTERNAL_NODE — live APK path on their
`main` is Messenger + shared JSON (`ai.rootforge.os.action.BRIDGE`,
`protocol_major` 1); SSH is fallback only. Victorious File Manager is a
second EXTERNAL_NODE (**PLANNED**): package `ai.victorious.filemanager`,
action `ai.victorious.filemanager.action.BRIDGE`; this repo does not bind
it. Victorious Keyboard is a third EXTERNAL_NODE (**PLANNED**): package
`com.victorious.keyboard`, planned action `com.victorious.keyboard.action.BRIDGE`;
this repo does not bind it and never forwards typed text or keystrokes.
Victorious Mesh is a fourth EXTERNAL_NODE (**PLANNED**): package
`com.victorious.mesh` (debug==release, no `applicationIdSuffix`), planned
action `com.victorious.mesh.action.BRIDGE`; this repo does not bind it.
Mesh keeps its own release key. Victorious Browser is a fifth EXTERNAL_NODE
(**PLANNED**): package `com.victorious.browser`, planned action
`com.victorious.browser.action.BRIDGE`; this repo does not bind it. Browser
keeps its own release key (CI-only; [planned/unverified]). Never
DependencyGuard, never a shared signing key. VictorSuite is TERMUX_IPC.

None of the companion APKs is built by this repository or lives in this
repository's source tree — each is its own independently-versioned,
independently-licensed project. HackerAI and Pentest-Swarm have client-side
JVM modules here (`core-hackerai`, `core-pentest-swarm`); EDL-Commander's
`IEdlCompanion` AIDL is copied here (package `ai.edlcommander.companion.aidl`)
and stays PLANNED / never device-bound. The fleet apps themselves are
out of scope for `./gradlew test` here, same as the Android `:app` module
and any other device-only component named PLANNED/BLOCKED elsewhere in
this doc. VictorSuite is the one fleet member with no dedicated bridge
module at all, by design — see its row above. RootForge is not a companion.

## 9. RootForge node client (added 2026-10-07 — RF-DCA-1)

`core-rootforge` is a JVM module wired into `settings.gradle.kts` and `cli`. It is **not** a
companion APK module and is outside Section 8's `DependencyGuard`/AIDL / shared-signing-key
model by design: RootForge OS is an independent product that DCA may optionally control.
Live APK path on *their* `main` is already Messenger + shared JSON
(`action ai.rootforge.os.action.BRIDGE`, `protocol_major` 1). This module still only
speaks the SSH fallback. The on-device Messenger client is `core-fleet-messenger` +
`:app`, off until a node is paired. Full record: `docs/ROOTFORGE_INTEGRATION.md` and
`docs/FLEET_CONTROL.md`.

| Component | Status | Notes |
|---|---|---|
| core-rootforge | IMPLEMENTED (passive operations only; SSH fallback) | Shared JSON envelope (`BridgeRequest`/`BridgeResponse`, protocol major 1) already matches their Messenger/API path. Transport here is still SSH only (`SshRootForgeTransport` / `ProcessRootForgeTransport`). `RootForgeNodeConfig` (pinned SSH host key, exact `node_id`), `RootForgeClient`, `RootForgeNodeRegistry` (exact-id lookup, no fail-over). JVM/CLI only. Never DependencyGuard. Unit tests plus a real-OpenSSH integration test (opt-in via `ROOTFORGE_IT_NODES_FILE`). **Updated 2026-10-19:** `RootForgeClient` now wraps all seven of RootForge's documented read/control bridge ops, not just two — `capabilities()`/`listDevices()`/`deviceInfo()`/`adbShell(command)`/`adbReboot(target)`/`fastbootReboot(target)`, each via `rootforge_capabilities` / `rootforge_list_devices` / `rootforge_device_info` / `rootforge_adb_shell` / `rootforge_adb_reboot` / `rootforge_fastboot_reboot` (all `SENSITIVE`, `REMOTE_CONTROL`). The four destructive ops (`fastboot.flash`/`slot.set`/`unlock`/`lock`) are deliberately still unwrapped — see the audit addendum. |
| core-fleet-messenger | IMPLEMENTED (JVM unit-tested; Android plumbing + pairing UI ON DISK, device-unverified) | On-device Messenger transport for any EXTERNAL_NODE. Envelope round-trip + validation (same order as `RootForgeClient`) + package+cert trust (`NodeTrustVerifier`) + pairing store. `FleetMessengerController` pairs only on an explicit call (observed package + single signer). Live allowlist: `*.capabilities.get` / `*.status`; `*.up` is fire-and-forget (`ReplyExpectation.ACK`) then poll `*.status`. Default-off: empty pairing store, no tool registered. Never AIDL / DependencyGuard / shared signing key. `:app` `AndroidMessengerChannel` binds `<pkg>.action.BRIDGE`, sends `what=1`/`request`, awaits `what=2`/`response`, pins `Message.sendingUid`. Tools → Fleet shows certs, pair/unpair, and live read-only buttons for a trusted pairing. **2026-11-21:** `ConnectedApps.kt` (pure JVM, tested) resolves one honest status per fleet app for Advanced → Connected apps; *Active* needs a trusted pairing plus a successful live status call. `:app` UI unbuilt here. |
| `cli` RootForge wiring | IMPLEMENTED | Opt-in via `DROIDCOMMAND_CLI_ROOTFORGE_NODES_FILE`; unset registers nothing. |
| core-flash | IMPLEMENTED (unit-tested; not run against real hardware) | Victorious Flash external node over the same protocol-major-1 envelope plus progress frames. `FlashNodeConfig` (`vf-<32hex>`, pinned SSH host key), `FlashNodeRegistry` (exact id), `FlashClient` (checks every frame for correlation, protocol and node id), `SshFlashTransport` (reuses `SshCommand` through `SshTarget`), seven tools (`SENSITIVE`, `REMOTE_CONTROL`, approval on every call). `flash_write_image` needs typed `confirm`. The node writes only through its pkexec helper. CLI opt-in: `DROIDCOMMAND_CLI_FLASH_NODES_FILE`. See `docs/FLASH_INTEGRATION.md`. |
| Build/job/artifact/terminal/flash operations | MISSING | Not exposed; see the doc's gates. |
| `ExecutionRouter` exact-node selection | MISSING | Not needed by the passive slice. |


## 10. Cloud coding session tunnel (2026-10-12)

| Component | Status | Notes |
|---|---|---|
| core-coding-session | IMPLEMENTED — local + loopback paired; no vendor cloud | `LocalCodingTunnel` walks one session plan → edit → report and says so in the text. It does not edit a repository or call a network. `PairedCodingTunnel` / `CodingTunnelPeer` carry that same session over `core-remote`'s `PairedConnection`. `FileCodingLog` reloads sessions via `Files.write(byte[])` (API 26), not `Files.writeString`. Unit tests include one real loopback paired socket. Cursor cloud agents, Codex, and any other vendor backend are not implemented. |
| core-skills | IMPLEMENTED (JVM, parse + registry slice) | Phase 5 `SKILL.md` loader, first slice (added 2026-11-09). `SkillManifestParser` parses a packaged skill doc — a `---`-delimited YAML-style frontmatter block (`name`/`description`/`tools`/`version`, inline or block list; unknown keys ignored, duplicate recognised keys rejected) plus the markdown instruction body — with no YAML dependency, returning `SkillParseResult.Success/Failure` (never a throw or a half-parse). `SkillRegistry` is an in-memory install/enable/disable/uninstall/list/search registry keyed by name, thread-safe. **Install never auto-enables** (a fresh skill starts disabled — "keep execution disabled for untrusted imports until approved"), and **enabling grants no capability**: `SkillManifest.declaredTools` is advisory metadata, so an enabled skill still reaches a tool only through the existing capability/policy/approval/grant stack. Standalone module (no project deps). **Added 2026-11-09b: `SkillDiscovery`** — walks a directory tree (`java.nio.file`) for `SKILL.md` files (file name configurable) and parses each, returning a `SkillDiscoveryReport(discovered, failures)`; one unreadable/malformed file is recorded as a failure, never thrown, so it can't hide the rest, and a missing root is a recoverable failure not an exception. Discovery only reads/parses — it installs nothing and enables nothing (a caller installs the results, which then start disabled like any install). **Added 2026-11-09c: `SkillStateStore`** — persists each skill's enabled/disabled decision by name (`FileSkillStateStore`, a lenient `name=enabled`-per-line file with atomic writes, plus `InMemorySkillStateStore`), so a user's approvals survive a restart. It stores only the enabled flags, not skill content (content comes back from `SkillDiscovery`); `SkillRegistry.enabledStateByName()`/`applyEnabledState()` snapshot and re-apply it. Re-applying never auto-enables a skill the store doesn't list, so a brand-new skill found on disk stays disabled until explicitly enabled — a persisted approval is re-applied, an unapproved skill is not. **Added 2026-11-09d: `SkillPromptAssembler`** — turns the *enabled* skills into one system-prompt-shaped string (mirroring `core-agent.Persona.contextContribution`), the piece that makes an enabled skill actually influence the model. Pure and dependency-free (takes `List<InstalledSkill>` → `String?`), so `core-skills` stays decoupled; a caller places the result into `ConversationContext.systemPrompt`. Only enabled skills contribute, contributing grants no tool (`declaredTools` is not consulted), and the block opens with a non-granting framing header so the model separates skill guidance from the user's request (prompt-injection hygiene). Tests: `SkillManifestParserTest` (11) + `SkillRegistryTest` (8) + `SkillDiscoveryTest` (7) + `SkillStateStoreTest` (8) + `SkillPromptAssemblerTest` (7), 0 failures. **Added 2026-11-09e: wired into `cli`.** `cli`'s `forge` command now calls `buildSkillSystemPrompt(configSource)` and passes the result as `ConversationContext.systemPrompt` to `runForgeObjective`. It reads a skills directory from `DROIDCOMMAND_SKILLS_DIR` (unset → null → the run is byte-for-byte unchanged for anyone who hasn't opted in), discovers every `SKILL.md`, installs them (disabled), applies the persisted enable-state from `DROIDCOMMAND_SKILLS_STATE_FILE` (default `<dir>/enabled-skills.txt`), and assembles only the enabled skills. The coupling is `cli` → `core-skills` (the composition root), leaving `core-agent`/`ObjectiveEngine` untouched. **Added 2026-11-09g: a `cli` `skills` subcommand** so a user manages skills without hand-editing `enabled-skills.txt`: `skills list` (discover + show each skill's enabled/disabled state), `skills enable <name>`, `skills disable <name>`. It reads the same `DROIDCOMMAND_SKILLS_DIR` + state file `forge` does; a shared internal `resolveSkillEnvironment(configSource)` now owns the discover → install (disabled) → re-apply-persisted-state pipeline (both `buildSkillSystemPrompt` and the new commands call it, so the pipeline lives in one place). The disabled-until-approved posture holds: `enable`/`disable` only flip the flag of a skill the discovery walk actually found and installed (enabling an unknown name is refused), and a state-file write merges onto the previously-loaded decisions so an entry for a skill not on disk this run is preserved rather than pruned. Tests: `SkillCommandsTest` (11). **Added 2026-11-09h: skill parameters (parse + bind primitive).** `SKILL.md` frontmatter gained an optional `parameters:` block — `- name | description | required\|optional | default` lines (compact, pipe-delimited, no YAML dependency), parsed into `SkillManifest.parameters: List<SkillParameter>` (slug-named, unique; a bare `- city` is a valid optional parameter; an invalid requiredness token, bad name, duplicate, or an inline value are each a `SkillParseResult.Failure`, never a half-parse). `SkillParameterBinder` fills them into the body: a pure `(SkillManifest, (name)->String?) → SkillBindResult` that single-pass-substitutes each `{{name}}` (inner whitespace tolerated) with the supplied value, else the `default`, else — for an optional parameter — the empty string; a *required* parameter with neither is reported as `MissingRequired(names)` rather than blanked, and an undeclared `{{...}}` is left verbatim. Single-pass, so an injected value is never re-expanded (order-independent). Declaring a parameter grants nothing (metadata, like `declaredTools`). Tests: `SkillManifestParserTest` (now 18, +7 parameter cases) + `SkillParameterBinderTest` (9). **Added 2026-11-10: parameter *values* wired through `cli`/`forge`.** `buildSkillSystemPrompt` now binds each enabled skill's parameters (`SkillParameterBinder`) before assembling the prompt: a `{{name}}` slot is filled from `DROIDCOMMAND_SKILL_<SKILL>_<PARAM>` (both names upper-cased, `.`/`-`→`_` for env-var compatibility; the mapping is non-injective — a named collision limitation), else the parameter's declared default, else (optional) empty. An enabled skill whose **required** parameter has neither a value nor a default is skipped for that run with a stderr note naming the exact keys to set — fail-safe, not a half-filled prompt — while other skills still contribute. A skill with no parameters binds to its body unchanged, so a non-parameter Forge run is byte-for-byte identical; `printUsage` documents the key scheme. Tests: `SkillWiringTest` (now 10, +5: value substitution, default fallback, required-missing skip keeps others, normalized-key read, and the key builder). The coupling stays `cli` → `core-skills`. **Added 2026-11-10c: `skills list` shows declared parameters.** Each listed skill now prints a `param` line per declared parameter — its name, `required`/`optional` (with default), description, and the exact `DROIDCOMMAND_SKILL_<SKILL>_<PARAM>` key to set (via `skillParameterConfigKey`) — so the listing is self-documenting about what to configure before a Forge run; a parameter-free skill prints none. Tests: `SkillCommandsTest` (now 13, +2). Remaining follow-up: a GUI (needs `:app`). (An MCP client now exists — see the MCP integration row — though `core-skills` does not yet consume it.) **Updated 2026-11-10d: that last sentence is stale.** PR #295 added `ai.droidcommand.skills.mcp` (`McpToolCatalog`, `McpBridgedTool`, `HttpMcpToolSource`) and wired it into the phone app (Advanced → Extra AI tools, helper-bot Chat). **MCP revocation is immediate (2026-11-10d):** `McpToolCatalog` asks servers for their tools outside its lock and stamps each refresh with a generation; `clear()` (MCP off) and `settingsChanged()` (a server turned off or removed) never wait for the network, unregister and revoke the affected tools at once, and make any refresh still waiting for a server stale, so a late answer registers nothing and reports nothing (`refresh { settings }` then starts over with the current settings). A revoked `McpBridgedTool` sends nothing, including when the owner approves a dialog that was open during the revocation; a call already on the network is not interrupted and its answer is returned. Tests: `McpRevocationTest` (8), real `HttpMcpToolSource` over a fake transport through `SecureToolExecutor` + `ScopedToolRunner`. The app glue (`McpToolsRuntime`, `McpServersViewModel`) compiles and the `:app` unit tests pass, but this path has not been run on a device. **Saved bot tools are tied to the server and tool the owner ticked (2026-11-10e, fix):** `McpServerConfig.instanceId` names one saved server entry (random for every server added; a server saved earlier reads as `pre-<id>`), and `McpToolBinding(serverInstance, remoteName)` is saved with each MCP tool a helper bot is allowed. `McpSelections.resolve` decides what a bot may use now: a different server added under the same label, or an older selection that could mean two tools, is never offered or callable and shows "Pick again" in Bot maker and Chat. In `McpToolCatalog` a tool name never changes its meaning while the app runs, and look-alike remote names get an order-independent longer name (`McpBridgedTool.longName`). Tests: `McpBotBindingTest` (14). Not run on a device. **Local skill file import (2026-12-14):** `ai.droidcommand.skills.importing.SkillPackageImporter` parses a `SKILL.md` or a zip of one plus plain-text references (traversal/symlink/nested-zip/size caps; scripts flagged inert and never executed; `tools`/`allowed-tools` info-only). Phone Advanced → Skill files can pick a local file through Storage Access Framework, show a preview, and store nothing until **Add skill**. Gate `skillFileImportEnabled` (default off; settings restore forces off). JVM-tested; never run on a device. |
| `:app` coding screen | ON DISK — not assembled here | Tools → Cloud coding, plus a Settings choice of on-device vs paired. Paired is persisted and refuses to start, because the app does not open a socket. No Android SDK in the session that added it. |

## 11. On-device markdown vault (added 2026-10-12)

`core-notes` is a JVM module. The app keeps one vault under its files directory (`notes-vault`) or a user-picked SAF folder of plain `.md` files. Advanced → Brain (and Extra tools → Brain) opens it. Chat can retrieve matching notes and save a chat or fact only when the Kai `brainEnabled` gate is on (Brain screen: "AI can read and write these notes", default OFF), and only after a confirm. Built from scratch — no third-party notes-app code or branding in the UI.

| Component | Status | Notes |
|---|---|---|
| `NoteVault` / `VaultStorage` | IMPLEMENTED (JVM) | Folders and `.md` notes. Paths that leave the vault, absolute paths, and names starting with `.` are refused. `.plugins` is created and hidden from the folder list. Read/write uses `Path.readText`/`writeText` (API 26 streams), not `Files.readString`/`writeString` (Java 11 / Android API 33) — those crash Notes on minSdk 28. `PathVaultStorage` is the tested backend; `SafVaultStorage` (`:app`) is ON DISK for a picked folder. |
| `NoteParser` / `NoteIndex` / `Bm25Search` / `BrainLibrarian` | IMPLEMENTED (JVM) | Frontmatter, `#tags`, `[[wikilinks]]`, backlinks, BM25 search, retrieve-as-context, draft-then-commit save. Drafts do not write. Embeddings are not in this slice. |
| `FileTree` | IMPLEMENTED (JVM) | Recursive vault listing. Folders expand/collapse; hidden names stay omitted. |
| `NoteGraph` | IMPLEMENTED (JVM) | Nodes + directed `[[wikilink]]` edges from `NoteIndexSnapshot`. Circular layout + hit-test; no force simulation. |
| `DailyNotes` | IMPLEMENTED (JVM) | `Daily/yyyy-MM-dd.md` with title + `daily` tag. Clock is injectable. |
| Markdown preview | IMPLEMENTED (JVM) | Headings, bullets, fenced code, and paragraphs. `[[wikilinks]]` in preview show the alias/target. Tables, images, and HTML stay as text. |
| `PluginStore` | IMPLEMENTED (JVM, data only) | A plugin is a text manifest (`id`, `name`, `prefix`, `suffix`, literal `replace` lines). Install always stores it disabled. Enable, disable, and remove are explicit. Enabled plugins run in id order as `String.replace`, then prefix and suffix. No classes, dex, or JavaScript are loaded. A fresh vault has zero plugins. No third-party plugin runtime is bundled. |
| `:app` Brain screen | ON DISK | File tree, search, editor + preview, tags, backlinks, simple graph, Today, SAF folder picker, AI read/write switch (OFF). Not launched on a device in the session that added it. |
| Chat retrieve / confirm-save | IMPLEMENTED (JVM session) / ON DISK (UI) | `ChatSession.brain` injects librarian context on the user turn when the gate is on. Save is a confirm dialog; cancel writes nothing. |
| `AssistantCapability.BRAIN` | IMPLEMENTED — JVM-tested | Tenth Kai gate, default OFF. The Brain-screen switch and the Advanced Brain row both set this one flag. The other nine stay read-only off. |
| Executable plugin code | PLANNED | Absent. The current sandbox is that a plugin is data, not code. |

## 12. App shell gaps closed on disk (2026-10-13)

These are existing screens and stores, not new product areas. The Compose screens were not assembled in the session that added them (no Android SDK).

| Component | Status | Notes |
|---|---|---|
| Saved chats | IMPLEMENTED (JVM) / ON DISK (UI) | `ChatSession.open` switches conversations and leaves the previous one stored. Chat → Library lists them, opens one, and deletes one. New chat no longer deletes the current transcript. |
| Skills and templates | ON DISK | Chat → Library uses the existing Room template stores (`TemplateStores`). Bundled items are seeded. A template fills the message box. A skill is sent as system text and is not stored in the transcript. User-written templates and skills can be saved and deleted; built-ins cannot be deleted. |
| Plan history | IMPLEMENTED (JVM) / wired in `:app` | `PlanHistoryFile` keeps finished runs. A run still in progress is not written, so a process death drops it. Load/save uses `Files.readAllBytes`/`Files.write(byte[])` so Forge history does not crash on API 28. |
| Device-tool backends | PARTIAL | Android Termux/Metasploit use `ClientBackedTermuxExecutor` / `TermuxMetasploitExecutor` (`RUN_COMMAND_PENDING_INTENT`). On-device nmap/msfconsole round-trip is **UNVERIFIED**. Root stays `NullRootExecutor`. SET stays `NullSetExecutor`. CLI stays `Null*` unless `DROIDCOMMAND_CLI_ADB=1`. |
| Fleet dashboard | ON DISK (UI) / JVM-tested row mapping — NOT RUN ON A DEVICE | **Updated 2026-10-31:** Fleet is a primary tab (`Routes.FLEET` = `fleet`). Owner-facing cards use Connected / Installed, tap to pair / Not installed / Blocked + fix (`FleetUserCopy`, JVM-tested). Pair is a step-by-step confirm that still calls `FleetMessengerController.pair`. Test connection probes companions or `refreshStatus`. Short help per app. Internal words stay off the screen. Refresh path, cert gating, default-off external control, and the 13/4 inbound list are unchanged. Never run on a phone. |
| Fleet status | ON DISK (UI) / JVM-tested catalog + pairing controller | Tools → Pair and manage nodes (`Routes.FLEET_PAIRING`) lists HackerAI plus the fourteen `KnownFleet` members (Mesh, Browser, VictorSMS, VictorSpoof, Victorious Flash, VictorLaunch, and VictorMindMap included). Companions stay PackageManager-probe only. EXTERNAL_NODE rows (RootForge `ai.rootforge.os`, File Manager, Keyboard, Mesh `com.victorious.mesh`, Browser `com.victorious.browser`, VictorSMS `com.victorious.sms`, VictorSpoof `com.victorious.spoof`, Victorious Flash `com.victorious.flash.android`, VictorLaunch `com.victorious.launch`, VictorMindMap `com.victorious.mindmap`, KYC companion `com.identityshield.companion`) show install + observed signing-cert SHA-256; pairing is an explicit confirm into `SharedPreferencesPairedNodeStore`. A trusted pairing can run read-only Messenger `*.capabilities.get` / `*.status` (RootForge/Mesh also `*.up` then poll). No member is LIVE. No tool registered. `:core-companion` is in the `includeAndroid` block for the Fleet Orchestrator, not for this probe UI. |
| Remote Control Settings | ON DISK (UI) / JVM-tested core — NOT RUN ON A DEVICE | Settings → Remote Control (`RemoteControlSettingsSection` / `RemoteControlViewModel`). External-control switch (OFF default), pairings, mappings, targets, macros (dry-run), status tray (mesh/VPN/browser/SMS/health; frozen `docs/specs/STATUS_TRAY.md`), versioned local backup of macros+mappings+pairings (frozen cross-app envelope `docs/specs/UNIFIED_BACKUP.md`). Advanced → Status and backup also has a **separate** settings backup (feature switches; SAF; not the macros file). Help/Manual screen (`Routes.HELP`) shows `RemoteControlManual` / `docs/MANUAL.md`. Match/Run go through `RemoteCommandDispatcher` then `SecureToolExecutor`; live wipe/power-off/lock/RustDesk are stubs. Spec: `docs/specs/REMOTE_CONTROL.md`. |
| Fleet Orchestrator | ON DISK (UI) / JVM-tested model — NOT RUN ON A DEVICE | Tools → Open Fleet Orchestrator (`Routes.FLEET_ORCHESTRATOR`), next to the read-only Fleet screen. One row per `FleetCatalog` member: connection class, reachable/offline/unknown dot, last command + result + time. The node-state model, control policy, `FleetCommandTool` and `FleetOrchestrator` are in `core-security` (`FleetNodeState.kt`, `FleetOrchestrator.kt`, JVM-tested). Two tiers: *Check status* is read-only and skips approval; *Send command* always goes through `SecureToolExecutor` → `ComposeApprovalPrompt`. Interactive today: HackerAI and Pentest-Swarm status checks only (existing `core-companion` registry + health checker). A companion command needs `ICompanionService` on the bound service, and the HackerAI/Pentest APK sources implement only their domain AIDL, so the command button stays disabled with that reason. **Updated 2026-10-19:** RootForge, File Manager, Keyboard, Mesh, Browser are no longer stuck on `UnwiredMessengerTransport`'s honest-stub refusal — `orchestrator messengerTransportWired` is now `true`, and the EXTERNAL_NODE transport is `MessengerFleetTransport` (`app/src/main/kotlin/.../app/fleet/MessengerFleetTransport.kt`), a thin node-agnostic adapter from `core-security.FleetNodeTransport` onto the real, already-tested `core-fleet-messenger.PairedNodeGateway` — the same Messenger pairing/bridge #222 built for the Fleet status screen, now reused rather than duplicated. An unpaired node still reports "pairing required" (`FleetReachability.UNKNOWN`), never a fabricated reachable state; *Check status* must still succeed (REACHABLE + a command channel) before *Send command* is enabled, exactly like the bound-companion rows already work. VictorSuite/Termux ("no runner yet" on this screen: `termuxRunnerWired` is false and `TermuxFleetTransport` has no command channel; `:app` TermuxTool/Metasploit/Kali use `ClientBackedTermuxExecutor` from #216, outside this screen). Planned: EDL-Commander, KYC-AuditLab. State is in memory only. `:core-companion` is now in the `includeAndroid` block and `:app` depends on it. `MessengerFleetTransport` is JVM-unit-tested with a fake `ExternalNodeTransport` (`MessengerFleetTransportTest`); like every other `:app` change, it has not been compiled or run in this environment (no Android SDK) and has never reached a real paired phone. |

## 13. Room fleet catalog (added 2026-10-14)

`core-security.KnownFleet` is the JVM catalog for Victorious's fourteen room-fleet
members (VictorSMS added 2026-10-20b; VictorSpoof added 2026-10-20c; Victorious Flash added 2026-10-20m; VictorLaunch added 2026-10-20n). It reuses `CapabilityRegistry` / `Tool` rather than adding a
parallel bind system. Full map: `docs/FLEET_CONTROL.md`. The `:app`
`FleetStatus` probe (PR #206) is the install-state UI over that catalog
plus HackerAI.

| Member | Class | Status | Notes |
|---|---|---|---|
| Pentest-Swarm-AI | BOUND_COMPANION | PLANNED | Awaiting base repo / one command-envelope service. Stub `pentest_swarm_status`. Older REST/AIDL copies in this repo are not LIVE. |
| RootForge OS | EXTERNAL_NODE | PARTIAL | First P1 candidate. Hub Messenger client is live (`MessengerFleetTransport`); **hardware proof pending**. Live APK path on their main is Messenger + JSON (`ai.rootforge.os.action.BRIDGE`). `cli` still speaks SSH fallback only. Never DependencyGuard, never a shared signing key. File Manager stays PLANNED. |
| VictorSuite | TERMUX_IPC | PARTIAL (**PENDING-REPACKAGE** — pending package rename / not yet switched) | Live default remains `core-termux` / `com.termux` + `com.termux.RUN_COMMAND`. Pending `com.victorious.suite` identity (VictorSuite PR #51 draft) is behind `DROIDCOMMAND_VICTORSUITE_REPACKAGE` (default off). Controller-side `TermuxIpcTransport` (REMOTE_ENVELOPE_JSON / REMOTE_RESPONSE_JSON unchanged either way). Node: VictorSuite PR #48 `a6f4e2a`. Destructive + `config.import` apply always `confirmation_required`. Never AIDL. Do not invent a signing cert. Gated on their PR #15. |
| EDL-Commander | BOUND_COMPANION | PLANNED | Repo `Victorious93/EDL-Commander`. Package `ai.edlcommander.companion`. Stub `edl_commander_status`. AIDL `IEdlCompanion` copied; bind action `ai.edlcommander.companion.BIND`; hub `uses-permission` `ai.edlcommander.companion.permission.BIND_COMPANION`. DEBUG cert pin unchanged. Orchestrator does not auto-bind. Owns Sahara/Firehose. Do not mark host-tool-only. |
| KYC-AuditLab | HOST_PROCESS_TOOL (simulator) + companion EXTERNAL_NODE (`remote.command`) | PLANNED | `kyc_auditlab_status` stub. Simulator, localhost only. Hub must not call `/scope` admin. Companion APK `com.identityshield.companion` is a `remote.command` EXTERNAL_NODE **[provisional/pending-stable-cert]**. Active fail-open debug SHA-256 `6F:46:…:2D:4D` documented, **not enforced** (per-machine default debug.keystore). Pending permanent `22:4F:…:44:1D` (committed debug keystore, KYC PR #29 unmerged) recorded, **not enforced**; swap once #29 merges. `remote.command` OFF-by-default. All PII ops `remoteAllowed:false`; controller never remote-allows them. Isolated from destructive paths. Never AIDL. |
| Victorious File Manager | EXTERNAL_NODE | PARTIAL | Repo `Victorious93/VictorFiles`. Package `ai.victorious.filemanager`. Messenger action `ai.victorious.filemanager.action.BRIDGE` (`protocol_major` 1) — **2026-10-31: confirmed on their main as a real bridge** (`FileManagerBridgeService` + `BridgeExecutor`, external-control-off-by-default, `Message.sendingUid` caller identity), not the stub this row used to describe. `filemanager_status` / `filemanager_capabilities` are now real tools in the new `core-fleet-tools` module (`FileManagerStatusTool`/`FileManagerCapabilitiesTool`, `FleetMessengerController`-backed, unit-tested with fakes); `:app` wiring is written but not build-verified here (no Android SDK). No device pairing/run recorded yet. Never DependencyGuard, never a shared signing key, never `KnownCompanions`. Inbound CODE_ASSIST (`ai.droidcommand.action.CODE_ASSIST`) is a separate exported Activity on this app — see the CodeAssistActivity row. |
| Victorious Keyboard | EXTERNAL_NODE | PLANNED | Repo `Victorious93/Victorious-Keyboard`. Package `com.victorious.keyboard` (debug `.debug`, benchmark `.bench`). Messenger action `com.victorious.keyboard.action.BRIDGE` is on peer main (`KeyboardBridgeService`; `protocol_major` 1, `dca_required:false`). Stub `keyboard_status`. Hub does not start the client unless this node is paired. Never DependencyGuard, never a shared signing key, never `KnownCompanions`, never a `BIND_*` permission. Never forwards typed text or keystrokes. Direction (hub query vs keyboard slash-commands) is undecided by Victorious. |
| Victorious Mesh | EXTERNAL_NODE | PARTIAL | Repo `Victorious93/victorious-mesh`. Package `com.victorious.mesh` (debug==release, no `applicationIdSuffix`). Messenger action `com.victorious.mesh.action.BRIDGE` — **2026-10-31: confirmed on their main as a real bridge** (`FleetBridgeService`), not the stub this row used to describe. `mesh_capabilities` / `mesh_status` / `mesh_up` are now real tools in `core-fleet-tools` (`MeshCapabilitiesTool`/`MeshStatusTool`/`MeshUpTool`, `FleetMessengerController`-backed, unit-tested with fakes); `mesh_down`/`mesh_get_ip` remain NOT implemented — `ExternalNodeCatalog.MESH` only models capabilities/status/one `*.up` op, and widening that is a separate follow-up. `:app` wiring is written but not build-verified here (no Android SDK). No device pairing/run recorded yet. Never DependencyGuard, never a shared signing key, never `KnownCompanions`. Mesh keeps its own release key. Controller-side DEBUG + own RELEASE certs are catalogued (`KnownNodeSigningCatalog.VICTORIOUS_MESH_DEBUG_SHA256` / `VICTORIOUS_MESH_RELEASE_SHA256`). External control default OFF. Node-id prefix `^mesh-[0-9a-f]{32}$`. |
| Victorious Browser | EXTERNAL_NODE | PARTIAL | Repo `Victorious93/victorious-browser`. Package `com.victorious.browser` (no `.debug` suffix). Messenger action `com.victorious.browser.action.BRIDGE` is on peer main (what=1 request / what=2 response). Frozen v1 page ops (`1cd781ba`): owner-granted `browser.tab.list` / `browser.page.read` / `navigate` / `scroll` / `back`; approval-gated `browser.page.click` / `type` / `submit` (`requires_confirm`, never auto-confirmed; page text is `untrustedContent`). Exposed through `COMPANION_EXEC` (`BrowserPageTools`, `Initiator.REMOTE`). Stub `browser_status` remains. Hub does not start the client unless this node is paired. JVM-tested; never run on a device. Never DependencyGuard, never a shared signing key, never `KnownCompanions`. Browser keeps its own release key (CI-only; [planned/unverified]). External control default OFF. Caller identity = `Message.sendingUid`. Node-id prefix `^browser-[0-9a-f]{32}$`. Debug cert SHA-256 `2D:5D:9E:8B:53:8E:78:51:3D:B5:41:F4:DF:FD:67:BE:27:FF:EC:3F:37:EB:1A:D4:8D:77:83:AE:59:27:C3:E1`. Controller-side DEBUG cert is catalogued (`KnownNodeSigningCatalog.VICTORIOUS_BROWSER_DEBUG_SHA256`). |
| VictorSMS | EXTERNAL_NODE | PLANNED | Package `com.victorious.sms` (debug==release). Messenger action `com.victorious.sms.action.BRIDGE`. **[planned/pending-merge]**. `remote.command` target registry / pairing-table row alongside VictorSpoof. Inbound op `sms.remote_command.forward` + nested `auth` + informational `trigger{}` (delivery, not authorization). Isolated from destructive paths (forwarded commandId still classified independently). Debug SHA-256 `BA:81:F5:…:D1:7A` (alias `androiddebugkey`) documented, **not enforced** (`expectedSigningCertSha256` empty, fail-open). Release cert TBD. Stub `victorsms_status`. Never DependencyGuard. SMS whitelist/code word live in VictorSMS; DCA owns commandId→action. Node-id prefix `^victorsms-[0-9a-f]{32}$`. |
| VictorSpoof | EXTERNAL_NODE | PLANNED | Package `com.victorious.spoof`. Planned action `com.victorious.spoof.action.BRIDGE`. Novelty/prank caller-ID. Isolated from wipe/power-off/lock/flash/bootloader. Certs TBD (empty list, fail-open). Stub `victorspoof_status`. Never DependencyGuard. |
| Victorious Flash | EXTERNAL_NODE | PLANNED | Repo `Victorious93/victorious-flash`. Package `com.victorious.flash.android`. Messenger action `com.victorious.flash.android.FLEET_BRIDGE` (exported service; what=1 JSON + `replyTo`, reply what=2). Stub `victorious_flash_status`. This repo does not bind it. Never DependencyGuard, never a shared signing key, never `KnownCompanions`. Node-id prefix `^vfa-[0-9a-f]{32}$`. Read ops `status.get` / `capabilities.get`. `gadget.expose` is DESTRUCTIVE (always `confirmation_required` + on-phone ERASE). Debug cert SHA-256 `2C:52:0F:7A:A4:BE:72:6D:EB:F9:18:3D:04:3D:56:C5:58:E5:67:F7:77:BD:10:BE:3C:98:86:38:1C:6A:F6:ED` is catalogued and **enforced** (`KnownNodeSigningCatalog.VICTORIOUS_FLASH_DEBUG_SHA256`; flash PR #18 merged). Release cert TBD. Distinct from the Linux SSH `core-flash` node (`vf-` prefix). |
| VictorLaunch | EXTERNAL_NODE | PLANNED | Package `com.victorious.launch`. Messenger action `com.victorious.launch.action.BRIDGE` is on peer main (what=1 request / what=2 reply, `protocol_major` 1). Stub `victorlaunch_status`. Hub does not start the client unless this node is paired. Never DependencyGuard, never a shared signing key, never `KnownCompanions`. Status-tray consumer **and** bridge node. `config.export`/`config.import`. Envelope v1.1; ACTION OPS OFF BY DEFAULT (external control default OFF). MANUAL + in-app Help. Node-id prefix `^victorlaunch-[0-9a-f]{32}$`. Caller identity = `Message.sendingUid`. Debug SHA-256 `B9:9A:AF:E2:C1:41:8B:5D:64:AA:0D:4B:AC:61:FC:F7:A7:BA:81:44:35:E0:EF:89:E8:AA:55:BE:56:4E:4A:69` is catalogued and **enforced** (`KnownNodeSigningCatalog.VICTOR_LAUNCH_DEBUG_SHA256`; victorlaunch PR #6 merged; rotated key in CI secrets only). Previous `1B:06:A8:…:BA:CA` pin is revoked. Release cert TBD. |


## 14. `:app` review fixes and the Android check gate (added 2026-10-15)

A review of `:app` at `a77a06f` (source, a locally built x86_64 debug APK, unit tests, ktlint, Android Lint) produced the changes below.
The full record, including what was found and not changed, is the 2026-10-15 entry in `docs/AUDIT_2026-09-05.md`. Nothing here has run on a
physical device.

| Component | Status | Notes |
|---|---|---|
| `.github/workflows/android-checks.yml` | IMPLEMENTED — first Actions run not observed | `-PincludeAndroid=true testDebugUnitTest ktlintCheck --continue`, with the transient-429 retry loop of the other Android workflows. Needs only the pinned llama.cpp fetch, not the native compile. Before it, no workflow ran any `:app` unit test, `:app` ktlint or Android-module test. Lint is not gated (`:app:lintDebug` pulls in the CMake build). |
| Edge-to-edge window | ON DISK — compiled, manifest verified in the built APK | `MainActivity.enableEdgeToEdge`; `ModeSwitcher` pads for status bar and cutout; the NavHost content consumes the bar insets, then `imePadding`; `windowSoftInputMode=adjustResize`; dark `Theme.DroidCommand` window. Layout at runtime on Android 15+ is inferred from documented behavior and not observed (see the audit entry for any emulator result). |
| `res/xml/network_security_config.xml`, backup rules | IMPLEMENTED — JVM-tested | Cleartext refused, system CAs only; `allowBackup=false`, `fullBackupContent=false`, extraction rules exclude every domain. `ManifestPolicyTest` pins the `<queries>` list against `FleetCatalog`, the optional microphone feature, and the exported set (launcher, CODE_ASSIST, Shizuku provider). |
| Fleet package visibility | IMPLEMENTED — JVM-tested | `<queries><package>` for the five probed packages (the fifth, Victorious File Manager, was added by the merge with main and caught by ManifestPolicyTest). Without it, Android 11+ answers "not installed" for installed apps. |
| `ChatUiState.afterTurn`, `rememberDraft` | IMPLEMENTED — JVM-tested (`ChatTurnTest`, `DraftTextTest`) | A failed send returns the typed text to the input; `voice.onReply` runs after the state update; non-secret drafts survive Activity recreation (capped at 50,000 characters in saved state). API-key fields stay out of saved state. |
| Notes | IMPLEMENTED — JVM-tested (`NoteVaultTest` +3, `NotesViewModelTest`) | `NoteVault.write` goes through a hidden temp file and an atomic move; dot-files are never listed; New Note refuses an existing name; Up saves first (or stays open with the reason) and returns to the note's folder. |
| `ContextFit` (`core-llm-local`) | IMPLEMENTED — JVM-tested, not run against a real model | `LocalLlmProvider` drops the oldest turns to fit the model window, caps the reply at half the window, and refuses a message that cannot fit, before loading the model. Estimate errs high; the native check remains the backstop. |
| `LocalModelImporter.discardAbandonedImports` | IMPLEMENTED — JVM-tested | Deletes `import-*.part` leftovers from a killed import on the first registry load. |
| `GgufHeader`, `ModelArtifactIntegrity`, `ModelDownloadPolicy`, `InstallDisposition` (`core-llm-local`) | IMPLEMENTED — JVM-tested (`GgufHeaderTest`, `ModelArtifactIntegrityTest`, `ModelRepositoryGgufTest`, `ModelDownloadPolicyTest`, `InstallDispositionTest`) | A model file is usable only if it exists, has the exact published size, a valid GGUF v2/v3 header and the published SHA-256, checked cheapest first (a non-GGUF or wrong-sized file is rejected without hashing). `ModelRepository(requireGguf = true)` applies it in `verify` and `install`; `ModelCheck.Rejected` is the new non-digest rejection. Design adapted from OpenDroid's `ModelArtifactIntegrity` (Apache-2.0). |
| On-device chat dependability: stop, long prompts, compatibility pre-checks, offline rules (`core-llm-local`, `core-llm-local-android`, `core-llm-factory`, `:app`) | IMPLEMENTED — JVM-tested with FAKE backends; RUN on a Linux host with the real JNI shim and llama.cpp (`scripts/host-chat-flow.sh`, random-weight GGUF); NOT RUN ON A DEVICE | Added 2026-11-11. Native: prompt decoded in `n_batch` pieces (was a process abort over 512 tokens), `requestStop` via atomic flag + abort callback, `n_ctx` clamped to the trained window, llama.cpp error lines in load failures. `GgufMetadataReader`/`GgufCompatibility`: split shards, LoRA adapters, mmproj, embedding models and tokenizer-less files are refused with what to do instead. `LocalLlmProvider.stream(request, cancelled, …)` + `requestStop()`; `LocalProviderPool` shares one loaded model per process. `ChatSession.sendLocal`: `cancelled` (a stopped reply is not saved), never runs web search, never offers tools, `requestStopLocal()`. `:app`: `ChatRoute` (a selected on-device model whose file is gone is never answered by a cloud provider), Chat re-reads the Models selection when shown, cancellable import with progress, interrupted/short copies refused, storage and ABI-aware messages (`NativeLibraryAdvice`). Device steps: `docs/ON_DEVICE_GGUF_CHECKLIST.md`. |
| `ChatModelCatalog` (`core-llm-local`) | IMPLEMENTED (JVM-tested) — downloads never run on a device | Four Apache-2.0 GGUF files pinned to Hub LFS size + SHA-256 at a 40-hex commit (SmolLM2 360M Q8_0, Qwen2.5 0.5B Q4_K_M, TinyLlama 1.1B Q4_K_M, SmolLM2 1.7B Q4_K_M; Hub tree checked 2026-10-30). `ModelDownloadPolicy` still refuses an incomplete entry. Live Hub search (`HuggingFaceGgufClient`) lists public, non-gated, free-license GGUF repos; no API key required; optional token in the secrets vault. |
| Model shelf (`WillItRun`, `HuggingFaceHostPolicy`, `FileSpeedTestStore`; `:app` Models Search tab) | IMPLEMENTED — JVM-tested; never run on a device or against live Hugging Face in CI | Advanced → Built-in features → Model shelf, default **off**. Search hits huggingface.co only (HTTPS, fail-closed hosts). Downloads still use `HttpsModelDownloader` (resumable, free-storage check) after an explicit tap that names the size. “Will it run on my phone?” is Good / Tight / Too big from file size, RAM, free storage, arm64, and Android version — always labelled an estimate. Optional HF token stays in the encrypted vault, is redacted from logs, and is never in settings backups. A post-download speed test uses the existing warm benchmark and is saved on the phone only. `.litertlm` is reserved for a later listing hook; not downloaded here. Restore of a settings backup forces the shelf **off**. |
| Local model memory pre-check and benchmark readout (`LocalModelMemoryPrecheck`, `LocalBenchmarkGate`; Models / Training Center “Test this model on my phone”) | IMPLEMENTED — JVM-tested; never run on a device | Before a load or the existing warm benchmark, estimates model + context RAM against current headroom and labels it an estimate, not a guarantee. Too-large and unavailable estimates refuse a new load, do not unload the active model, do not claim a fit, and only *name* a smaller on-phone model or a saved VictorLinux PC host — no PC request and no cloud fallback. After an owner-started run, the card names the engine that actually ran, measured time to first token, generation speed, and peak app memory when sampled, separate from the pre-load estimate. Failures, unsupported backends and CPU fallback are labelled honestly. No new capability switch. |
| `ModelDownloadWorker`, `ModelDownloadScheduler`, `ModelDownloadState`, `LocalModelRuntime.installDownloadable` (`:app`) | ON DISK — compiled, never run on a device | WorkManager `CoroutineWorker` (data-sync foreground service, unmetered + storage-not-low constraints by default, exponential backoff, `.part` resume via `HttpsModelDownloader`) that installs a catalog model through `ModelRepository.install`. `installDownloadable` and `ModelDownloadState.from` are JVM-tested; WorkManager scheduling, the foreground service, the notification and resume-after-process-death are UNVERIFIED. **Updated 2026-10-30:** `ModelsScreen` / `ModelsViewModel` call `ModelDownloadScheduler.enqueue(ModelMetadata)` for curated entries and Hub search hits. Adapted from OpenDroid's `ModelDownloadWorker` (Apache-2.0). |
| Sensitive private-clip copy | ON DISK — compiled, no unit test | `EXTRA_IS_SENSITIVE` on clips copied from the private list (Android 13+ hides the preview). Does not stop another foreground app reading the clipboard. |

## 15. Inbound companion entry points (2026-10-28b)

`core-security.InboundEntryPointCatalog` is the per-app allow-list for
inbound `ai.droidcommand.action.COMPANION_ASSIST` (14 included fleet
apps) and the File-Manager `code-assist` allow-list that PR #255 can
rebase onto. Pins come from `KnownNodeSigningCatalog` / `KnownFleet`
only. Undocumented or unenforced certs are **pending-refused** (fail
closed). VictoryPed, VictorLink64, MatchVictorious, and VictorOps
Zombies are excluded. rootforge-os, VictorGPS, and Victorious Keyboard
are **later additions — Victorious to confirm**. Full table:
`docs/ENTRY_POINTS.md`. VictorBots (`com.victorious.bots`) uses the existing inbound
text assist activity with owner-confirmed password pairing to its installed signing certificate.

| Component | Status | Notes |
|---|---|---|
| `InboundEntryPointCatalog` / `CompanionAssist` | IMPLEMENTED — JVM-tested | Request parse, 60k cap, caller package+cert via `NodeSignatureVerifier` (fail-closed). Excluded apps refused. Pending-refused apps refused with a TODO naming the missing pin unless a password-pairing TOFU link already exists (`docs/PASSWORD_PAIRING.md`). |
| `PasswordPairingService` | IMPLEMENTED — JVM-tested | HMAC-SHA256 challenge-response + hub-local confirm. PBKDF2 hash in `EncryptedSecretsVault`. OFF by default. Excluded apps never linkable. Same-signer companions are not unblocked by a password link. |
| `:app` `CompanionAssistActivity` | ON DISK — compiled, never run on a device | Exported Allow/Deny Activity. Model never called before Allow. `RESULT_CANCELED` on deny / bad caller / excluded / unpaired pending-refused. Password-confirm path compiles only. [Certain] no device run. |

## 16. Kai integration Foundation (added 2026-10-30)

Read `docs/KAI_INTEGRATION.md` (KAI-001..014) and
`docs/KAI_INTEGRATION_PLAN.md`. Phase 1 (Foundation) only: capability
map refresh, fail-closed per-capability settings, typed tool-argument
adapter + optional schema on the existing MCP **server**, and a
platform HTTP transport factory. No MCP client, no PRoot, no inbound
catalogue edits. External control stays OFF by default; destructive
stays `confirmation_required`.

| Component | Status | Notes |
|---|---|---|
| `docs/KAI_INTEGRATION.md` / `docs/KAI_INTEGRATION_PLAN.md` | IMPLEMENTED (docs) | Map re-read against DCA `c9d9116` and Kai `3818b2fccc`. Plan uses owner phases 1–6. Phase 2+ NOT STARTED. |
| `core-config.AssistantCapabilitySettings` + file/in-memory stores | IMPLEMENTED — JVM-tested | Every `AssistantCapability` gate defaults false (enum is the source of truth; count is `AssistantCapability.entries`). Corrupt file → all-off. Ignores `externalControlEnabled` if present in a file. `:app` Advanced shows switches for the owner-facing gates (Brain, Helper bots, Skill files, Skill file import, Answer cards, Scheduled check-ins, Supervised phone control, Record and replay, Quick offline commands, Faster engine, Model shelf, Custom assistants, Talk to PC, Folded thinking, and later gates); the rest stay hidden. Backup restore uses `decodeForRestore`, which walks the enum and forces **every** capability off (including Folded thinking, Brain notes, Helper bots, Skill files, and the older MCP/Linux/mailbox/SMS/cloud/Kai Build gates). A Hugging Face token is never in that file. On-phone model share is a **separate** Advanced switch (`LocalShareSettings`, default off); restore forces that off too and never restores its keys. **Settings backup UI (2026-12-15):** Advanced → Status and backup **Save settings backup** / **Restore settings backup** (Storage Access Framework). Format `SettingsBackup` (JVM-tested: no secrets, round-trip, restore-forces-off, malformed/oversized rejected). Confirm before restore; Cancel is the safe default. Never run on a device. |
| `core-assistants` | IMPLEMENTED — JVM-tested | KAI-003 first slice (2026-12-14). Named Chat assistants: name, fleet-neon colour, instructions, chosen model (no silent fallback; GGUF, LiteRT-LM, cloud, or PC from whatever is already on this install), optional temperature/length, skill/tool allow-lists that only narrow. Built-in Default matches today's Chat. Import JSON/text starts disabled with permissions stripped. Off by default. Inspired by PocketPal Pals (MIT) and Jan assistants (Apache-2.0): ideas only; no source copied. Never run on a device. |
| `core-llm-litert` / `core-llm-litert-android` | IMPLEMENTED — JVM-tested; native ON DISK | KAI-005 first slice. Optional LiteRT-LM beside GGUF. Official artifact `com.google.ai.edge.litertlm:litertlm-android:0.20.1` (Apache-2.0). Owner picks a `.litertlm` already on the phone. CPU/GPU/NPU with CPU fallback and a message. Native libs arm64-v8a only. No new download. Supervised phone control (`SupervisedAsk`) uses `ChatSession.sendOnDevice` so a Chat-selected `.litertlm` file runs here when Faster engine is on, and fails out loud (no GGUF or cloud fallback) when that switch is off. Record-and-replay reuse of that ask is the same; replay itself still uses no model. Never run on a device. |
| `core-generated-ui` | IMPLEMENTED — JVM-tested | KAI-011 first slice (2026-12-13). Strict `answer-card` fence + JSON (choice / yes-no / tiny form). Unknown keys, oversize, URLs and slash-shaped labels are rejected. Off: fence stays plain text and the model is not told about cards. On: Chat shows tappable buttons/fields; a tap only calls `ChatViewModel.sendFromCard` (ordinary user message). Inspired by Kai (Apache-2.0) ideas only; no Kai source copied. Never run on a device. |
| `core-checkins` | IMPLEMENTED — JVM-tested | KAI-008 first slice (2026-12-13). Notify-only scheduled check-ins: cap 10, daily or every N hours (min 1). Empty read-only tool allow-list (model-text only). Master switch default off; off cancels WorkManager jobs. Restore forces the switch off. Never run on a device. |
| `core-quick-commands` | IMPLEMENTED — JVM-tested | Quick offline commands (2026-12-14). Phrase matcher + optional on-phone GGUF JSON pick from the same fixed list. Harmless actions confirm once (skip optional); alarms and Do Not Disturb always confirm. Messaging/calls/payments/Wi-Fi and the four excluded apps are refused. Gate default off; restore forces off. `:app` Chat bar + optional QS tile. Never run on a device. |
| `core-local-api` + Advanced share switch + `LocalShareService` | IMPLEMENTED — JVM-tested; Android ON DISK | Optional loopback OpenAI chat/completions + models for other apps on this phone. Toggle default off under Advanced → Built-in features; confirm to turn on; restore forces off; tokens hashed in the vault, never in backups. Serves the loaded GGUF or LiteRT-LM file (`OnDeviceEngineSelection`) with `tools=emptyList()` — no custom-assistant tools, no cloud. FGS `specialUse`, exported=false, not started at boot. Never run on a device. |
| `core-agent.ToolParameterSchema` / `ToolArgumentCodec` / `ToolCallEnvelope` | IMPLEMENTED — JVM-tested | Opt-in schema on `ToolSpec` (null = existing tools unchanged). JSON null omitted; arrays/objects kept as JSON text. New call id per MCP invocation. |
| `core-mcp.McpToolServer` schema check | IMPLEMENTED — JVM-tested | Uses the codec; schema mismatch is an MCP error and does not call `ToolRunner`. Untyped tools unchanged. |
| `core-remote.PlatformHttpTransport` | IMPLEMENTED — JVM-tested | Android → `HttpUrlConnectionTransport`; desktop JVM → `JdkHttpTransport`. `:app` still injects `HttpUrlConnectionTransport` directly. |
| Inbound 13/4 + cert pins | UNCHANGED | `InboundEntryPointCatalog` / `KnownNodeSigningCatalog` not edited in this slice. |

## 17. Device connect + theme picker (2026-10-31)

Independent of open PR #262 (fleet HMAC password pairing). Rebased onto
`main` after #264 (Advanced tab) and #259 (Kai Foundation) merged.
Copies #262's lockout / PBKDF2 / TOFU / revoke / OFF-default rules
only. Connect stays on Fleet; Look stays in Settings. Kai gates stay
on Advanced, read-only and off.

| Component | Status | Notes |
|---|---|---|
| `core-device-connect` | IMPLEMENTED — JVM-tested, no live LAN pair | SPAKE2-P-256 + PBKDF2, verification code, TOFU device key, per-device revoke, 5-failure / 15-min lockout. Listener off by default. After pairing: ping / status / chat note only. Control still gated on `externalControlEnabled`. |
| `:pc-companion` (`tools/pc-companion`) | IMPLEMENTED — not run against a phone | Same pairing, then ping/status. `docs/DEVICE_CONNECT.md`. |
| `:app` Connect a device screen | ON DISK — compiled, never run on a device | Fleet button. PC or another phone. Invite is text (`dca-connect:1\|host\|port\|id`); no camera QR, no mDNS. |
| Theme picker | ON DISK — JVM persistence tested | Settings → Look. System/Light/Dark, five accents, Material You on API 31+. DataStore. Fleet theme overlay still applies. |

## 18. Self-hosted n8n (2026-10-31)

Victorious's own n8n server — a PC, a Raspberry Pi, or another machine on the
home network. Not a cloud n8n account this app provisions. Rebased onto
`main` after #259 (Kai Foundation) and #265 (device connect + theme).
Kai gates stay read-only and off. n8n is a separate Advanced screen.

| Component | Status | Notes |
|---|---|---|
| `core-n8n` | IMPLEMENTED — JVM-tested against a local mock server | URL rules, REST list, webhook trigger, plain-language results, gated AI tools. Never a live n8n in the session that added it. |
| `:app` Advanced → n8n | ON DISK | Server URL, encrypted API key, test connection, workflow list, confirm-then-run, AI-tools switch (OFF default, confirm to turn on). Screenshot walk includes this screen. Never run against Victorious's n8n from CI. |
| API key storage | IMPLEMENTED (same vault as cloud keys) | `EncryptedSecretsVault` id `n8n.api.key`. The screen never shows a saved key again. |
| Network policy | PARTIAL | OS cleartext permitted so `http://192.168.x.x` can be reached; the app refuses HTTP except LAN. System CAs only. Not pinned. |

## 19. Bot Maker, Phase B1 + B2 (2026-10-31, extended 2026-11-08)

`docs/BRAIN_JARVIS_BOTMAKER_PLAN.md` §3's recipe shape, B1 (manual
create/run/delete) and now B2 (pause/resume + last-run log) — B3 (phrase
trigger), B4 (time trigger) and B5 stay on paper. New JVM-only `core-bots`
module.

| Component | Status | Notes |
|---|---|---|
| `core-bots.BotRecipe` | IMPLEMENTED — JVM-tested | id, name, `personaId` (references `core-agent.PersonaStore`, no duplicate soul string), `instructions`, `providerType` (opaque string), `allowedTools` (empty = chat-only), `memoryFolder`, `enabled`. |
| `core-bots.JsonFileBotStore` / `InMemoryBotStore` | IMPLEMENTED — JVM-tested | Same id-validation + path-containment pattern as `core-agent.JsonFilePersonaStore`; one JSON file per bot. |
| `core-bots.ScopedToolRunner` | IMPLEMENTED — JVM-tested | `ToolRunner` decorator: denies anything outside a recipe's `allowedTools` before ever calling the delegate (typically `core-security.SecureToolExecutor`); every call that is allowed still passes that delegate's own policy/approval/grant/audit checks unchanged. |
| `core-bots.BotRunner` | IMPLEMENTED — JVM-tested | Produces the scoped `ToolRunner` plus the composed system prompt (persona `contextContribution` + bot `instructions`) for an existing `ChatSession`/`DroidCommandSession` call site to consume. Deliberately has no dependency on `core-llm-factory`. |
| `core-communications.CommsBroker` | IMPLEMENTED — JVM-tested (59 tests); Android service/module/screen BUILT (compile + manifest policy test), NEVER RUN; VictorSMS read-only archive connector (`VictorSmsCommsBackend`, `ControllerArchiveChannel`, `FleetMessengerController.callOwnerGrantedRead`) IMPLEMENTED + BUILT + JVM-TESTED, NEVER RUN against a device or the real VictorSMS; VictorBots connector NOT BUILT | COMPANION_COMMS v1: versioned discovery, 27 `communications.*` capabilities, owner-created grants, per-call approval bound to arguments, replay/idempotency/rate limits, emergency stop, audit-before-act, injection-safe reply drafting behind `ReplyModel` (must be `PolicyInference.ask`). Never sends; VictorSMS owns delivery. See `docs/COMPANION_COMMS.md`. | Write-limit restart test added 2026-12-23 (see audit addendum 2026-12-23c). Uncertain-outcome restart test added 2026-12-25 (see audit addendum 2026-12-25 `auto/comms-uncertain-restart`).
| `VoicePreviewReviewSession` (`:app`, `core-voice`) | Local review only; generation identity hardening implemented 2026-12-18; CI pending, not device-verified | One attempt identity; observed draft permission loss or binding change invalidates in-flight audio; duplicate and stale completions ignored; regeneration drops previous playable audio and approval immediately. No voice payload leaves the preview review path. |
| `AssistantCapability.BOT_MAKER` / `botMakerEnabled` | IMPLEMENTED — default OFF | Eleventh Kai gate, same pattern as `BRAIN`. The other ten gates are unchanged. |
| `:app` Bot Maker screen | NOT STARTED | No Android SDK in this session's container; documented follow-up, not attempted blind. Storing a recipe as `Brain/Bots/<id>/recipe.md` (vs. the JSON file built here) is also a documented future step, not built now. |
| `core-bots.BotLifecycle` (B2) | IMPLEMENTED — JVM-tested | `pause`/`resume` toggle `BotRecipe.enabled` (idempotent, re-saves + re-logs rather than erroring on a no-op), persist via the existing `BotStore`, and record `BOT_PAUSED`/`BOT_RESUMED` on the existing `core-security.AuditLog` — the Activity log, not a new bot-specific log. `startRun` throws `BotPaused` before touching the persona store or the delegate `ToolRunner` if the recipe is disabled; otherwise records `BOT_RUN_STARTED` and returns a `BotRun` built from `BotRunner.compose`/`scopedExecutor` unchanged. No run-completion event yet — nothing inside `core-bots` observes how an external call site's run ends. |
| `core-security.AuditEventType` | EXTENDED | Three new values (`BOT_RUN_STARTED`, `BOT_PAUSED`, `BOT_RESUMED`) for Bot Maker. Checked every `AuditEventType` reference in the repo first; `:app`'s `LogsScreen.typeColor` is a non-exhaustive `when` with an `else` branch, so the addition needed no other file changed. |

**Verified B1 session (no Android SDK, no live LLM):** `./gradlew :core-bots:test :core-config:test` and `./gradlew :core-bots:ktlintCheck :core-config:ktlintCheck` — **BUILD SUCCESSFUL**, 18 new `core-bots` tests, 0 failures. Full `./gradlew test ktlintCheck --continue` (no `-PincludeAndroid`) run for regressions; see `docs/AUDIT_2026-09-05.md`'s matching addendum for the exact pass/fail counts.

**Verified B2 session (no Android SDK, no live LLM):** `./gradlew :core-bots:test :core-security:test` and `./gradlew :core-bots:ktlintCheck :core-security:ktlintCheck` — **BUILD SUCCESSFUL**, 6 new `BotLifecycleTest` tests (24 total in `core-bots`), 0 failures. Full `./gradlew test ktlintCheck --continue` (no `-PincludeAndroid`): **BUILD SUCCESSFUL** — 2743 tests, 0 failures/errors, 20 pre-existing device-only skips, zero regressions.

### Activity feed — "what is each bot doing" (2026-11-21, `core-activity`)

New JVM-only module. A bounded, in-memory, **oldest-dropped** feed of what bots/Pilot/fleet jobs are doing,
deliberately **separate from `core-security.AuditLog`** (that log is append-only and fails closed at capacity,
so routing a high-volume progress feed through it would eventually make sensitive actions get refused).
Design, the Grok Bot comparison and the open decisions: `docs/ACTIVITY_AND_MISSIONS.md`.

| Component | Status | Notes |
|---|---|---|
| `core-activity.ActivityLog` / `InMemoryActivityLog` | IMPLEMENTED — JVM-tested | Ring buffer (default 2,000 events), `seq` assigned on append, listeners isolated from each other. Contents are lost on process restart; nothing persists them yet. |
| `core-activity.ActivityRun` | IMPLEMENTED — JVM-tested | `start` / `note` / `finish` / `fail` / `cancel`, plus `awaitingOwner` / `ownerDecided` for a request with its own Allow screen and `inScope` to attribute a blocking call; a run ends exactly once. The caller decides what "the end" is — this type never infers it. |
| `core-activity.ActivityRecordingToolRunner` | IMPLEMENTED — JVM-tested | `ToolRunner` decorator: records started / finished / failed per tool call, returns the delegate's own result object and rethrows its exceptions; a recording failure is swallowed. Sits **outside** `SecureToolExecutor`. |
| `core-activity.ActivityApprovalPrompt` | IMPLEMENTED — JVM-tested | `ApprovalPrompt` decorator: records "waiting for you" / allowed / declined and returns the delegate's answer unchanged. Attributes the prompt to a bot via a per-thread `ActivityScope`, so parallel bots are not mixed up (tested with two threads). |
| `core-activity.ActivityRedactor` | IMPLEMENTED — JVM-tested | Masks secret-looking argument keys and well-known token shapes, truncates everything. Best-effort, not a guarantee — see the design doc. |
| `core-activity.ActivityBoard` | IMPLEMENTED — JVM-tested | Derives per-bot status (waiting for you / working / stalled / failed / done / stopped), the in-flight step and a per-run timeline from events only. |
| `:app` Activity screen (`fleet/activity`) + tile on the Fleet home screen | IMPLEMENTED — compiled, unit-tested, **never run on a device** | Sections: Needs you / Helper bots / Fleet apps that asked this phone / Commands sent to fleet apps. Read-only: it cannot answer an approval. State building is a pure function (`buildActivityState`), 7 tests. |
| Recording hooks in `:app` | IMPLEMENTED — compiled, **never run on a device** | `ChatViewModel` (helper-bot turn = one run; tool calls recorded), `CompanionExecActivity` (a paired fleet app's request, e.g. VictorBots, from "asked" to the receipt outcome), `FleetOrchestratorViewModel` (action commands only; status checks are not recorded), `AppModule` (shared `ActivityLog`; the one `ApprovalPrompt` wrapped by `ActivityApprovalPrompt`). |
| `core-activity.WaitingNotices` | IMPLEMENTED — JVM-tested | Pure "who is waiting for the owner" tracker (one entry per run; an answer or the end of the run removes it). |
| `:app` `ActivityNotifier` | IMPLEMENTED — compiled, **never run on a device** | Posts "<bot> is waiting for you" when the app is in the background and a run is stuck on an approval (delayed 1.5 s so a rotation does not flash it). Says nothing about what is asked, also on the lock screen. Needs the `POST_NOTIFICATIONS` permission the first-run setup already requests; does nothing without it. Never approves anything. |
| Pilot and Plan recorded (`PilotController`, `PlanController`) | IMPLEMENTED — compiled, unit-tested for Pilot, **never run on a device** | New top section "DroidCommand (Pilot and Plan)" on the Activity screen. One Pilot instruction / one Plan run = one row; the objective's text is not recorded. Outcome mapping (`ActivityOutcomes`) is unit-tested; `PlanController` itself has no unit test (it needs an Android `Context`), so its wiring is compile-checked only. |
| Fleet-job events (`core-fleet-worker`) and bot run completion for `BotLifecycle` | NOT STARTED | `BotLifecycle` still records only `BOT_RUN_STARTED` to the audit log. |
| Persisting the feed, answering an approval from the Activity list, a PC-side log view | NOT STARTED | Persistence is deliberately not built yet: nothing runs while the app is closed, and `ActivityRedactor` is best-effort, so keeping more on disk widens the exposure for little gain. See `docs/ACTIVITY_AND_MISSIONS.md` §3 and §5. |

**Verified (Android SDK installed in the session; no device or emulator):** `:core-activity:test` + `ktlintCheck`
(33 tests, 0 failures; 37 after the notification and Pilot/Plan follow-up); `:app:compileDebugKotlin`, `:app:hiltJavaCompileDebug` (the Hilt graph resolves the new
`ActivityLog`), `:app:ktlintCheck`; the whole `:app:testDebugUnitTest` (369 tests, 0 failures) plus `:core-security:test`
(320, 0 failures). `:app:assembleDebug` was **not** run and nothing was launched.

### Download controls: Start / Stop / Cancel on every in-app download (2026-11-21)

Owner request: "there should be a start and stop, cancel on all download options." Meaning used everywhere:
**Start** begins a download, or **resumes** one whose partial file was kept; **Stop** ends the transfer and **keeps** what
was downloaded; **Cancel** ends it and **deletes** what was downloaded. Audit of what existed before (read from code):
chat models had Start and a "Cancel" that really only stopped; the embedding model the same; voice models had no Stop or
Cancel and could not resume (the partial was deleted in a `finally`); fleet APKs had neither and could not be interrupted;
the fleet auto-update worker could not interrupt a file mid-download. The "Get latest APK" bar opens a browser page, so it
has no in-app transfer to control.

| Download | Where | Start | Stop | Cancel | Status |
|---|---|---|---|---|---|
| Chat models (catalog + Hugging Face) | Models screen | Download / Resume | Stop | Cancel (`ModelDownloadScheduler.cancel`, discard done by the worker once it has stopped writing) | IMPLEMENTED — compiled, state logic unit-tested, **never run on a device** |
| Embedding model | chat screen (Document Q&A) | Download / Resume | Stop | Cancel | IMPLEMENTED — compiled, **never run on a device** |
| Voice models (TTS, wake word) | Settings → Voice | Download / Resume | Stop | Cancel | IMPLEMENTED — repository and downloader JVM-tested against a local server; UI compiled only |
| Fleet app APKs | Fleet cards | Download / Resume | Stop | Cancel | IMPLEMENTED — `ApkDownloader` JVM-tested against a local server; UI compiled only |
| Fleet auto-update (background, 6 h) | Fleet settings | on/off switch | stopping the worker now ends the file and keeps the partial (next run resumes) | switch off | IMPLEMENTED — compiled only |

Pieces: `core-llm-local.ModelRepository.partialBytes/discardPartial`; `core-voice.VoiceModelRepository` keeps `.part` files on
a stop or drop (a finished file with the wrong digest is still deleted), `partialBytes/discardPartial`, and
`HttpsFileDownloader` now resumes with an HTTP Range request (200 restarts, 416 discards the partial); new pure-JVM
`core-fleet-update.ApkDownloader` (extracted from `FleetAppInstaller.download`, same safety rules: allowed hosts on every
redirect hop, 300 MB cap, APK header, published SHA-256; plus a stop hook, Range resume that re-hashes the kept prefix so the
checksum still covers the whole file, a check that the body is complete, and a partial that the server cannot continue
(416, or a 206 from the wrong offset) is discarded so a retry cannot fail forever); `:app` `ModelDownloadState.Stopped`,
`DownloadStopSignals` (the Cancel handshake between scheduler and worker), and the buttons.

Known limits: a stop on the voice and fleet-APK downloaders is checked between reads, so on a *stalled* connection it can
take up to the 30 s read timeout; a Cancel that races a Start of the same chat model in the same instant can leave a small
partial that then shows as Stopped and can be cancelled again; an Android cache purge can remove a partial APK (it then
restarts). Nothing here was run on a device; WorkManager scheduling, the foreground notification and the Cancel handshake
are compile-checked only.

### Bot maker: per-bot peers and sandbox, wired into the app (2026-11-18)

Builds on the bot-to-bot policy/bus that PR #315 added to `core-bots` (`BotPeerPolicy`, `BotMessageBus`,
`bot_message_send` / `bot_message_read`) — that is the **one** messaging stack; this entry adds what #315 listed as
not built (app wiring, owner UI, persistence) plus the per-bot sandbox. The audit addenda of the same date have the
verification records.

| Component | Status | Notes |
|---|---|---|
| `core-bots.AuditedBotMessageSendTool` | IMPLEMENTED — JVM-tested | Wraps `BotMessageSendTool`; writes `BOT_MESSAGE_SENT` / `BOT_MESSAGE_DENIED` (recipient id + length or the bus's reason, never the text). Audited after the bus decides, so a full log does not stop an inert mailbox message. |
| `core-bots.SandboxExecutor` / `ProotSandboxExecutor` | IMPLEMENTED — JVM-tested against a fake `TermuxExecutor`; **never run against a real proot-distro** | One proot-distro container per bot (`dca-bot-<id>`). Commands use only options in proot-distro's master README (`install IMAGE --name NAME`, `login CONTAINER --isolated -- CMD`, `remove CONTAINER`, `list --quiet`); the command is a single argv element. Needs a proot-distro with OCI-image install; older releases differ. Not a security boundary (proot is not a VM). |
| `core-bots.SandboxCreateTool` / `SandboxRunTool` / `SandboxDeleteTool` | IMPLEMENTED — JVM-tested | SENSITIVE, confirm-every-time, `PermissionCategory.TERMINAL`. Bound to one bot id, so no input can name another bot's sandbox; the bot's sandbox switch is re-read on every call; audited before running (a full log refuses to run). |
| `core-bots.BotToolKit` / `RoutingToolRunner` / `BotToolNames` | IMPLEMENTED — JVM-tested | A running bot's own tools run through their own `SecureToolExecutor`; every other name goes to the app's normal runner. |
| `core-security.AuditEventType` | EXTENDED | `BOT_MESSAGE_SENT`, `BOT_MESSAGE_DENIED`, `BOT_SANDBOX_CREATED`, `BOT_SANDBOX_COMMAND`, `BOT_SANDBOX_DELETED`. `LogsScreen` shows `BOT_MESSAGE_DENIED` as a problem. Persisted audit files written by this build are not readable by an older build (`valueOf`). |
| `app.bots.HelperBot` | EXTENDED | `talksTo: Set<String>` (the per-bot allow-list the owner edits) and `sandbox: Boolean`; bots saved earlier read as "talks to nobody, no sandbox". |
| `app.bots.BotRuntime` | IMPLEMENTED — `:app` compiles; emulator-checked only for the Bot maker screens | Rebuilds the `BotPeerPolicy` from the saved bots on every send (a link to a deleted bot or to itself grants nothing), owns the in-memory `BotMessageBus` (mailboxes are lost on restart; nothing runs the recipient), and builds a running bot's kit only when the owner ticked a peer or the bot's sandbox switch **and** the Linux environment switch are on. |
| `app.bots.BotMakerScreen` (redesign) / `BotToolGroups` | IMPLEMENTED — `:app` compiles; emulator-checked; unit-tested grouping | Bots first as cards with chips; one editor (opens at the top) with Basics, Tools (search, purpose groups, one group per MCP server with All/None, a Texts (VictorSMS) group), Talks to other bots, Own sandbox. |

**Not built:** a bot started by anything other than the owner tapping Run (B3/B4); a bot woken by an incoming message;
persistence of mailboxes; bots that read texts, receive texts or place/answer calls (VictorSMS exposes no such op — see
the #315 audit addendum for the texting step and its known reply-validation gap).

## 20. Launch-crash repair and the release gate (2026-11-13)

Supersedes the statement in the `app (Android shell)` row of §6 that "CI still gates on `MainActivityLaunchTest`": that
gate could not fail on a crash. Full record: `docs/CRASH_REPAIR_REPORT.md` and the 2026-11-13b audit addendum.

| Component | Status | Notes |
|---|---|---|
| `:app` launch path (`MainActivity`, `res/xml/shortcuts.xml`) | FIXED, EMULATOR-VERIFIED (API 28 x86_64, software emulation) | v0.1.4 to v0.1.6 crashed on every cold start: `ShortcutPublisher` set dynamic shortcuts whose ids (`chat`, `toolbox`, `notes`) are the manifest shortcuts' ids. The three launcher shortcuts are now the manifest ones only; `QuickAction` still routes their intents. `LauncherShortcutsTest` pins this. Not run on a physical device or on arm64. |
| `:app` `AndroidFleetThemeClient` | FIXED, EMULATOR-VERIFIED | A missing VictorLaunch authority is "not installed", not "denied" (the denial path showed the trust hint over the tab bar). The query to VictorLaunch's provider runs on one daemon thread, not on the main thread inside `Application.onCreate`. |
| Emulator gate: `scripts/ci/verify-instrumentation.py`, `scripts/ci/emulator-smoke.sh` | IMPLEMENTED, HARNESS-TESTED (`scripts/ci/test_verify_instrumentation.py`, 14 tests, run in `ci.yml`), RUN ON AN EMULATOR | Passes only on affirmative evidence: final `INSTRUMENTATION_CODE -1`, no `shortMsg`/`longMsg`/`Error`, every started test finished with code 0, at least one test, `numtests` and `OK (N tests)` agree, every required test passed. adb's exit status and `FAILURES!!!` are not used as evidence. Screenshots are separate and never gate. Required tests are listed once in `emulator-smoke.sh`. |
| Cold-start fault matrix: `scripts/qa/startup-matrix.sh`, `scripts/qa/fake-provider/` | IMPLEMENTED, RUN ON AN EMULATOR | Installs a fixture "VictorLaunch" / "VictorSuite" provider that throws, returns null, malformed or blob rows, or blocks for 45 s; cold starts the app and requires: process alive, `MainActivity` resumed, time-to-resumed under a limit, no `FATAL EXCEPTION`, no ANR, and a Home-then-relaunch round trip. The fixtures are QA-only and never shipped. |
| `android-apk.yml` publishing | WIRED, NOT YET RUN ON ACTIONS | `publish-release` needs the `apk` job and a `validate` job (this repo's `android-emulator.yml` called on the same commit), a successful `ci.yml` run for the commit, and a validation summary naming the commit. Release notes are generated from that summary. `scripts/ci/verify-apk-identity.sh` checks package, tag == versionName, versionCode scheme, the pinned signer and 16 KB alignment. |
| App version | versionCode 107 / versionName 0.1.7 | versionCode = major*10000 + minor*100 + patch. Every earlier release shipped versionCode 1. |

Known gap, not fixed here: `DeviceConnectRuntime.startIfKeptOn()` can never resume the LAN listener after a process
restart, because the pairing password it needs lives only in memory (`DeviceConnectTransport.pendingPassword`). "Keep
waiting" therefore silently does nothing after a restart. It does not crash.

## System Settings (Victorious Framework) — added 2026-11-15

`core-system-settings` (JVM) is one typed engine for the Android System/Secure/Global tables. The `:app` screen (Advanced → System Settings), saved
profiles, the assistant's two tools and the boot receiver all call the same `SystemSettingsEngine`, so validation, the write-ahead journal and
restoration are identical everywhere. See `docs/SYSTEM_SETTINGS.md` for behaviour and `docs/AUDIT_2026-09-05.md` (2026-11-15) for what was verified.

| Component | Status | Notes |
|---|---|---|
| `core-system-settings`: `SystemSettingsEngine`, `SettingsBackend` (Standard / Shizuku / Root), `Catalog`, `Journal`, `Profile`, `BootReplay`, `Tools` | IMPLEMENTED — 91 JVM tests | Fake-provider tests inject permission loss, timeouts, dead services, clamped values, crashes and external changes. Shell backends reuse the System Toolbox transports (`ToolboxBackend`); a real `sh` run proves hostile values stay one argument. |
| `:app` `systemsettings/` (`AndroidPlatformSettings`, `SystemSettingsRuntime`, `PrivateDnsVerifier`, boot receiver) and `ui/systemsettings/` | COMPILES and unit tests pass on CI; emulator result in the audit addendum | `ContentResolver` access, display refresh rates from `DisplayManager`, Private DNS effect check from `LinkProperties`. Never run on a physical phone. |
| Remote settings command | NOT PRESENT | No remote settings command or `REMOTE_SETTINGS` permission exists, none was invented. Remote-sourced requests are refused; the engine has a `RemoteSettingsAuthorizer` seam for a future command. |

## 21. Phone UI building blocks and the 2026-11-18 screen pass

Shared pieces in `app/.../ui/components/DroidControls.kt` (plus `DroidComponents.kt`): `DroidSwitchRow`, `DroidCheckRow`, `DroidTabs`, `DroidEmptyState`, `DroidNote`, `DroidRowDivider`,
`StatusPillWithChevron`, `DroidListRow`/`DroidGroup`, `StatusPill`. Rule: a switch or checkbox beside text is a `DroidSwitchRow`/`DroidCheckRow` (the label has its own weighted column), and what a screen
says or enables is decided in a small pure `*Presentation`/`*Review`/`*Readiness` object that has a JVM test, not inline in the composable.

| Piece | Status |
|---|---|
| `ui/models` (`ModelsPresentation`, tabs, search wiring) | IMPLEMENTED, compiled, logic JVM-tested; layout never seen on a device |
| `ui/fleet` Connect a device (`ConnectDevicePresentation`) | same |
| `ui/tools/security` hub (`SecurityReadiness`), `metasploit/MetasploitReview`, `setoolkit/SetToolReview` | same; `SecurityReadiness`/`SetToolReview` read `TermuxSetExecutor.isAvailable()` (2026-11-18, see §19's updated row) — SET Launch is off only while VictorSuite/the RUN_COMMAND permission is missing, the same precondition Metasploit has, not a missing backend |
| `ui/n8n` (`N8nPresentation`), `ui/coding` (`CodingPresentation`), Advanced / Extra tools lists | same; Coding session is a labelled preview of a stand-in |

See the 2026-11-18 "Screen redesigns from the owner's 0.1.8 screenshots" audit entry for what was and was not run.

## 22. Linux-backend security tool execution (added 2026-11-19 — cross-repo)

New `core-security-backend` module: the Kotlin client for a NEW, separate contract whose canonical schema owner is
VictorLinux's `secprotocol.py` (`airootfs/usr/local/lib/victorlinux/secprotocol.py` in that repo), not anything in
this one. `SecurityBackendClient` talks to a VictorLinux `secbackend.py` instance over `core-remote`'s
`HttpTransport`: capability discovery, job submit with idempotency keys, poll-with-cursor, cancel. See VictorLinux's
`docs/security-backend.md` for the protocol reference and its own, separately real verification against a live
`msfrpcd` and a live installed `setoolkit`.

| Component | Status | Notes |
|---|---|---|
| `core-security-backend`: `SecurityBackendClient`, `SecurityBackendProtocol` data classes | IMPLEMENTED, 15 JVM tests | Tests decode byte-for-byte copies of real `secbackend.py` responses captured 2026-11-19, not invented shapes. |
| `core-tools-metasploit.LinuxBackendMetasploitExecutor` | IMPLEMENTED, 9 JVM tests — NOT RUN against a live backend from this repo's own code | Second real `MetasploitExecutor`, independent of `TermuxMetasploitExecutor`'s on-device Kali path. Submit-then-poll-to-terminal, cancel-then-reconfirm. |
| `core-tools-setoolkit.LinuxBackendSetExecutor` | IMPLEMENTED, 4 JVM tests — NOT RUN against a live backend from this repo's own code | Same pattern for SET; only `QRCODE_GENERATOR` actually runs on the VictorLinux side, everything else comes back `capability_missing` with a specific reason. |
| `core-tools-setoolkit.SetMenuPath` | **Bug fixed**: `SMS_SPOOFING` no longer maps to digit `"10"` | That digit is real (Third Party Modules) in the live-verified install; SMS Spoofing has been removed from SET's menu entirely. `navigationDigits` now throws `UnsupportedSetVectorException` for it instead. |
| `app.di.AppModule.provideMetasploitExecutor`/`provideSetExecutor` | Edited, **NOT compiled in this session (no Android SDK)** | Reads a new `SecurityBackendPrefs` (PHONE_LOCAL/LINUX_BACKEND, remembered) to choose between the Termux* and LinuxBackend* executors; unconfigured LINUX_BACKEND falls back to `Null*Executor`, never silently to PHONE_LOCAL. |
| `ToolBackendNotes.forName("run_setoolkit_attack")` | **Stale note fixed** | Previously claimed `NullSetExecutor` while `TermuxSetExecutor` had actually been wired for some time; now describes both real backends. |
| `core-termux.VictorSuiteCapabilitiesProbe` | Extended: `kaliHasSetoolkit` | Previously probed only `kali_msfconsole`; SET's own presence inside the Kali proot was not distinguished from Metasploit's. |

**Verified this session:** `./gradlew test --continue` (whole repo, 206 tasks) and `./gradlew ktlintCheck` (whole
repo, 358 tasks) both green, run after every change above. **Not verified:** `:app` itself (no Android SDK in this
container — same stated limitation as every other `:app` row in this document), and no phone or JVM process in
this repo has talked to a real running VictorLinux backend yet. See the 2026-11-19 audit addendum for the full
cross-repo record, including the real `secmsf.py` RPC-error-classification bug found and fixed on the VictorLinux
side before any of this Kotlin code was written.

### Batch approval for fleet jobs (2026-11-21) — optional, off by default

One owner approval of a *reviewed plan* can cover that plan's confirmation taps. It is an added feature with its own switch (and the
coordinator has its own, `config --share-plan`), never required, and it replaces only the tap.

| Piece | Where | Status |
|---|---|---|
| `ArgsDigest` (SHA-256 of canonical JSON args) | `core-security` | IMPLEMENTED, JVM-tested |
| `BatchApprovals`, `ToolBatchEligibility`, limits, audit, revoke | `core-security` | IMPLEMENTED, JVM-tested (27 + 11 tests, mutation-checked) |
| `BatchApprovalPrompt` + `BatchJobScope` + `BatchOfferHandler` (one question per plan) | `core-security` | IMPLEMENTED, JVM-tested |
| Plan manifest on assignments (`FleetProtocol.parsePlanManifest`, shared golden fixtures `assignment_with_plan`, `plan_ignored/*`) | `core-fleet-worker` + VictorLinux `fleet/` | IMPLEMENTED; real Python coordinator ↔ Kotlin worker over HTTPS tested, manifest on and off |
| Worker wiring (context around the tool call, `FleetOperation.batchable`, revoke on pause/disable/unpair/revoke) | `core-fleet-worker` | IMPLEMENTED, 11 tests |
| Android phone service (`specialUse` foreground service, not started at boot), the two off-by-default switches, offer dialog, pairing screen, Keystore identity, capability probe, job rows in the Activity feed (`fleet:` group) | `:app` | ON DISK (2026-11-22): compiles, Hilt graph valid, engine + pieces JVM-tested (24 tests); never run on a phone or emulator |

See `docs/FLEET_WORKER.md`, "Optional: approve a reviewed batch once".

## Fleet "Download your apps" list (2026-11-22)

Fleet tab → one row per app: icon (installed copy's launcher icon, else bundled artwork for VictorBots/ShizukuV/rustdeskV, else a monogram badge),
a Download / Update / Resume button, a **Version** menu listing every published release (Stable / Debug / Pre-release, with how it compares to the
installed version, "Can't compare" when it cannot), a per-app **Auto-update** menu (Off / Stable / Include pre-releases), an **Open repo** button,
and Stop / Cancel while downloading; plus **Download all** and an *Include pre-releases* default. Pure-JVM parts in `core-fleet-update`
(`FleetReleaseOptions`, `FleetDownloadQueue`, `FleetAutoUpdateMode`/`FleetAutoUpdateRules`, `FleetRepoLinks`, `FleetAppMonogram`, `ApkDownloader`
with an asset-bound partial); `:app` glue in `FleetInstallViewModel`, `FleetDownloadSection`, `FleetAppIcon`, `FleetExtraApps` (display-only apps
that are deliberately **not** `FleetCatalog` members, so they never enter the Fleet Orchestrator control plane), `FleetSources`. IMPLEMENTED —
JVM-tested; `:app` compiled and launched on the CI emulator, **never run on a phone**. What each repo must publish for a button to work:
`docs/FLEET_DOWNLOADS.md`.

| core-screen-adapter: `ResultEvidence` (Pilot P0 item 2, 2026-12-27) | IMPLEMENTED (JVM tests written, not run locally; CI first run) — NOT RUNTIME VERIFIED | Pure launch/install/transfer/delivery/setting/value claim checks returning `StepOutcome`; missing proof is `UNVERIFIED`, never retried. Not yet wired into runs. |

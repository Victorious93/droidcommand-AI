// Phase 2 / Phase C: JNI bridge between LlamaCppBackend (Kotlin) and llama.cpp's public C API
// (third_party/llama.cpp/include/llama.h, fetched by scripts/fetch-llama-cpp.sh). This file owns
// every native call; no other translation unit in this module touches llama.h. CPU always; Vulkan
// when the library was built with it (Android, see CMakeLists.txt) — Phase D, compiled only.
// Phase 5: also backs LlamaCppEmbeddingBackend (ai.droidcommand.llm.local.EmbeddingBackend) —
// its own DcaEmbeddingContext/nativeLoad/nativeEmbed/nativeUnload, never mixed with chat generation.
//
// Lifetime: nativeLoad() returns an opaque jlong handle to a heap-allocated DcaContext (or
// DcaEmbeddingContext for the embedding entrypoints); the Kotlin side is responsible for calling
// nativeUnload() exactly once per successful nativeLoad() (LocalLlmProvider.close() already
// serializes this for chat). A load failure never leaks: on any error after
// llama_model_load_from_file() succeeds, this file frees what it allocated before throwing.
#include <jni.h>

#include <algorithm>
#include <atomic>
#include <cstring>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#include "llama.h"

#ifdef __ANDROID__
#include <android/log.h>
#endif

namespace {

struct DcaContext {
    llama_model* model = nullptr;
    llama_context* ctx = nullptr;
    const llama_vocab* vocab = nullptr;
    // Set from another thread by nativeRequestStop; read by llama.cpp's abort callback (inside a
    // llama_process call) and by the generation loop. Cleared when a generation starts.
    std::atomic<bool> stop{false};
};

// Separate from DcaContext (chat generation): an embedding context is loaded with
// ctxParams.embeddings = true and a fixed pooling type, which a generation context never sets,
// and the two are never mixed under one handle type.
struct DcaEmbeddingContext {
    llama_model* model = nullptr;
    llama_context* ctx = nullptr;
    const llama_vocab* vocab = nullptr;
};

std::once_flag g_backendInitFlag;

// llama.cpp's extended batch, fed to llama_process. It replaces llama_batch_get_one/llama_batch_init/
// llama_batch_free and llama_decode, which llama.cpp deprecated (v1.1.0). Freed on every return path.
struct BatchExtDeleter {
    void operator()(llama_batch_ext* batch) const {
        if (batch != nullptr) llama_batch_ext_free(batch);
    }
};
using BatchExt = std::unique_ptr<llama_batch_ext, BatchExtDeleter>;

// Refills `batch` with tokens[0..n) on sequence 0 at positions pos0, pos0 + 1, ... The extended batch
// does not track positions itself, so the caller passes where these tokens go. outputAll keeps every
// token's output (embeddings); otherwise only the last token's logits are kept, which is what
// llama_batch_get_one did. False when the batch refuses a token (more than n_batch tokens, or an
// invalid token id); nothing is decoded then.
bool fillBatch(llama_batch_ext* batch, const llama_token* tokens, int32_t n, llama_pos pos0, bool outputAll) {
    llama_batch_ext_clear(batch);
    for (int32_t i = 0; i < n; ++i) {
        const int32_t idx = llama_batch_ext_add_token(batch, /*seq_id=*/0, tokens[i]);
        if (idx < 0) return false;
        const llama_pos pos = pos0 + i;
        if (!llama_batch_ext_set_pos(batch, idx, &pos)) return false;
        if (outputAll && !llama_batch_ext_set_output_embd(batch, idx, true)) return false;
    }
    if (!outputAll && n > 0 && !llama_batch_ext_set_output_logits(batch, n - 1, true)) return false;
    return true;
}

// llama.cpp reports why a load failed only through its log ("unknown model architecture: ...",
// "tensor ... data is not within the file bounds", "failed to allocate ..."). The error lines since
// the last load began are kept (the first is usually the specific one, the last a generic "failed to
// load model"), so a load failure can say why instead of just "failed".
std::mutex g_lastErrorMutex;
std::string g_lastError;
constexpr size_t kMaxErrorChars = 400;

void clearLastError() {
    std::lock_guard<std::mutex> lock(g_lastErrorMutex);
    g_lastError.clear();
}

// " (llama.cpp: <error lines>)", or empty when llama.cpp logged no error.
std::string lastErrorSuffix() {
    std::lock_guard<std::mutex> lock(g_lastErrorMutex);
    if (g_lastError.empty()) return {};
    return " (llama.cpp: " + g_lastError + ")";
}

void llamaLog(ggml_log_level level, const char* text, void* /*userData*/) {
    if (level == GGML_LOG_LEVEL_ERROR && text != nullptr) {
        std::string line(text);
        while (!line.empty() && (line.back() == '\n' || line.back() == '\r' || line.back() == ' ')) line.pop_back();
        if (!line.empty()) {
            std::lock_guard<std::mutex> lock(g_lastErrorMutex);
            if (g_lastError.size() < kMaxErrorChars) {
                if (!g_lastError.empty()) g_lastError += "; ";
                g_lastError += line;
                if (g_lastError.size() > kMaxErrorChars) g_lastError.resize(kMaxErrorChars);
            }
        }
    }
#ifdef __ANDROID__
    int priority = level == GGML_LOG_LEVEL_ERROR ? ANDROID_LOG_ERROR
                 : level == GGML_LOG_LEVEL_WARN  ? ANDROID_LOG_WARN
                                                 : ANDROID_LOG_INFO;
    __android_log_print(priority, "dca_llama", "%s", text);
#else
    (void)level;
    (void)text;
#endif
}

void ensureBackendInit() {
    std::call_once(g_backendInitFlag, []() {
        llama_log_set(llamaLog, nullptr);
        llama_backend_init();
    });
}

// Backend codes shared with Kotlin (LlamaCppBackend): 0 = CPU, 1 = Vulkan.
constexpr jint kBackendCpu = 0;
constexpr jint kBackendVulkan = 1;

bool isGpu(ggml_backend_dev_t dev) {
    const auto type = ggml_backend_dev_type(dev);
    return type == GGML_BACKEND_DEVICE_TYPE_GPU || type == GGML_BACKEND_DEVICE_TYPE_IGPU;
}

// ggml names a device after its backend ("Vulkan0", ...). This prefix match is from reading the
// ggml sources; it has not been observed on a real GPU.
bool isVulkanDevice(ggml_backend_dev_t dev) {
    return std::string(ggml_backend_dev_name(dev)).rfind("Vulkan", 0) == 0;
}

// Throws ai.droidcommand.llm.local.InferenceException(message, cause=null) and returns to the
// caller; per the JNI contract, the caller must stop making JNI calls and return immediately.
void throwInferenceException(JNIEnv* env, const std::string& message) {
    jclass clazz = env->FindClass("ai/droidcommand/llm/local/InferenceException");
    if (clazz == nullptr) return; // FindClass already threw (e.g. NoClassDefFoundError); nothing more to do.
    jmethodID ctor = env->GetMethodID(clazz, "<init>", "(Ljava/lang/String;Ljava/lang/Throwable;)V");
    if (ctor == nullptr) return;
    jstring jMessage = env->NewStringUTF(message.c_str());
    jobject exception = env->NewObject(clazz, ctor, jMessage, nullptr);
    if (exception != nullptr) {
        env->Throw(static_cast<jthrowable>(exception));
    }
}

void freeContext(DcaContext* dca) {
    if (dca == nullptr) return;
    if (dca->ctx != nullptr) llama_free(dca->ctx);
    if (dca->model != nullptr) llama_model_free(dca->model);
    delete dca;
}

void freeEmbeddingContext(DcaEmbeddingContext* dca) {
    if (dca == nullptr) return;
    if (dca->ctx != nullptr) llama_free(dca->ctx);
    if (dca->model != nullptr) llama_model_free(dca->model);
    delete dca;
}

std::string roleToString(JNIEnv* env, jstring jRole) {
    const char* chars = env->GetStringUTFChars(jRole, nullptr);
    std::string role(chars);
    env->ReleaseStringUTFChars(jRole, chars);
    return role;
}

// Renders the conversation with the model's own embedded chat template (falls back to llama.cpp's
// built-in "chatml" when the GGUF carries none), growing the output buffer until it fits.
bool renderChatPrompt(
    const DcaContext* dca,
    const std::vector<llama_chat_message>& messages,
    std::string* outPrompt) {
    const char* tmpl = llama_model_chat_template(dca->model, nullptr);
    std::vector<char> buf(4096);
    int32_t needed = llama_chat_apply_template(
        tmpl, messages.data(), messages.size(), /*add_ass=*/true, buf.data(), static_cast<int32_t>(buf.size()));
    if (needed < 0) return false;
    if (needed > static_cast<int32_t>(buf.size())) {
        buf.resize(static_cast<size_t>(needed));
        needed = llama_chat_apply_template(
            tmpl, messages.data(), messages.size(), /*add_ass=*/true, buf.data(), static_cast<int32_t>(buf.size()));
        if (needed < 0) return false;
    }
    outPrompt->assign(buf.data(), static_cast<size_t>(needed));
    return true;
}

std::vector<llama_token> tokenize(const llama_vocab* vocab, const std::string& text, bool addSpecial) {
    int32_t n = -llama_tokenize(vocab, text.data(), static_cast<int32_t>(text.size()), nullptr, 0, addSpecial, true);
    std::vector<llama_token> tokens(static_cast<size_t>(std::max(n, 0)));
    if (!tokens.empty()) {
        llama_tokenize(
            vocab, text.data(), static_cast<int32_t>(text.size()), tokens.data(), static_cast<int32_t>(tokens.size()),
            addSpecial, true);
    }
    return tokens;
}

std::string tokenToPiece(const llama_vocab* vocab, llama_token token) {
    char buf[256];
    int32_t n = llama_token_to_piece(vocab, token, buf, sizeof(buf), 0, true);
    if (n < 0) return {};
    return std::string(buf, static_cast<size_t>(n));
}

} // namespace

extern "C" {

// Bitmask of GPU backends that are compiled in AND have a device right now: 1 = Vulkan. It asks
// ggml's device registry, so it reflects what can actually run, not what was requested.
JNIEXPORT jint JNICALL
Java_ai_droidcommand_llm_local_android_LlamaProbe_nativeProbe(JNIEnv* /*env*/, jclass /*clazz*/) {
    ensureBackendInit();
    jint mask = 0;
    for (size_t i = 0; i < ggml_backend_dev_count(); ++i) {
        ggml_backend_dev_t dev = ggml_backend_dev_get(i);
        if (isGpu(dev) && isVulkanDevice(dev)) mask |= 1;
    }
    return mask;
}

JNIEXPORT jlong JNICALL
Java_ai_droidcommand_llm_local_android_LlamaCppBackend_nativeLoad(
    JNIEnv* env, jobject /*thiz*/, jstring jModelPath, jint contextTokens, jint backend) {
    ensureBackendInit();

    llama_model_params modelParams = llama_model_default_params();
    // `devices` is read during model load and must outlive that call.
    std::vector<ggml_backend_dev_t> devices;
    if (backend == kBackendCpu) {
        modelParams.n_gpu_layers = 0;
    } else if (backend == kBackendVulkan) {
        for (size_t i = 0; i < ggml_backend_dev_count(); ++i) {
            ggml_backend_dev_t dev = ggml_backend_dev_get(i);
            if (isGpu(dev) && isVulkanDevice(dev)) devices.push_back(dev);
        }
        if (devices.empty()) {
            // Fail loudly: silently running on the CPU would make a "GPU" benchmark meaningless.
            throwInferenceException(env, "requested GPU backend has no usable device on this build/device");
            return 0;
        }
        devices.push_back(nullptr); // the list is NULL-terminated
        modelParams.devices = devices.data();
        modelParams.n_gpu_layers = 999; // offload every layer
    } else {
        throwInferenceException(env, "unknown backend code " + std::to_string(backend));
        return 0;
    }

    clearLastError();
    const char* path = env->GetStringUTFChars(jModelPath, nullptr);
    llama_model* model = llama_model_load_from_file(path, modelParams);
    env->ReleaseStringUTFChars(jModelPath, path);
    if (model == nullptr) {
        throwInferenceException(env, "llama.cpp failed to load the model file" + lastErrorSuffix());
        return 0;
    }
    if (llama_model_has_encoder(model) && !llama_model_has_decoder(model)) {
        llama_model_free(model);
        throwInferenceException(env, "this is an encoder-only (embedding) model and cannot generate text");
        return 0;
    }

    llama_context_params ctxParams = llama_context_default_params();
    // Never more than the model was trained with: llama.cpp only warns about a larger window and
    // the output degrades. The Kotlin side already asks for min(requested, trained).
    const int32_t trainCtx = llama_model_n_ctx_train(model);
    const int32_t wanted = std::max(contextTokens, 1);
    ctxParams.n_ctx = static_cast<uint32_t>(trainCtx > 0 ? std::min(wanted, trainCtx) : wanted);
    ctxParams.n_batch = std::min(ctxParams.n_ctx, static_cast<uint32_t>(512));
    llama_context* ctx = llama_init_from_model(model, ctxParams);
    if (ctx == nullptr) {
        llama_model_free(model);
        throwInferenceException(
            env, "llama.cpp failed to create an inference context (usually not enough memory)" + lastErrorSuffix());
        return 0;
    }

    auto* dca = new DcaContext();
    dca->model = model;
    dca->ctx = ctx;
    dca->vocab = llama_model_get_vocab(model);
    // Lets a stop request end a llama_process that is still running (a long prompt on a slow phone
    // takes many seconds before the first token). The callback only reads an atomic flag.
    llama_set_abort_callback(
        ctx, [](void* data) { return static_cast<DcaContext*>(data)->stop.load(std::memory_order_relaxed); }, dca);
    return reinterpret_cast<jlong>(dca);
}

// May be called from any thread while nativeGenerateCounted runs on another. The Kotlin side guarantees
// the handle is not freed during this call (LlamaCppBackend.requestStop/unload share a lock).
JNIEXPORT void JNICALL
Java_ai_droidcommand_llm_local_android_LlamaCppBackend_nativeRequestStop(JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    auto* dca = reinterpret_cast<DcaContext*>(handle);
    if (dca != nullptr) dca->stop.store(true, std::memory_order_relaxed);
}

JNIEXPORT jint JNICALL
Java_ai_droidcommand_llm_local_android_LlamaCppBackend_nativeGenerateCounted(
    JNIEnv* env, jobject /*thiz*/, jlong handle, jstring jSystemPrompt, jobjectArray jRoles,
    jobjectArray jContents, jint maxTokens, jdouble temperature, jstring jGrammar, jobject sink) {
    auto* dca = reinterpret_cast<DcaContext*>(handle);
    if (dca == nullptr) {
        throwInferenceException(env, "generate() called with no loaded model");
        return -1;
    }

    dca->stop.store(false, std::memory_order_relaxed);

    jclass sinkClass = env->GetObjectClass(sink);
    jmethodID onTokenMethod = env->GetMethodID(sinkClass, "onToken", "([B)Z");
    if (onTokenMethod == nullptr) return -1; // GetMethodID already threw.

    // Build the llama_chat_message list: an optional system prompt first, then the turns.
    std::vector<llama_chat_message> messages;
    std::vector<std::string> roleStorage;
    std::vector<std::string> contentStorage;
    jsize turnCount = env->GetArrayLength(jRoles);
    size_t capacity = static_cast<size_t>(turnCount) + 1;
    roleStorage.reserve(capacity);
    contentStorage.reserve(capacity);
    messages.reserve(capacity);

    if (jSystemPrompt != nullptr) {
        roleStorage.push_back("system");
        const char* chars = env->GetStringUTFChars(jSystemPrompt, nullptr);
        contentStorage.emplace_back(chars);
        env->ReleaseStringUTFChars(jSystemPrompt, chars);
    }
    for (jsize i = 0; i < turnCount; ++i) {
        jstring jRole = static_cast<jstring>(env->GetObjectArrayElement(jRoles, i));
        jstring jContent = static_cast<jstring>(env->GetObjectArrayElement(jContents, i));
        roleStorage.push_back(roleToString(env, jRole));
        const char* chars = env->GetStringUTFChars(jContent, nullptr);
        contentStorage.emplace_back(chars);
        env->ReleaseStringUTFChars(jContent, chars);
        env->DeleteLocalRef(jRole);
        env->DeleteLocalRef(jContent);
    }
    // llama_chat_message stores raw pointers into roleStorage/contentStorage, which must outlive
    // this loop — both vectors are fixed in size above (reserve + sequential push_back), so no
    // reallocation invalidates these pointers before messages is consumed.
    for (size_t i = 0; i < roleStorage.size(); ++i) {
        messages.push_back(llama_chat_message{roleStorage[i].c_str(), contentStorage[i].c_str()});
    }

    std::string prompt;
    if (!renderChatPrompt(dca, messages, &prompt)) {
        throwInferenceException(env, "llama.cpp could not apply a chat template to this conversation");
        return -1;
    }

    std::vector<llama_token> promptTokens = tokenize(dca->vocab, prompt, /*addSpecial=*/true);
    if (promptTokens.empty()) {
        throwInferenceException(env, "tokenization produced no tokens");
        return -1;
    }
    if (promptTokens.size() >= llama_n_ctx(dca->ctx)) {
        throwInferenceException(env, "prompt is longer than the model's context window");
        return -1;
    }

    llama_memory_seq_rm(llama_get_memory(dca->ctx), /*seq_id=*/0, -1, -1);

    // One extended batch holds at most n_batch tokens (llama.cpp sizes it from the context), so the
    // prompt is decoded in pieces of at most n_batch tokens. With the old llama_batch_get_one, handing
    // llama_decode more than n_batch tokens asserted (aborting the whole process, not an error return),
    // which every conversation longer than 512 tokens used to do. The pieces are also where a stop is
    // noticed. Sequence 0 was just cleared, so the prompt starts at position 0.
    BatchExt batch(llama_batch_ext_init(dca->ctx));
    if (!batch) {
        throwInferenceException(env, "llama.cpp could not allocate a batch" + lastErrorSuffix());
        return -1;
    }
    const int32_t nBatch = static_cast<int32_t>(llama_n_batch(dca->ctx));
    const int32_t nPrompt = static_cast<int32_t>(promptTokens.size());
    for (int32_t done = 0; done < nPrompt;) {
        if (dca->stop.load(std::memory_order_relaxed)) return -1; // stopped before the first token: no text, no error
        const int32_t n = std::min(nBatch, nPrompt - done);
        if (!fillBatch(batch.get(), promptTokens.data() + done, n, /*pos0=*/done, /*outputAll=*/false)) {
            throwInferenceException(env, "llama.cpp refused a prompt token batch");
            return -1;
        }
        if (llama_process(dca->ctx, LLAMA_PROCESS_TYPE_DECODE, batch.get()) != 0) {
            if (dca->stop.load(std::memory_order_relaxed)) return -1; // aborted by the stop request
            throwInferenceException(env, "llama_process failed on the prompt" + lastErrorSuffix());
            return -1;
        }
        done += n;
    }
    // Position of the next token to decode: the prompt filled 0..nPrompt-1.
    llama_pos nextPos = static_cast<llama_pos>(nPrompt);

    llama_sampler_chain_params chainParams = llama_sampler_chain_default_params();
    llama_sampler* sampler = llama_sampler_chain_init(chainParams);
    if (jGrammar != nullptr) {
        // The grammar sampler goes first: it removes every token the grammar forbids, and the samplers
        // after it choose among what is left. A grammar llama.cpp cannot parse is an error, never ignored:
        // the caller asked for constrained output and must not get unconstrained text instead.
        const char* chars = env->GetStringUTFChars(jGrammar, nullptr);
        std::string grammar(chars);
        env->ReleaseStringUTFChars(jGrammar, chars);
        llama_sampler* grammarSampler = llama_sampler_init_grammar(dca->vocab, grammar.c_str(), "root");
        if (grammarSampler == nullptr) {
            llama_sampler_free(sampler);
            throwInferenceException(env, "llama.cpp rejected the output grammar");
            return -1;
        }
        llama_sampler_chain_add(sampler, grammarSampler);
    }
    if (temperature > 0.0) {
        llama_sampler_chain_add(sampler, llama_sampler_init_top_k(40));
        llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.95f, 1));
        llama_sampler_chain_add(sampler, llama_sampler_init_temp(static_cast<float>(temperature)));
        llama_sampler_chain_add(sampler, llama_sampler_init_dist(/*seed=*/LLAMA_DEFAULT_SEED));
    } else {
        llama_sampler_chain_add(sampler, llama_sampler_init_greedy());
    }

    jboolean keepGoing = JNI_TRUE;
    int32_t generated = 0;
    llama_token nextToken = 0;
    while (generated < maxTokens && !dca->stop.load(std::memory_order_relaxed)) {
        // llama_sampler_sample already accepts the token it returns. Accepting it a second time here fed every
        // token to the grammar twice, which a grammar rejects by throwing; nothing else in the chain noticed.
        // A C++ exception must not leave a JNI function (it aborts the whole process), so it becomes an
        // InferenceException.
        try {
            nextToken = llama_sampler_sample(sampler, dca->ctx, -1);
        } catch (const std::exception& e) {
            llama_sampler_free(sampler);
            throwInferenceException(env, std::string("sampling failed: ") + e.what());
            return -1;
        }
        if (llama_vocab_is_eog(dca->vocab, nextToken)) break;

        std::string piece = tokenToPiece(dca->vocab, nextToken);
        ++generated;
        if (!piece.empty()) {
            // Raw bytes, not NewStringUTF: a token can end in the middle of a multi-byte UTF-8
            // character, and NewStringUTF (modified UTF-8) mangles or rejects a truncated sequence.
            // The Kotlin side reassembles characters (Utf8StreamDecoder).
            jbyteArray jPiece = env->NewByteArray(static_cast<jsize>(piece.size()));
            env->SetByteArrayRegion(jPiece, 0, static_cast<jsize>(piece.size()), reinterpret_cast<const jbyte*>(piece.data()));
            keepGoing = env->CallBooleanMethod(sink, onTokenMethod, jPiece);
            env->DeleteLocalRef(jPiece);
            if (env->ExceptionCheck() || keepGoing == JNI_FALSE) break;
        }

        if (!fillBatch(batch.get(), &nextToken, 1, nextPos, /*outputAll=*/false)) {
            llama_sampler_free(sampler);
            throwInferenceException(env, "llama.cpp refused a generated token");
            return -1;
        }
        if (llama_process(dca->ctx, LLAMA_PROCESS_TYPE_DECODE, batch.get()) != 0) {
            llama_sampler_free(sampler);
            if (dca->stop.load(std::memory_order_relaxed)) return -1; // aborted by the stop request
            throwInferenceException(env, "llama_process failed during generation" + lastErrorSuffix());
            return -1;
        }
        ++nextPos;
    }

    llama_sampler_free(sampler);
    if (env->ExceptionCheck() || keepGoing == JNI_FALSE || dca->stop.load(std::memory_order_relaxed)) return -1;
    // Includes tokens that produce no bytes or split a UTF-8 character across pieces.
    return generated;
}

JNIEXPORT void JNICALL
Java_ai_droidcommand_llm_local_android_LlamaCppBackend_nativeUnload(JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    freeContext(reinterpret_cast<DcaContext*>(handle));
}

// Phase 5 (core-rag): backs LlamaCppEmbeddingBackend (ai.droidcommand.llm.local.EmbeddingBackend).
// CPU only — the embedding models this seam targets (e.g. nomic-embed-text, ~270MB) are small
// enough that GPU offload is not worth the extra code path. Pooling is left UNSPECIFIED so
// llama.cpp applies the model's OWN trained pooling type from the GGUF hparams (mean for
// nomic-embed-text, CLS for BGE/E5-family models). Forcing MEAN here — as an earlier revision did —
// silently mis-pools a CLS-trained model and degrades its embeddings; any proper embedding GGUF
// declares a non-NONE pooling type, so llama_get_embeddings_seq() below still returns one
// fixed-size vector per call (and nativeEmbed throws a clear error if a model declares NONE, e.g. a
// generative model misused as an embedder). Attention type is left UNSPECIFIED so llama.cpp still
// applies a non-causal mask for encoder-only architectures (e.g. BERT-family models) on its own.
JNIEXPORT jlong JNICALL
Java_ai_droidcommand_llm_local_android_LlamaCppEmbeddingBackend_nativeLoad(
    JNIEnv* env, jobject /*thiz*/, jstring jModelPath, jint contextTokens) {
    ensureBackendInit();

    llama_model_params modelParams = llama_model_default_params();
    modelParams.n_gpu_layers = 0;

    const char* path = env->GetStringUTFChars(jModelPath, nullptr);
    llama_model* model = llama_model_load_from_file(path, modelParams);
    env->ReleaseStringUTFChars(jModelPath, path);
    if (model == nullptr) {
        throwInferenceException(env, "llama.cpp failed to load the embedding model file" + lastErrorSuffix());
        return 0;
    }
    if (llama_model_has_encoder(model) && llama_model_has_decoder(model)) {
        llama_model_free(model);
        throwInferenceException(env, "encoder-decoder models are not supported for embeddings");
        return 0;
    }

    llama_context_params ctxParams = llama_context_default_params();
    // Clamp to the model's trained context: a short-context embedder (e.g. 512 positions) must not be
    // asked for more. nativeEmbed already rejects text that tokenizes past n_ctx.
    const int32_t trainCtx = llama_model_n_ctx_train(model);
    ctxParams.n_ctx = static_cast<uint32_t>(std::max(1, trainCtx > 0 ? std::min(contextTokens, trainCtx) : contextTokens));
    ctxParams.n_batch = ctxParams.n_ctx;
    // Non-causal (encoder-style) models require the ubatch to equal the batch; causal models
    // accept this too, so it is set unconditionally rather than branching on model architecture.
    ctxParams.n_ubatch = ctxParams.n_batch;
    ctxParams.embeddings = true;
    ctxParams.pooling_type = LLAMA_POOLING_TYPE_UNSPECIFIED;
    llama_context* ctx = llama_init_from_model(model, ctxParams);
    if (ctx == nullptr) {
        llama_model_free(model);
        throwInferenceException(env, "llama.cpp failed to create an embedding context");
        return 0;
    }

    auto* dca = new DcaEmbeddingContext();
    dca->model = model;
    dca->ctx = ctx;
    dca->vocab = llama_model_get_vocab(model);
    return reinterpret_cast<jlong>(dca);
}

JNIEXPORT jfloatArray JNICALL
Java_ai_droidcommand_llm_local_android_LlamaCppEmbeddingBackend_nativeEmbed(
    JNIEnv* env, jobject /*thiz*/, jlong handle, jstring jText) {
    auto* dca = reinterpret_cast<DcaEmbeddingContext*>(handle);
    if (dca == nullptr) {
        throwInferenceException(env, "embed() called with no loaded model");
        return nullptr;
    }

    const char* chars = env->GetStringUTFChars(jText, nullptr);
    std::string text(chars);
    env->ReleaseStringUTFChars(jText, chars);

    std::vector<llama_token> tokens = tokenize(dca->vocab, text, /*addSpecial=*/true);
    if (tokens.empty()) {
        throwInferenceException(env, "tokenization produced no tokens");
        return nullptr;
    }
    if (tokens.size() > static_cast<size_t>(llama_n_ctx(dca->ctx))) {
        throwInferenceException(env, "text is longer than the embedding model's context window");
        return nullptr;
    }

    // The embedding context's n_batch is its n_ctx (nativeLoad), and the check above keeps the text
    // within n_ctx, so the whole text fits one batch. Every token's output feeds the pooled sequence vector.
    BatchExt batch(llama_batch_ext_init(dca->ctx));
    if (!batch) {
        throwInferenceException(env, "llama.cpp could not allocate a batch" + lastErrorSuffix());
        return nullptr;
    }
    if (!fillBatch(batch.get(), tokens.data(), static_cast<int32_t>(tokens.size()), /*pos0=*/0, /*outputAll=*/true)) {
        throwInferenceException(env, "llama.cpp refused the embedding token batch");
        return nullptr;
    }

    llama_memory_clear(llama_get_memory(dca->ctx), /*data=*/true);
    int32_t rc = llama_process(dca->ctx, LLAMA_PROCESS_TYPE_DECODE, batch.get());
    if (rc != 0) {
        throwInferenceException(env, "llama_process failed while computing the embedding");
        return nullptr;
    }

    const float* embd = llama_get_embeddings_seq(dca->ctx, /*seq_id=*/0);
    if (embd == nullptr) {
        throwInferenceException(env, "llama.cpp returned no sequence embedding for this model/pooling type");
        return nullptr;
    }
    // n_embd_out, not n_embd: llama.cpp sizes the returned embedding by n_embd_out (they differ for
    // models with an output projection), and its own embedding example reads that many floats.
    int32_t nEmbd = llama_model_n_embd_out(dca->model);
    jfloatArray result = env->NewFloatArray(nEmbd);
    if (result == nullptr) return nullptr; // NewFloatArray already threw (OutOfMemoryError).
    env->SetFloatArrayRegion(result, 0, nEmbd, embd);
    return result;
}

JNIEXPORT void JNICALL
Java_ai_droidcommand_llm_local_android_LlamaCppEmbeddingBackend_nativeUnload(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    freeEmbeddingContext(reinterpret_cast<DcaEmbeddingContext*>(handle));
}

} // extern "C"

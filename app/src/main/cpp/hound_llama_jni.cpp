// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

#include <jni.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstdint>
#include <mutex>
#include <string>
#include <vector>

#include "llama.h"

namespace {

struct HoundHandle {
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    int32_t prefix_len = 0;
    int32_t n_ctx = 0;
    // NEW-C-P2-1: atomic abort flag, checked on every generation step and in
    // every decode chunk. Set from Kotlin (NativeLlamaRuntime.requestAbort /
    // unload) without taking the runtime lock, so an in-flight generation
    // stops promptly instead of blocking unload/persona-apply for up to 256
    // tokens. Cleared at the start of each nativeComplete.
    std::atomic<bool> abort_requested{false};
};

int64_t now_us() {
    using namespace std::chrono;
    return duration_cast<microseconds>(steady_clock::now().time_since_epoch()).count();
}

bool get_utf8(JNIEnv * env, jstring text, std::string & out) {
    if (text == nullptr) return false;
    jclass string_class = env->FindClass("java/lang/String");
    if (string_class == nullptr) {
        env->ExceptionClear();
        return false;
    }
    jmethodID get_bytes = env->GetMethodID(string_class, "getBytes", "(Ljava/lang/String;)[B");
    if (get_bytes == nullptr) {
        env->ExceptionClear();
        env->DeleteLocalRef(string_class);
        return false;
    }
    jstring charset = env->NewStringUTF("UTF-8");
    if (charset == nullptr) {
        env->ExceptionClear();
        env->DeleteLocalRef(string_class);
        return false;
    }
    auto bytes = static_cast<jbyteArray>(env->CallObjectMethod(text, get_bytes, charset));
    env->DeleteLocalRef(charset);
    env->DeleteLocalRef(string_class);
    if (bytes == nullptr || env->ExceptionCheck()) {
        env->ExceptionClear();
        return false;
    }
    const jsize length = env->GetArrayLength(bytes);
    out.resize(static_cast<size_t>(length));
    if (length > 0) {
        env->GetByteArrayRegion(bytes, 0, length, reinterpret_cast<jbyte *>(out.data()));
    }
    env->DeleteLocalRef(bytes);
    return !env->ExceptionCheck();
}

jstring make_java_string(JNIEnv * env, const std::string & bytes) {
    jclass string_class = env->FindClass("java/lang/String");
    if (string_class == nullptr) {
        env->ExceptionClear();
        return nullptr;
    }
    jmethodID init = env->GetMethodID(string_class, "<init>", "([BLjava/lang/String;)V");
    if (init == nullptr) {
        env->ExceptionClear();
        env->DeleteLocalRef(string_class);
        return nullptr;
    }
    jstring charset = env->NewStringUTF("UTF-8");
    auto byte_array = env->NewByteArray(static_cast<jsize>(bytes.size()));
    if (charset == nullptr || byte_array == nullptr) {
        env->ExceptionClear();
        if (charset != nullptr) env->DeleteLocalRef(charset);
        env->DeleteLocalRef(string_class);
        return nullptr;
    }
    if (!bytes.empty()) {
        env->SetByteArrayRegion(byte_array, 0, static_cast<jsize>(bytes.size()),
                                reinterpret_cast<const jbyte *>(bytes.data()));
    }
    auto result = static_cast<jstring>(env->NewObject(string_class, init, byte_array, charset));
    env->DeleteLocalRef(byte_array);
    env->DeleteLocalRef(charset);
    env->DeleteLocalRef(string_class);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return nullptr;
    }
    return result;
}

std::vector<llama_token> tokenize(const llama_vocab * vocab, const std::string & text, bool add_special) {
    std::vector<llama_token> tokens(std::max<size_t>(16, text.size() + 2));
    const int32_t count = llama_tokenize(
        vocab, text.data(), static_cast<int32_t>(text.size()), tokens.data(),
        static_cast<int32_t>(tokens.size()), add_special, false);
    if (count < 0) {
        tokens.resize(static_cast<size_t>(-count));
        const int32_t retry = llama_tokenize(
            vocab, text.data(), static_cast<int32_t>(text.size()), tokens.data(),
            static_cast<int32_t>(tokens.size()), add_special, false);
        if (retry < 0) return {};
        tokens.resize(static_cast<size_t>(retry));
        return tokens;
    }
    tokens.resize(static_cast<size_t>(count));
    return tokens;
}

bool decode_tokens(HoundHandle * handle, const std::vector<llama_token> & tokens, int32_t start_pos, bool logits_on_last) {
    constexpr int32_t kBatch = 512;
    size_t offset = 0;
    while (offset < tokens.size()) {
        if (handle->abort_requested.load()) return false;
        const int32_t chunk = static_cast<int32_t>(std::min<size_t>(kBatch, tokens.size() - offset));
        llama_batch batch = llama_batch_init(chunk, 0, 1);
        batch.n_tokens = chunk;
        for (int32_t i = 0; i < chunk; ++i) {
            batch.token[i] = tokens[offset + static_cast<size_t>(i)];
            batch.pos[i] = start_pos + static_cast<int32_t>(offset) + i;
            batch.n_seq_id[i] = 1;
            batch.seq_id[i][0] = 0;
            batch.logits[i] = (logits_on_last && offset + static_cast<size_t>(i) == tokens.size() - 1) ? 1 : 0;
        }
        const int32_t status = llama_decode(handle->ctx, batch);
        llama_batch_free(batch);
        if (status != 0) return false;
        offset += static_cast<size_t>(chunk);
    }
    return true;
}

std::string token_piece(const llama_vocab * vocab, llama_token token) {
    std::vector<char> buffer(256);
    int32_t count = llama_token_to_piece(vocab, token, buffer.data(), static_cast<int32_t>(buffer.size()), 0, false);
    if (count < 0) {
        buffer.resize(static_cast<size_t>(-count));
        count = llama_token_to_piece(vocab, token, buffer.data(), static_cast<int32_t>(buffer.size()), 0, false);
        if (count < 0) return {};
    }
    return std::string(buffer.data(), static_cast<size_t>(count));
}

HoundHandle * as_handle(jlong handle) {
    return reinterpret_cast<HoundHandle *>(static_cast<intptr_t>(handle));
}

jobject make_reply(JNIEnv * env, const std::string & text, int64_t prefill_ms, bool prefix_reused) {
    jstring java_text = make_java_string(env, text);
    if (java_text == nullptr && !text.empty()) return nullptr;
    jclass reply_class = env->FindClass("com/huntingdog/core/ai/NativeReply");
    if (reply_class == nullptr) {
        env->ExceptionClear();
        if (java_text != nullptr) env->DeleteLocalRef(java_text);
        return nullptr;
    }
    jmethodID init = env->GetMethodID(reply_class, "<init>", "(Ljava/lang/String;JZ)V");
    if (init == nullptr) {
        env->ExceptionClear();
        env->DeleteLocalRef(reply_class);
        if (java_text != nullptr) env->DeleteLocalRef(java_text);
        return nullptr;
    }
    jobject reply = env->NewObject(reply_class, init, java_text, static_cast<jlong>(prefill_ms),
                                    static_cast<jboolean>(prefix_reused ? JNI_TRUE : JNI_FALSE));
    env->DeleteLocalRef(reply_class);
    if (java_text != nullptr) env->DeleteLocalRef(java_text);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return nullptr;
    }
    return reply;
}

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_huntingdog_core_ai_NativeLlamaJni_nativeLoad(JNIEnv * env, jclass clazz, jstring model_path,
                                                      jint context_tokens, jint threads) {
    (void) clazz;
    try {
        static std::once_flag backend_once;
        std::call_once(backend_once, []() { llama_backend_init(); });
        std::string path;
        if (!get_utf8(env, model_path, path) || path.empty()) return 0;
        llama_model_params model_params = llama_model_default_params();
        model_params.n_gpu_layers = 0;
        model_params.use_mmap = true;
        llama_model * model = llama_model_load_from_file(path.c_str(), model_params);
        if (model == nullptr) return 0;
        llama_context_params ctx_params = llama_context_default_params();
        ctx_params.n_ctx = context_tokens > 0 ? static_cast<uint32_t>(context_tokens) : 0;
        ctx_params.n_batch = 512;
        ctx_params.n_ubatch = 512;
        ctx_params.n_threads = threads;
        ctx_params.n_threads_batch = threads;
        llama_context * ctx = llama_init_from_model(model, ctx_params);
        if (ctx == nullptr) {
            llama_model_free(model);
            return 0;
        }
        auto * handle = new HoundHandle();
        handle->model = model;
        handle->ctx = ctx;
        handle->prefix_len = 0;
        handle->n_ctx = static_cast<int32_t>(llama_n_ctx(ctx));
        return static_cast<jlong>(reinterpret_cast<intptr_t>(handle));
    } catch (...) {
        return 0;
    }
}

JNIEXPORT jintArray JNICALL
Java_com_huntingdog_core_ai_NativeLlamaJni_nativeTokenize(JNIEnv * env, jclass clazz, jlong handle_value,
                                                          jstring text) {
    (void) clazz;
    HoundHandle * handle = as_handle(handle_value);
    if (handle == nullptr || handle->ctx == nullptr) {
        return nullptr;
    }
    std::string utf8;
    if (!get_utf8(env, text, utf8)) return nullptr;
    const llama_vocab * vocab = llama_model_get_vocab(handle->model);
    std::vector<llama_token> tokens = tokenize(vocab, utf8, false);
    // NEW-C-P3-2: a failed tokenisation used to return an empty array, which
    // the Kotlin side could not distinguish from a genuinely empty token
    // stream — the failure then surfaced as an empty model reply. Return
    // null instead so the caller throws "model could not process this
    // prompt".
    if (tokens.empty() && !utf8.empty()) return nullptr;
    jintArray result = env->NewIntArray(static_cast<jsize>(tokens.size()));
    if (result != nullptr && !tokens.empty()) {
        env->SetIntArrayRegion(result, 0, static_cast<jsize>(tokens.size()), tokens.data());
    }
    return result;
}

JNIEXPORT jlong JNICALL
Java_com_huntingdog_core_ai_NativeLlamaJni_nativeReplaceStaticPrefix(JNIEnv * env, jclass clazz,
                                                                     jlong handle_value,
                                                                     jintArray tokens_array) {
    (void) clazz;
    HoundHandle * handle = as_handle(handle_value);
    if (handle == nullptr || handle->ctx == nullptr || tokens_array == nullptr) return 0;
    const jsize length = env->GetArrayLength(tokens_array);
    std::vector<llama_token> tokens(static_cast<size_t>(length));
    if (length > 0) {
        env->GetIntArrayRegion(tokens_array, 0, length, tokens.data());
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            return 0;
        }
    }
    if (static_cast<int32_t>(tokens.size()) > handle->n_ctx) return 0;
    llama_memory_clear(llama_get_memory(handle->ctx), false);
    handle->prefix_len = 0;
    const int64_t start = now_us();
    const bool ok = decode_tokens(handle, tokens, 0, false);
    const int64_t elapsed_ms = (now_us() - start) / 1000;
    if (!ok) {
        llama_memory_clear(llama_get_memory(handle->ctx), false);
        handle->prefix_len = 0;
        return 0;
    }
    handle->prefix_len = static_cast<int32_t>(tokens.size());
    return static_cast<jlong>(elapsed_ms);
}

JNIEXPORT jobject JNICALL
Java_com_huntingdog_core_ai_NativeLlamaJni_nativeComplete(JNIEnv * env, jclass clazz, jlong handle_value,
                                                          jstring prompt, jint max_output_tokens) {
    (void) clazz;
    HoundHandle * handle = as_handle(handle_value);
    // NEW-C-P3-2: every failure below used to return an empty reply, which
    // ask() presented as a normal (blank) model response. Return null
    // instead; the Kotlin side throws "model could not process this prompt".
    // A genuinely empty generation (immediate EOG) still returns a reply
    // object with empty text.
    if (handle == nullptr || handle->ctx == nullptr) {
        return nullptr;
    }
    handle->abort_requested.store(false);
    const bool prefix_reused = handle->prefix_len > 0;
    std::string prompt_text;
    if (!get_utf8(env, prompt, prompt_text)) {
        return nullptr;
    }
    const llama_vocab * vocab = llama_model_get_vocab(handle->model);
    std::vector<llama_token> prompt_tokens = tokenize(vocab, prompt_text, handle->prefix_len == 0);
    const int32_t needed = handle->prefix_len + static_cast<int32_t>(prompt_tokens.size()) + max_output_tokens;
    if (prompt_tokens.empty() || needed > handle->n_ctx) {
        return nullptr;
    }
    llama_memory_seq_rm(llama_get_memory(handle->ctx), 0, handle->prefix_len, -1);
    const int64_t start = now_us();
    if (!decode_tokens(handle, prompt_tokens, handle->prefix_len, true)) {
        return nullptr;
    }
    const int64_t prefill_ms = (now_us() - start) / 1000;
    llama_sampler * sampler = llama_sampler_init_greedy();
    if (sampler == nullptr) return nullptr;
    std::string output;
    llama_sampler_accept(sampler, prompt_tokens.back());
    llama_token current = llama_sampler_sample(sampler, handle->ctx, -1);
    int32_t position = handle->prefix_len + static_cast<int32_t>(prompt_tokens.size());
    for (int32_t generated = 0; generated < max_output_tokens; ++generated) {
        if (handle->abort_requested.load()) {
            llama_sampler_free(sampler);
            return nullptr;
        }
        if (llama_vocab_is_eog(vocab, current)) break;
        output += token_piece(vocab, current);
        if (generated + 1 >= max_output_tokens) break;
        std::vector<llama_token> single{current};
        if (!decode_tokens(handle, single, position, true)) break;
        ++position;
        llama_sampler_accept(sampler, current);
        current = llama_sampler_sample(sampler, handle->ctx, -1);
    }
    llama_sampler_free(sampler);
    return make_reply(env, output, prefill_ms, prefix_reused);
}

JNIEXPORT void JNICALL
Java_com_huntingdog_core_ai_NativeLlamaJni_nativeAbort(JNIEnv * env, jclass clazz, jlong handle_value) {
    (void) env;
    (void) clazz;
    HoundHandle * handle = as_handle(handle_value);
    if (handle == nullptr) return;
    handle->abort_requested.store(true);
}

JNIEXPORT void JNICALL
Java_com_huntingdog_core_ai_NativeLlamaJni_nativeUnload(JNIEnv * env, jclass clazz, jlong handle_value) {
    (void) env;
    (void) clazz;
    HoundHandle * handle = as_handle(handle_value);
    if (handle == nullptr) return;
    if (handle->ctx != nullptr) llama_free(handle->ctx);
    if (handle->model != nullptr) llama_model_free(handle->model);
    delete handle;
}

}  // extern "C"

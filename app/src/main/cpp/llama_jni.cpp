#include <jni.h>
#include <algorithm>
#include <cstdint>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>
#include "llama.h"

namespace {
std::mutex g_mutex;
llama_model * g_model = nullptr;
llama_context * g_context = nullptr;
llama_sampler * g_sampler = nullptr;

void release_locked() {
    if (g_sampler) { llama_sampler_free(g_sampler); g_sampler = nullptr; }
    if (g_context) { llama_free(g_context); g_context = nullptr; }
    if (g_model) { llama_model_free(g_model); g_model = nullptr; }
}
jstring java_string(JNIEnv * env, const std::string & value) {
    return env->NewStringUTF(value.c_str());
}
void throw_state(JNIEnv * env, const std::string & message) {
    jclass type = env->FindClass("java/lang/IllegalStateException");
    if (type) env->ThrowNew(type, message.c_str());
}
}

extern "C" JNIEXPORT jstring JNICALL
Java_ai_overmind_app_LlamaCppRuntime_nativeVersion(JNIEnv * env, jobject) {
    return java_string(env, std::string("llama.cpp ") + llama_version());
}

extern "C" JNIEXPORT jstring JNICALL
Java_ai_overmind_app_LlamaCppRuntime_nativeLoadModel(
        JNIEnv * env, jobject, jstring path_value, jint context_size, jint thread_count) {
    if (!path_value) { throw_state(env, "Đường dẫn GGUF đang trống."); return nullptr; }
    const char * path = env->GetStringUTFChars(path_value, nullptr);
    if (!path) return nullptr;
    std::lock_guard<std::mutex> lock(g_mutex);
    release_locked();
    llama_backend_init();
    llama_model_params model_params = llama_model_default_params();
    model_params.n_gpu_layers = 0;
    g_model = llama_model_load_from_file(path, model_params);
    env->ReleaseStringUTFChars(path_value, path);
    if (!g_model) {
        throw_state(env, "llama.cpp không nạp được GGUF. Model có thể không tương thích hoặc vượt quá RAM khả dụng.");
        return nullptr;
    }
    llama_context_params context_params = llama_context_default_params();
    context_params.n_ctx = static_cast<uint32_t>(std::clamp(context_size, 512, 4096));
    context_params.n_batch = 512;
    context_params.n_ubatch = 128;
    context_params.n_threads = std::clamp(thread_count, 1, 4);
    context_params.n_threads_batch = std::clamp(thread_count, 1, 4);
    g_context = llama_init_from_model(g_model, context_params);
    if (!g_context) {
        release_locked();
        throw_state(env, "Model đã nạp nhưng không tạo được context. Hãy giảm context hoặc dùng model nhỏ hơn.");
        return nullptr;
    }
    g_sampler = llama_sampler_chain_init(llama_sampler_chain_default_params());
    if (!g_sampler) {
        release_locked();
        throw_state(env, "Không khởi tạo được bộ lấy mẫu token.");
        return nullptr;
    }
    llama_sampler_chain_add(g_sampler, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(g_sampler, llama_sampler_init_top_p(0.90f, 1));
    llama_sampler_chain_add(g_sampler, llama_sampler_init_temp(0.70f));
    llama_sampler_chain_add(g_sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    return java_string(env, std::string("Đã nạp GGUF bằng ") + llama_version());
}

extern "C" JNIEXPORT jstring JNICALL
Java_ai_overmind_app_LlamaCppRuntime_nativeGenerate(
        JNIEnv * env, jobject, jstring prompt_value, jint max_tokens) {
    if (!prompt_value) { throw_state(env, "Prompt đang trống."); return nullptr; }
    const char * prompt = env->GetStringUTFChars(prompt_value, nullptr);
    if (!prompt) return nullptr;
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_model || !g_context || !g_sampler) {
        env->ReleaseStringUTFChars(prompt_value, prompt);
        throw_state(env, "Chưa nạp model llama.cpp.");
        return nullptr;
    }
    const char * chat_template = llama_model_chat_template(g_model, nullptr);
    std::string formatted_prompt = prompt;
    if (chat_template && chat_template[0] != '\\0') {
        llama_chat_message message = {"user", prompt};
        const int32_t template_size = llama_chat_apply_template(
            chat_template, &message, 1, true, nullptr, 0);
        if (template_size > 0 && template_size < 96 * 1024) {
            std::vector<char> formatted(static_cast<size_t>(template_size) + 1);
            const int32_t written = llama_chat_apply_template(
                chat_template, &message, 1, true, formatted.data(), static_cast<int32_t>(formatted.size()));
            if (written > 0 && written < static_cast<int32_t>(formatted.size())) {
                formatted_prompt.assign(formatted.data(), static_cast<size_t>(written));
            }
        }
    }
    const llama_vocab * vocab = llama_model_get_vocab(g_model);
    const int32_t required = llama_tokenize(vocab, formatted_prompt.c_str(),
                                            static_cast<int32_t>(formatted_prompt.size()),
                                            nullptr, 0, true, true);
    if (required == INT32_MIN || required >= 4096) {
        env->ReleaseStringUTFChars(prompt_value, prompt);
        throw_state(env, "Prompt quá dài.");
        return nullptr;
    }
    std::vector<llama_token> tokens(static_cast<size_t>(-required));
    const int32_t token_count = llama_tokenize(vocab, formatted_prompt.c_str(), static_cast<int32_t>(formatted_prompt.size()),
                                               tokens.data(), static_cast<int32_t>(tokens.size()), true, true);
    env->ReleaseStringUTFChars(prompt_value, prompt);
    if (token_count <= 0 || token_count > 512) {
        throw_state(env, "Prompt vượt giới hạn 512 token của bản runtime đầu tiên.");
        return nullptr;
    }
    if (static_cast<uint32_t>(token_count + 8) >= llama_n_ctx(g_context)) {
        throw_state(env, "Prompt vượt giới hạn context hiện tại.");
        return nullptr;
    }
    llama_memory_clear(llama_get_memory(g_context), true);
    llama_sampler_reset(g_sampler);
    llama_batch batch = llama_batch_get_one(tokens.data(), token_count);
    if (llama_decode(g_context, batch) != 0) {
        throw_state(env, "llama.cpp không xử lý được prompt.");
        return nullptr;
    }
    std::string output;
    std::vector<char> piece(16 * 1024);
    const int limit = std::clamp(max_tokens, 1, 512);
    for (int i = 0; i < limit; ++i) {
        const llama_token token = llama_sampler_sample(g_sampler, g_context, -1);
        if (llama_vocab_is_eog(vocab, token)) break;
        llama_sampler_accept(g_sampler, token);
        const int32_t piece_size = llama_token_to_piece(vocab, token, piece.data(),
                                                        static_cast<int32_t>(piece.size()), 0, true);
        if (piece_size > 0) output.append(piece.data(), static_cast<size_t>(piece_size));
        batch = llama_batch_get_one(const_cast<llama_token *>(&token), 1);
        if (llama_decode(g_context, batch) != 0) break;
    }
    if (output.empty()) { throw_state(env, "Model không sinh ra token văn bản."); return nullptr; }
    return java_string(env, output);
}

extern "C" JNIEXPORT void JNICALL
Java_ai_overmind_app_LlamaCppRuntime_nativeRelease(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    release_locked();
}

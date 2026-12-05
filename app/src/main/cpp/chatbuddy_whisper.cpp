#include <jni.h>
#include <android/log.h>

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <exception>
#include <mutex>
#include <string>
#include <vector>
#include "whisper.h"

namespace {
constexpr char kLogTag[] = "ChatBuddyWhisper";
constexpr int kThreadCount = 4;
whisper_context *g_context = nullptr;
std::mutex g_mutex;
std::atomic<int64_t> g_cancelled_request{0};

void freeContext() {
    if (g_context != nullptr) {
        whisper_free(g_context);
        g_context = nullptr;
    }
}

std::string readString(JNIEnv *env, jstring value) {
    if (value == nullptr) return {};
    const char *chars = env->GetStringUTFChars(value, nullptr);
    if (chars == nullptr) return {};
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}

// Whisper produces ordinary UTF-8. NewStringUTF accepts modified UTF-8, not arbitrary
// Unicode transcripts; decode with Java's UTF-8 constructor instead.
jstring utf8String(JNIEnv *env, const std::string &text) {
    jbyteArray bytes = env->NewByteArray(static_cast<jsize>(text.size()));
    if (bytes == nullptr) return nullptr;
    env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(text.size()),
                           reinterpret_cast<const jbyte *>(text.data()));
    if (env->ExceptionCheck()) {
        env->DeleteLocalRef(bytes);
        return nullptr;
    }
    jclass cls = env->FindClass("java/lang/String");
    if (cls == nullptr) {
        env->DeleteLocalRef(bytes);
        return nullptr;
    }
    jmethodID constructor = env->GetMethodID(cls, "<init>", "([BLjava/lang/String;)V");
    if (constructor == nullptr) {
        env->DeleteLocalRef(bytes);
        env->DeleteLocalRef(cls);
        return nullptr;
    }
    jstring charset = env->NewStringUTF("UTF-8");
    auto result = charset == nullptr ? nullptr :
        static_cast<jstring>(env->NewObject(cls, constructor, bytes, charset));
    env->DeleteLocalRef(bytes);
    env->DeleteLocalRef(charset);
    env->DeleteLocalRef(cls);
    return result;
}

jobject decodeResult(JNIEnv *env, int status, const std::string &text = {},
                     const std::string &language = {}) {
    jclass cls = env->FindClass("com/chatbuddy/ai/voice/WhisperDecodeResult");
    if (cls == nullptr) return nullptr;
    jmethodID constructor = env->GetMethodID(cls, "<init>", "(ILjava/lang/String;Ljava/lang/String;)V");
    if (constructor == nullptr) {
        env->DeleteLocalRef(cls);
        return nullptr;
    }
    jstring transcript = utf8String(env, text);
    if (transcript == nullptr) {
        env->DeleteLocalRef(cls);
        return nullptr;
    }
    jstring tag = utf8String(env, language);
    jobject result = tag == nullptr ? nullptr : env->NewObject(cls, constructor, status, transcript, tag);
    env->DeleteLocalRef(transcript);
    env->DeleteLocalRef(tag);
    env->DeleteLocalRef(cls);
    return result;
}

bool abortDecode(void *data) {
    return g_cancelled_request.load() == *static_cast<int64_t *>(data);
}
} // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_com_chatbuddy_ai_voice_WhisperNative_nativeInit(JNIEnv *, jclass) {
    return JNI_TRUE;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_chatbuddy_ai_voice_WhisperNative_nativeLoad(JNIEnv *env, jclass, jstring model_path) {
    const std::string path = readString(env, model_path);
    if (path.empty()) return 1;
    std::lock_guard<std::mutex> lock(g_mutex);
    freeContext();
    whisper_context_params params = whisper_context_default_params();
    params.use_gpu = false;
    params.flash_attn = false;
    g_context = whisper_init_from_file_with_params(path.c_str(), params);
    return g_context == nullptr ? 2 : 0;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_chatbuddy_ai_voice_WhisperNative_nativeIsLoaded(JNIEnv *, jclass) {
    std::lock_guard<std::mutex> lock(g_mutex);
    return g_context != nullptr ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_chatbuddy_ai_voice_WhisperNative_nativeCancel(JNIEnv *, jclass, jlong request) {
    // Never wait on the inference mutex to cancel inference.
    g_cancelled_request.store(static_cast<int64_t>(request));
}

extern "C" JNIEXPORT jobject JNICALL
Java_com_chatbuddy_ai_voice_WhisperNative_nativeTranscribe(
        JNIEnv *env, jclass, jshortArray samples, jstring language, jboolean partial,
        jlong request) {
    std::lock_guard<std::mutex> lock(g_mutex);
    int64_t request_id = static_cast<int64_t>(request);
    if (abortDecode(&request_id)) return decodeResult(env, 3);
    if (g_context == nullptr || samples == nullptr) return decodeResult(env, 2);
    const jsize sample_count = env->GetArrayLength(samples);
    if (sample_count <= 0) return decodeResult(env, 1);
    try {
        std::vector<jshort> input(static_cast<size_t>(sample_count));
        env->GetShortArrayRegion(samples, 0, sample_count, input.data());
        if (env->ExceptionCheck()) return nullptr;
        std::vector<float> pcm(static_cast<size_t>(sample_count));
        std::transform(input.begin(), input.end(), pcm.begin(), [](jshort value) {
            return static_cast<float>(value) / 32768.0f;
        });
        const std::string language_tag = readString(env, language);
        if (!language_tag.empty() && language_tag != "auto" &&
            whisper_lang_id(language_tag.c_str()) < 0) return decodeResult(env, 2);

        whisper_full_params params = whisper_full_default_params(
            partial ? WHISPER_SAMPLING_GREEDY : WHISPER_SAMPLING_BEAM_SEARCH);
        params.n_threads = kThreadCount;
        params.language = language_tag.empty() ? "auto" : language_tag.c_str();
        // detect_language=true is detection ONLY: whisper_full returns before transcription.
        params.detect_language = false;
        params.translate = false;
        params.no_context = true;
        params.no_timestamps = true;
        params.print_special = false;
        params.print_progress = false;
        params.print_realtime = false;
        params.print_timestamps = false;
        params.suppress_blank = true;
        params.suppress_nst = true;
        params.temperature = 0.0f;
        params.temperature_inc = 0.0f;
        params.logprob_thold = -1.0f;
        params.no_speech_thold = 0.6f;
        params.beam_search.beam_size = 3;
        params.abort_callback = abortDecode;
        params.abort_callback_user_data = &request_id;

        const int code = whisper_full(g_context, params, pcm.data(), sample_count);
        if (abortDecode(&request_id)) return decodeResult(env, 3);
        if (code != 0) {
            __android_log_write(ANDROID_LOG_ERROR, kLogTag, "Whisper decode failed");
            return decodeResult(env, 2);
        }
        std::string text;
        for (int segment = 0; segment < whisper_full_n_segments(g_context); ++segment) {
            float log_probability = 0;
            int token_count = 0;
            for (int token = 0; token < whisper_full_n_tokens(g_context, segment); ++token) {
                const auto data = whisper_full_get_token_data(g_context, segment, token);
                if (data.id >= whisper_token_eot(g_context)) continue;
                log_probability += std::log(std::max(data.p, 1e-9f));
                ++token_count;
            }
            const float no_speech = whisper_full_get_segment_no_speech_prob(g_context, segment);
            const float average = token_count > 0 ? log_probability / token_count : -100.0f;
            // These checks use model output, not a blacklist of legitimate travel phrases.
            if (token_count == 0 || average < params.logprob_thold ||
                (no_speech > params.no_speech_thold && average < -0.5f)) continue;
            const char *recognized = whisper_full_get_segment_text(g_context, segment);
            if (recognized != nullptr) text.append(recognized);
        }
        const char *detected = whisper_lang_str(whisper_full_lang_id(g_context));
        return decodeResult(env, text.empty() ? 1 : 0, text, detected != nullptr ? detected : "");
    } catch (const std::exception &) {
        __android_log_write(ANDROID_LOG_ERROR, kLogTag, "Whisper decode allocation/runtime failure");
        return decodeResult(env, 2);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_chatbuddy_ai_voice_WhisperNative_nativeClose(JNIEnv *, jclass) {
    std::lock_guard<std::mutex> lock(g_mutex);
    freeContext();
}

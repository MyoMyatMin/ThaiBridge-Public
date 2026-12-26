#include <jni.h>
#include <whisper.h>

#include <cstdint>
#include <cstring>
#include <exception>
#include <mutex>
#include <string>
#include <vector>

namespace {
constexpr jsize max_chunk_frames = 10 * WHISPER_SAMPLE_RATE;

void fail(JNIEnv *env, const char *message) {
    env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), message);
}

whisper_context *context(jlong handle) {
    return reinterpret_cast<whisper_context *>(static_cast<intptr_t>(handle));
}
}

extern "C" JNIEXPORT jlong JNICALL Java_org_thaibridge_app_WhisperNative_open(
        JNIEnv *env, jobject, jstring path) {
    const char *file = env->GetStringUTFChars(path, nullptr);
    if (!file) return 0;
    whisper_context *ctx = nullptr;
    try {
        static std::once_flag logging;
        std::call_once(logging, [] {
            whisper_log_set([](ggml_log_level, const char *, void *) {}, nullptr);
        });
        auto params = whisper_context_default_params();
        params.use_gpu = false;
        params.flash_attn = false;
        ctx = whisper_init_from_file_with_params(file, params);
    } catch (const std::exception &) {
        // Keep filesystem paths and decoder internals out of user-facing errors and logs.
    }
    env->ReleaseStringUTFChars(path, file);
    if (ctx && (!whisper_is_multilingual(ctx) || std::strcmp(whisper_model_type_readable(ctx), "base") != 0)) {
        whisper_free(ctx);
        ctx = nullptr;
    }
    if (!ctx) fail(env, "Whisper Base native initialization failed.");
    return static_cast<jlong>(reinterpret_cast<intptr_t>(ctx));
}

namespace {
jbyteArray decode(JNIEnv *env, jlong handle, jshortArray pcm, int audio_context) {
    const jsize frames = env->GetArrayLength(pcm);
    if (!handle || frames <= 0 || frames > max_chunk_frames) {
        fail(env, "Invalid Whisper inference input.");
        return nullptr;
    }
    try {
        std::vector<jshort> samples(frames);
        env->GetShortArrayRegion(pcm, 0, frames, samples.data());
        if (env->ExceptionCheck()) return nullptr;
        std::vector<float> normalized(frames);
        for (jsize i = 0; i < frames; ++i) normalized[i] = samples[i] / 32768.0f;

        auto p = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
        p.audio_ctx = audio_context;
        p.language = "th";
        p.translate = false;
        p.detect_language = false;
        p.no_context = true;
        p.n_max_text_ctx = 0;
        p.n_threads = 4;
        p.greedy.best_of = 1;
        p.temperature = 0.0f;
        p.temperature_inc = 0.0f;
        p.print_progress = false;
        p.print_realtime = false;
        p.print_timestamps = false;
        p.print_special = false;

        auto *ctx = context(handle);
        if (whisper_full(ctx, p, normalized.data(), frames) != 0) {
            fail(env, "Whisper inference failed.");
            return nullptr;
        }
        std::string text;
        for (int i = 0; i < whisper_full_n_segments(ctx); ++i) {
            text += whisper_full_get_segment_text(ctx, i);
        }
        auto bytes = env->NewByteArray(static_cast<jsize>(text.size()));
        if (bytes && !text.empty()) {
            env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(text.size()),
                                    reinterpret_cast<const jbyte *>(text.data()));
        }
        return bytes;
    } catch (const std::exception &) {
        fail(env, "Whisper inference failed.");
        return nullptr;
    }
}

}

extern "C" JNIEXPORT jbyteArray JNICALL Java_org_thaibridge_app_WhisperNative_decode(
        JNIEnv *env, jobject, jlong handle, jshortArray pcm) {
    return decode(env, handle, pcm, 0);
}

#ifdef THAIBRIDGE_WHISPER_HOST_TEST
extern "C" JNIEXPORT jbyteArray JNICALL Java_org_thaibridge_app_WhisperFault_decodeInvalidContext(
        JNIEnv *env, jobject, jlong handle, jshortArray pcm) {
    // Exceeds Base's audio context. Exercise the runtime's nonzero return through the same JNI path.
    return decode(env, handle, pcm, 1600);
}
#endif

extern "C" JNIEXPORT void JNICALL Java_org_thaibridge_app_WhisperNative_close(
        JNIEnv *, jobject, jlong handle) {
    if (handle) whisper_free(context(handle));
}

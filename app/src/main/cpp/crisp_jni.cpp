#include <jni.h>
#include <memory>
#include <stdexcept>
#include <string>
#include <vector>
#include "crisp_jni_common.h"
#include "jni_text.h"
#include "utterlane_engine.h"

extern "C" JNIEXPORT jlong JNICALL
Java_io_github_lrq3000_utterlane_asr_CrispParakeetBackend_openNative(JNIEnv* env, jobject, jstring path, jint threads) {
    if (!requireEngineCompatible(env)) return 0;
    if (threads < 1 || threads > 32) { error(env, "Invalid ASR thread count"); return 0; }
    const char* filename = env->GetStringUTFChars(path, nullptr);
    if (!filename) return 0;
    utterlane_parakeet_context* context = nullptr;
    try { context = utterlane_parakeet_open(filename, threads); }
    catch (const std::exception& e) { error(env, e.what()); }
    env->ReleaseStringUTFChars(path, filename);
    if (!context && !env->ExceptionCheck()) error(env, engineErrorOr("Cannot load the selected GGUF model"));
    return reinterpret_cast<jlong>(context);
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_io_github_lrq3000_utterlane_asr_CrispParakeetBackend_decodeNative(JNIEnv* env, jobject, jlong handle, jfloatArray audio) {
    auto* context = reinterpret_cast<utterlane_parakeet_context*>(handle);
    const int count = env->GetArrayLength(audio);
    if (!context || count <= 0 || count > 192000) { error(env, "Invalid bounded native inference input"); return nullptr; }
    std::vector<float> pcm(static_cast<size_t>(count));
    env->GetFloatArrayRegion(audio, 0, count, pcm.data());
    try {
        std::unique_ptr<utterlane_parakeet_result, decltype(&utterlane_parakeet_result_free)> result(
            utterlane_parakeet_transcribe(context, pcm.data(), count), utterlane_parakeet_result_free);
        if (!result) { error(env, engineErrorOr("GGUF transcription failed")); return nullptr; }
        const int n_tokens = utterlane_parakeet_result_token_count(result.get());
        if (n_tokens < 0) { error(env, "Invalid transcription result"); return nullptr; }
        auto pieces = env->NewObjectArray(n_tokens, env->FindClass("java/lang/String"), nullptr);
        auto times = env->NewFloatArray(n_tokens);
        auto ends = env->NewFloatArray(n_tokens);
        std::vector<jfloat> timestamps(static_cast<size_t>(n_tokens));
        std::vector<jfloat> end_times(static_cast<size_t>(n_tokens));
        for (int i = 0; i < n_tokens; ++i) {
            auto piece = utf8(env, utterlane_parakeet_result_token_text(result.get(), i));
            env->SetObjectArrayElement(pieces, i, piece);
            env->DeleteLocalRef(piece);
            // The facade reports centiseconds while the shared Kotlin pipeline uses seconds.
            timestamps[static_cast<size_t>(i)] = static_cast<float>(utterlane_parakeet_result_token_t0_cs(result.get(), i)) / 100.0f;
            end_times[static_cast<size_t>(i)] = static_cast<float>(utterlane_parakeet_result_token_t1_cs(result.get(), i)) / 100.0f;
        }
        env->SetFloatArrayRegion(times, 0, n_tokens, timestamps.data());
        env->SetFloatArrayRegion(ends, 0, n_tokens, end_times.data());
        auto values = env->NewObjectArray(3, env->FindClass("java/lang/Object"), nullptr);
        env->SetObjectArrayElement(values, 0, pieces); env->SetObjectArrayElement(values, 1, times);
        env->SetObjectArrayElement(values, 2, ends);
        env->DeleteLocalRef(pieces); env->DeleteLocalRef(times); env->DeleteLocalRef(ends);
        return values;
    } catch (const std::exception& e) { error(env, e.what()); return nullptr; }
}

namespace {
struct ParakeetProgressWork {
    JNIEnv* env;
    jobject owner;
    jmethodID method;
    static void report(int64_t completed, const char* stage, void* pointer) {
        auto* self = static_cast<ParakeetProgressWork*>(pointer);
        if (!self || !stage || self->env->ExceptionCheck()) return;
        jstring label = self->env->NewStringUTF(stage);
        if (!label) return;
        self->env->CallVoidMethod(self->owner, self->method, static_cast<jlong>(completed), label);
        self->env->DeleteLocalRef(label);
    }
};
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_io_github_lrq3000_utterlane_asr_CrispParakeetBackend_decodePreciseNative(
    JNIEnv* env, jobject object, jlong handle, jfloatArray audio, jint left, jint right) {
    auto* context = reinterpret_cast<utterlane_parakeet_context*>(handle);
    const int count = env->GetArrayLength(audio);
    if (!context || count <= 0 || count > 19200000 || left < 0 || right < 0) {
        error(env, "Invalid precise inference input");
        return nullptr;
    }
    std::vector<float> pcm(static_cast<size_t>(count));
    env->GetFloatArrayRegion(audio, 0, count, pcm.data());
    try {
        auto cls = env->GetObjectClass(object);
        auto method = env->GetMethodID(cls, "onNativeProgress", "(JLjava/lang/String;)V");
        env->DeleteLocalRef(cls);
        ParakeetProgressWork work{env, object, method};
        std::unique_ptr<utterlane_parakeet_result, decltype(&utterlane_parakeet_result_free)> result(
            utterlane_parakeet_transcribe_local(
                context, pcm.data(), count, static_cast<int>(left), static_cast<int>(right),
                method ? &ParakeetProgressWork::report : nullptr, method ? &work : nullptr),
            utterlane_parakeet_result_free);
        if (env->ExceptionCheck()) return nullptr;
        if (!result) {
            error(env, engineErrorOr("GGUF precise transcription failed"));
            return nullptr;
        }
        const int n_tokens = utterlane_parakeet_result_token_count(result.get());
        if (n_tokens < 0 || n_tokens > 131072) {
            error(env, "Invalid precise transcription result");
            return nullptr;
        }
        auto pieces = env->NewObjectArray(n_tokens, env->FindClass("java/lang/String"), nullptr);
        auto times = env->NewFloatArray(n_tokens);
        auto ends = env->NewFloatArray(n_tokens);
        std::vector<jfloat> timestamps(static_cast<size_t>(n_tokens));
        std::vector<jfloat> end_times(static_cast<size_t>(n_tokens));
        for (int i = 0; i < n_tokens; ++i) {
            auto piece = utf8(env, utterlane_parakeet_result_token_text(result.get(), i));
            env->SetObjectArrayElement(pieces, i, piece);
            env->DeleteLocalRef(piece);
            timestamps[static_cast<size_t>(i)] = static_cast<float>(utterlane_parakeet_result_token_t0_cs(result.get(), i)) / 100.0f;
            end_times[static_cast<size_t>(i)] = static_cast<float>(utterlane_parakeet_result_token_t1_cs(result.get(), i)) / 100.0f;
        }
        env->SetFloatArrayRegion(times, 0, n_tokens, timestamps.data());
        env->SetFloatArrayRegion(ends, 0, n_tokens, end_times.data());
        auto values = env->NewObjectArray(3, env->FindClass("java/lang/Object"), nullptr);
        env->SetObjectArrayElement(values, 0, pieces);
        env->SetObjectArrayElement(values, 1, times);
        env->SetObjectArrayElement(values, 2, ends);
        env->DeleteLocalRef(pieces);
        env->DeleteLocalRef(times);
        env->DeleteLocalRef(ends);
        return values;
    } catch (const std::exception& e) {
        error(env, e.what());
        return nullptr;
    }
}

extern "C" JNIEXPORT jlong JNICALL
Java_io_github_lrq3000_utterlane_asr_CrispParakeetBackend_openStreamNative(
    JNIEnv* env, jobject, jlong handle, jint left, jint right, jint chunk_seconds, jint overlap_seconds) {
    auto* context = reinterpret_cast<utterlane_parakeet_context*>(handle);
    if (!context) { error(env, "Model is closed"); return 0; }
    utterlane_parakeet_stream* stream = nullptr;
    try {
        stream = utterlane_parakeet_stream_open(context, static_cast<int>(left), static_cast<int>(right),
            static_cast<int>(chunk_seconds), static_cast<int>(overlap_seconds));
    } catch (const std::exception& e) { error(env, e.what()); }
    if (!stream && !env->ExceptionCheck()) error(env, engineErrorOr("Native streaming initialization failed"));
    return reinterpret_cast<jlong>(stream);
}

extern "C" JNIEXPORT jstring JNICALL
Java_io_github_lrq3000_utterlane_asr_CrispParakeetBackend_pushStreamNative(
    JNIEnv* env, jobject, jlong stream_handle, jfloatArray audio, jboolean final) {
    auto* stream = reinterpret_cast<utterlane_parakeet_stream*>(stream_handle);
    const int count = env->GetArrayLength(audio);
    if (!stream || count < 0 || count > 192000) {
        error(env, "Invalid bounded streaming input");
        return nullptr;
    }
    std::vector<float> pcm(static_cast<size_t>(count));
    if (count > 0) env->GetFloatArrayRegion(audio, 0, count, pcm.data());
    const char* text = utterlane_parakeet_stream_push(stream, count > 0 ? pcm.data() : nullptr, count, final ? 1 : 0);
    if (!text) {
        error(env, engineErrorOr("GGUF streaming transcription failed"));
        return nullptr;
    }
    return utf8(env, text);
}

extern "C" JNIEXPORT jlong JNICALL
Java_io_github_lrq3000_utterlane_asr_CrispParakeetBackend_stableStreamNative(
    JNIEnv*, jobject, jlong stream_handle) {
    return static_cast<jlong>(utterlane_parakeet_stream_stable_samples(
        reinterpret_cast<utterlane_parakeet_stream*>(stream_handle)));
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_lrq3000_utterlane_asr_CrispParakeetBackend_closeStreamNative(JNIEnv*, jobject, jlong stream_handle) {
    if (stream_handle) utterlane_parakeet_stream_close(reinterpret_cast<utterlane_parakeet_stream*>(stream_handle));
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_lrq3000_utterlane_asr_CrispParakeetBackend_closeNative(JNIEnv*, jobject, jlong handle) {
    if (handle) utterlane_parakeet_close(reinterpret_cast<utterlane_parakeet_context*>(handle));
}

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

extern "C" JNIEXPORT void JNICALL
Java_io_github_lrq3000_utterlane_asr_CrispParakeetBackend_closeNative(JNIEnv*, jobject, jlong handle) {
    if (handle) utterlane_parakeet_close(reinterpret_cast<utterlane_parakeet_context*>(handle));
}

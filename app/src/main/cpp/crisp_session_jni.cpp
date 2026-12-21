#include "jni_text.h"
#include "crisp_jni_common.h"
#include "utterlane_engine.h"
#include <memory>
#include <vector>
#include <stdexcept>
#include <array>

namespace {
// The callback is invocation-scoped and runs on the current native inference thread after completed work. It never lets a merely responsive thread renew the watchdog, and no JNIEnv/global Java reference survives the call.
struct SpeakerWork {
    JNIEnv* env;
    jobject owner;
    jmethodID method;
    std::array<jlong, 3> completed{};
    static void report(void* pointer, int stage) {
        auto& self = *static_cast<SpeakerWork*>(pointer);
        if (stage >= 0 && stage < 3 && !self.env->ExceptionCheck())
            self.env->CallVoidMethod(self.owner, self.method, ++self.completed[stage], static_cast<jint>(stage));
    }
};
struct SpeakerWorkLease {
    utterlane_speaker_stream* stream;
    ~SpeakerWorkLease() { utterlane_speaker_stream_set_progress_callback(stream, nullptr, nullptr); }
};
struct AsrWork {
    JNIEnv* env;
    jobject owner;
    jmethodID method;
    static void report(int processed, int, void* pointer) {
        auto& self = *static_cast<AsrWork*>(pointer);
        if (processed > 0 && !self.env->ExceptionCheck())
            self.env->CallVoidMethod(self.owner, self.method, static_cast<jlong>(processed));
    }
};
struct AsrWorkLease {
    utterlane_session* session;
    ~AsrWorkLease() { utterlane_session_set_progress_callback(session, nullptr, nullptr); }
};
std::vector<float> audio(JNIEnv* env, jfloatArray input, bool allowEmpty = false) {
    const int n = env->GetArrayLength(input);
    if (n > 192000 || n < (allowEmpty ? 0 : 1)) throw std::runtime_error("Invalid bounded audio input");
    std::vector<float> pcm(n);
    if (n) env->GetFloatArrayRegion(input, 0, n, pcm.data());
    return pcm;
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_io_github_lrq3000_utterlane_asr_CrispGenericBackend_openNative(JNIEnv* env, jobject, jstring path, jstring codec, jint threads, jstring backend) {
    if (!requireEngineCompatible(env)) return 0;
    if (threads < 1 || threads > 32) { error(env, "Invalid ASR thread count"); return 0; }
    const char* filename = env->GetStringUTFChars(path, nullptr);
    if (!filename) return 0;
    std::string backend_name;
    const char* backend_ptr = nullptr;
    if (backend) {
        const char* raw_backend = env->GetStringUTFChars(backend, nullptr);
        if (!raw_backend) { env->ReleaseStringUTFChars(path, filename); return 0; }
        backend_name.assign(raw_backend);
        env->ReleaseStringUTFChars(backend, raw_backend);
        // Built-in Cohere entries name cohere_v2 explicitly; null keeps the
        // generic GGUF architecture detector for user-added models.
        if (!backend_name.empty()) backend_ptr = backend_name.c_str();
    }
    std::string codec_path;
    const char* codec_ptr = nullptr;
    if (codec) {
        const char* raw_codec = env->GetStringUTFChars(codec, nullptr);
        if (!raw_codec) { env->ReleaseStringUTFChars(path, filename); return 0; }
        codec_path.assign(raw_codec);
        env->ReleaseStringUTFChars(codec, raw_codec);
        // MiMo-ASR and other explicit-companion backends do not discover
        // their audio tokenizer from siblings; configure it BEFORE warm-up.
        codec_ptr = codec_path.c_str();
    }
    utterlane_session* session = nullptr;
    try {
        session = utterlane_session_open(filename, backend_ptr, codec_ptr, threads);
    } catch (const std::exception& e) {
        error(env, e.what());
    }
    env->ReleaseStringUTFChars(path, filename);
    if (!session && !env->ExceptionCheck())
        error(env, engineErrorOr("CrispASR could not load this model. Import a supported speech model and its companion files."));
    return reinterpret_cast<jlong>(session);
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_io_github_lrq3000_utterlane_asr_CrispGenericBackend_decodeNative(JNIEnv* env, jobject object, jlong handle, jfloatArray input) {
    try {
        if (!handle) throw std::runtime_error("Model is closed");
        auto* session = reinterpret_cast<utterlane_session*>(handle);
        auto cls = env->GetObjectClass(object);
        auto method = env->GetMethodID(cls, "onNativeProgress", "(J)V");
        env->DeleteLocalRef(cls);
        if (!method) return nullptr;
        AsrWork work{env, object, method};
        // Only supporting backends emit this callback. Opaque single-pass
        // inference remains explicitly protected by its configurable fallback.
        utterlane_session_set_progress_callback(session, AsrWork::report, &work);
        AsrWorkLease lease{session};
        auto pcm = audio(env, input);
        std::unique_ptr<utterlane_session_result, decltype(&utterlane_session_result_free)> result(
            utterlane_session_transcribe(session, pcm.data(), static_cast<int>(pcm.size())), utterlane_session_result_free);
        if (!result) throw std::runtime_error(engineErrorOr("CrispASR speech transcription failed"));
        if (env->ExceptionCheck()) return nullptr;
        const int n = utterlane_session_result_segment_count(result.get());
        if (n < 0 || n > 8192) throw std::runtime_error("Invalid transcription result");
        std::string text;
        std::vector<std::string> words;
        std::vector<jfloat> starts, ends;
        for (int i = 0; i < n; ++i) {
            const char* piece = utterlane_session_result_segment_text(result.get(), i);
            if (piece && *piece) { if (!text.empty()) text += ' '; text += piece; }
            if (text.size() > 128000) throw std::runtime_error("Transcription result exceeds IPC budget");
            const int nw = utterlane_session_result_word_count(result.get(), i);
            if (nw < 0 || nw + words.size() > 8192) throw std::runtime_error("Word metadata exceeds IPC budget");
            for (int j = 0; j < nw; ++j) {
                const char* word = utterlane_session_result_word_text(result.get(), i, j);
                words.emplace_back(word ? word : "");
                starts.push_back(utterlane_session_result_word_t0_cs(result.get(), i, j) / 100.0f);
                ends.push_back(utterlane_session_result_word_t1_cs(result.get(), i, j) / 100.0f);
            }
        }
        // Preserve the authoritative full text. Timing metadata is optional and
        // must never force a second ASR pass or silently remove unmatched words.
        auto pieces = env->NewObjectArray(words.size(), env->FindClass("java/lang/String"), nullptr);
        auto t0 = env->NewFloatArray(words.size());
        auto t1 = env->NewFloatArray(words.size());
        for (size_t i = 0; i < words.size(); ++i) {
            auto word = utf8(env, words[i].c_str());
            env->SetObjectArrayElement(pieces, i, word); env->DeleteLocalRef(word);
        }
        if (!words.empty()) {
            env->SetFloatArrayRegion(t0, 0, words.size(), starts.data());
            env->SetFloatArrayRegion(t1, 0, words.size(), ends.data());
        }
        auto output = env->NewObjectArray(4, env->FindClass("java/lang/Object"), nullptr);
        auto raw = utf8(env, text.c_str());
        env->SetObjectArrayElement(output, 0, pieces); env->SetObjectArrayElement(output, 1, t0);
        env->SetObjectArrayElement(output, 2, t1); env->SetObjectArrayElement(output, 3, raw);
        env->DeleteLocalRef(pieces); env->DeleteLocalRef(t0); env->DeleteLocalRef(t1); env->DeleteLocalRef(raw);
        return output;
    } catch (const std::exception& e) { error(env, e.what()); return nullptr; }
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_lrq3000_utterlane_asr_CrispGenericBackend_closeNative(JNIEnv*, jobject, jlong handle) {
    if (handle) utterlane_session_close(reinterpret_cast<utterlane_session*>(handle));
}

extern "C" JNIEXPORT jlong JNICALL
Java_io_github_lrq3000_utterlane_asr_CrispSpeakerStream_openNative(JNIEnv* env, jobject, jstring path,
    jint threads, jstring mode, jint batch, jint cache, jint fifo, jint update) {
    if (!requireEngineCompatible(env)) return 0;
    if (threads < 1 || threads > 32 || batch < 1 || batch > 16) { error(env, "Invalid speaker runtime options"); return 0; }
    const char* filename = env->GetStringUTFChars(path, nullptr);
    if (!filename) return 0;
    const char* preset = env->GetStringUTFChars(mode, nullptr);
    if (!preset) { env->ReleaseStringUTFChars(path, filename); return 0; }
    utterlane_speaker_stream* stream = nullptr;
    try {
        stream = utterlane_speaker_stream_open(filename, threads, preset, batch, cache, fifo, update);
    } catch (const std::exception& e) { error(env, e.what()); }
    env->ReleaseStringUTFChars(path, filename);
    env->ReleaseStringUTFChars(mode, preset);
    if (!stream && !env->ExceptionCheck()) error(env, engineErrorOr("Cannot load the eight-speaker diarization model"));
    return reinterpret_cast<jlong>(stream);
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_io_github_lrq3000_utterlane_asr_CrispSpeakerStream_pushNative(JNIEnv* env, jobject object, jlong handle, jfloatArray input, jboolean final) {
    try {
        auto* stream = reinterpret_cast<utterlane_speaker_stream*>(handle);
        if (!stream) throw std::runtime_error("Speaker stream is closed");
        auto cls = env->GetObjectClass(object);
        auto method = env->GetMethodID(cls, "onNativeProgress", "(JI)V");
        env->DeleteLocalRef(cls);
        if (!method) return nullptr;
        SpeakerWork work{env, object, method};
        utterlane_speaker_stream_set_progress_callback(stream, SpeakerWork::report, &work);
        SpeakerWorkLease lease{stream};
        auto pcm = audio(env, input, true);
        std::unique_ptr<utterlane_speaker_chunk, decltype(&utterlane_speaker_chunk_free)> chunk(
            utterlane_speaker_stream_push(stream, pcm.empty() ? nullptr : pcm.data(), static_cast<int>(pcm.size()), final ? 1 : 0),
            utterlane_speaker_chunk_free);
        if (!chunk) throw std::runtime_error(engineErrorOr("Native speaker inference failed; the speaker session must be restarted"));
        const int rows = utterlane_speaker_chunk_row_count(chunk.get());
        if (rows < 0 || rows > 1400) throw std::runtime_error("Invalid diarization result");
        const float* probabilities = utterlane_speaker_chunk_data(chunk.get());
        if (rows > 0 && !probabilities) throw std::runtime_error("Invalid diarization result");
        if (env->ExceptionCheck()) return nullptr;
        auto output = env->NewFloatArray(rows * 8);
        if (rows > 0) env->SetFloatArrayRegion(output, 0, rows * 8, probabilities);
        return output;
    } catch (const std::exception& e) { error(env, e.what()); return nullptr; }
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_lrq3000_utterlane_asr_CrispSpeakerStream_closeNative(JNIEnv*, jobject, jlong handle) {
    if (handle) utterlane_speaker_stream_close(reinterpret_cast<utterlane_speaker_stream*>(handle));
}

#include "nd_whistle.h"

#include <algorithm>
#include <array>
#include <cstdint>
#include <fcntl.h>
#include <jni.h>
#include <memory>
#include <new>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>
#include <vector>

namespace {
constexpr off_t modelBytes = 16919407;
constexpr jsize maximumSamples = 192000;

struct Model {
    nd_whistle engine{};
    void* mapping = MAP_FAILED;

    ~Model() {
        nd_whistle_close(&engine);
        if (mapping != MAP_FAILED) munmap(mapping, modelBytes);
    }
};

void fail(JNIEnv* env, const char* message) {
    jclass type = env->FindClass("java/lang/IllegalStateException");
    if (type) env->ThrowNew(type, message);
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_io_github_lrq3000_utterlane_asr_WhistleBackend_openNative(JNIEnv* env, jobject, jstring path) {
    const char* filename = env->GetStringUTFChars(path, nullptr);
    if (!filename) return 0;
    int file = open(filename, O_RDONLY | O_CLOEXEC);
    env->ReleaseStringUTFChars(path, filename);
    if (file < 0) {
        fail(env, "The Whistle model could not be opened");
        return 0;
    }
    struct stat status{};
    std::unique_ptr<Model> model(new (std::nothrow) Model);
    if (model && fstat(file, &status) == 0 && S_ISREG(status.st_mode) && status.st_size == modelBytes) {
        model->mapping = mmap(nullptr, modelBytes, PROT_READ, MAP_PRIVATE, file, 0);
    }
    close(file);
    if (!model || model->mapping == MAP_FAILED ||
        nd_whistle_open(&model->engine, model->mapping, modelBytes) != 0) {
        fail(env, "The Whistle model could not be initialized");
        return 0;
    }
    return reinterpret_cast<jlong>(model.release());
}

extern "C" JNIEXPORT jint JNICALL
Java_io_github_lrq3000_utterlane_asr_WhistleBackend_decodeNative(JNIEnv* env, jobject, jlong handle, jshortArray input,
                                                               jbyteArray output, jboolean warmup) {
    const jsize count = env->GetArrayLength(input);
    if (handle == 0 || count < 1 || count > maximumSamples) {
        fail(env, "Invalid Whistle audio window");
        return ND_WH_DECODE_ERROR;
    }
    try {
        auto& engine = reinterpret_cast<Model*>(handle)->engine;
        std::vector<jshort> pcm(count);
        env->GetShortArrayRegion(input, 0, count, pcm.data());
        if (env->ExceptionCheck()) return ND_WH_DECODE_ERROR;
        if (!warmup && std::all_of(pcm.begin(), pcm.end(), [](jshort sample) { return sample == 0; })) return 0;

        // The front end counts complete hops. Pad, rather than losing the final fractional hop.
        const uint32_t padded = (count + engine.hop - 1) / engine.hop * engine.hop;
        std::vector<float> samples(padded, 0.0f);
        std::transform(pcm.begin(), pcm.end(), samples.begin(), [](jshort sample) { return sample / 32768.0f; });
        const uint32_t frames = nd_whistle_frames(&engine, padded);
        std::vector<float> encoded(static_cast<size_t>(frames) * engine.d);
        if (nd_whistle_encode(&engine, samples.data(), padded, encoded.data()) != 0) {
            fail(env, "Whistle could not encode the audio");
            return ND_WH_DECODE_ERROR;
        }
        std::array<uint32_t, 320> tokens;
        const int decoded = nd_whistle_decode(&engine, encoded.data(), frames, -1, tokens.data(), tokens.size());
        // Keep the stop reason across JNI and return no publishable bytes from incomplete attempts.
        if (decoded == ND_WH_DECODE_LIMIT || decoded == ND_WH_DECODE_LOOP) return decoded;
        if (decoded < 0) {
            fail(env, "Whistle could not decode the audio");
            return ND_WH_DECODE_ERROR;
        }
        std::array<char, 32768> text;
        const int size = nd_whistle_detok(&engine, tokens.data(), decoded, text.data(),
                                         std::min(text.size(), static_cast<size_t>(env->GetArrayLength(output))));
        if (size < 0) {
            fail(env, "Whistle could not return a complete transcript");
            return ND_WH_DECODE_ERROR;
        }
        if (size) env->SetByteArrayRegion(output, 0, size, reinterpret_cast<const jbyte*>(text.data()));
        return size;
    } catch (const std::bad_alloc&) {
        fail(env, "Insufficient memory for the Whistle audio window");
        return ND_WH_DECODE_ERROR;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_lrq3000_utterlane_asr_WhistleBackend_closeNative(JNIEnv*, jobject, jlong handle) {
    delete reinterpret_cast<Model*>(handle);
}

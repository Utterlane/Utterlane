#include <jni.h>
#include <sys/mman.h>
#include <unistd.h>
#include <array>
#include <cstring>
#include <vector>
#include "cactus.h"

namespace {
// The isolated process handles one request at a time. Keep the mapped bytes for as long as the native runtime can reference them.
void* model_mapping = MAP_FAILED;
constexpr jlong model_bytes = 35335380;
constexpr char system_prompt[] =
        "When calling a tool, copy the complete person phrase from the user's request exactly into the alias. "
        "Never shorten it. Preserve every word, including possessives and determiners. "
        "Example: \"Call my brother.\" gives \"my brother\".";

bool load_model(int fd, jlong offset, jlong length) {
    if (model_mapping != MAP_FAILED) return true;
    const long page = sysconf(_SC_PAGESIZE);
    if (fd < 0 || offset < 0 || length != model_bytes || page <= 0) return false;
    const auto delta = static_cast<size_t>(offset % page);
    const auto size = delta + static_cast<size_t>(length);
    void* mapping = mmap(nullptr, size, PROT_READ, MAP_PRIVATE, fd, static_cast<off_t>(offset - delta));
    if (mapping == MAP_FAILED) return false;
    auto* bytes = static_cast<const unsigned char*>(mapping) + delta;
    if (cactus_load(bytes, static_cast<unsigned long long>(length)) < 0) {
        munmap(mapping, size);
        return false;
    }
    cactus_set_threads(2);
    model_mapping = mapping;
    return true;
}

std::vector<char> utf8(JNIEnv* env, jbyteArray input) {
    const auto count = env->GetArrayLength(input);
    std::vector<char> value(count + 1, '\0');
    env->GetByteArrayRegion(input, 0, count, reinterpret_cast<jbyte*>(value.data()));
    return value;
}
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_io_github_lrq3000_utterlane_service_assistant_AssistantModelService_complete(
        JNIEnv* env, jobject, jint fd, jlong offset, jlong length, jbyteArray text, jbyteArray tools) {
    if (!load_model(fd, offset, length)) return nullptr;
    const auto command = utf8(env, text);
    const auto schema = utf8(env, tools);
    if (env->ExceptionCheck()) return nullptr;
    if (cactus_init(system_prompt, schema.data(), nullptr) < 0) {
        cactus_reset();
        return nullptr;
    }
    std::array<char, 8192> response{};
    const int status = cactus_complete(command.data(), nullptr, 0, 96, response.data(), response.size());
    cactus_reset();
    const auto size = strnlen(response.data(), response.size());
    if (status < 0 || size == 0 || size == response.size()) return nullptr;
    auto result = env->NewByteArray(static_cast<jsize>(size));
    if (result != nullptr) {
        env->SetByteArrayRegion(result, 0, static_cast<jsize>(size), reinterpret_cast<const jbyte*>(response.data()));
    }
    return result;
}

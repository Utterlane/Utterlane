#pragma once

#include "jni_text.h"
#include "utterlane_engine.h"

#include <cstddef>

namespace {
// Every model-open entry point checks the facade contract before touching a model or upstream handle, so a mismatched engine fails cleanly instead of loading another backend.
bool requireEngineCompatible(JNIEnv* env) {
    char message[256] = {};
    const utterlane_engine_status status = utterlane_engine_check_compatibility(
        UTTERLANE_ENGINE_API_VERSION, UTTERLANE_ENGINE_REQUIRED_CAPABILITIES, message, sizeof(message));
    if (status == UTTERLANE_ENGINE_OK) return true;
    const char* last_error = utterlane_engine_last_error();
    error(env, message[0] ? message : (last_error && *last_error ? last_error : "Incompatible Utterlane engine"));
    return false;
}

const char* engineErrorOr(const char* fallback) {
    const char* message = utterlane_engine_last_error();
    return message && *message ? message : fallback;
}
}

#include "utterlane_engine.h"
#include "fake_upstream.h"

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <stdexcept>
#include <string>
#include <vector>

namespace {
int g_checks = 0;

void check(bool condition, const char* expression, const char* file, int line) {
    ++g_checks;
    if (!condition) {
        throw std::runtime_error(std::string(file) + ":" + std::to_string(line) + ": check failed: " + expression);
    }
}

#define CHECK(expression) check((expression), #expression, __FILE__, __LINE__)

bool contains(const char* text, const char* needle) {
    return text != nullptr && std::strstr(text, needle) != nullptr;
}

std::string last_error() {
    const char* text = utterlane_engine_last_error();
    return text ? std::string(text) : std::string();
}

void test_version_and_compatibility_contract() {
    fake_reset();
    const uint32_t expected_version = (UINT32_C(1) << 16) | UINT32_C(2);
    CHECK(UTTERLANE_ENGINE_API_VERSION_MAJOR == 1);
    CHECK(UTTERLANE_ENGINE_API_VERSION_MINOR == 2);
    CHECK(UTTERLANE_ENGINE_API_VERSION == expected_version);
    CHECK(utterlane_engine_api_version() == expected_version);
    const uint64_t required = UTTERLANE_ENGINE_REQUIRED_CAPABILITIES;
    CHECK(required == (UTTERLANE_ENGINE_CAPABILITY_PARAKEET | UTTERLANE_ENGINE_CAPABILITY_SESSION |
                       UTTERLANE_ENGINE_CAPABILITY_STREAMING_DIARIZATION));
    CHECK((utterlane_engine_capabilities() & required) == required);
    CHECK(utterlane_engine_capabilities() == required);
    CHECK(utterlane_engine_identity() != nullptr);
    CHECK(*utterlane_engine_identity() != '\0');

    utterlane_engine_info info{};
    CHECK(utterlane_engine_get_info(&info) == UTTERLANE_ENGINE_OK);
    CHECK(info.api_version == expected_version);
    CHECK(info.capabilities == utterlane_engine_capabilities());
    CHECK(info.engine_name != nullptr && std::strcmp(info.engine_name, utterlane_engine_identity()) == 0);
    CHECK(info.engine_version != nullptr && *info.engine_version != '\0');
    CHECK(last_error().empty());

    CHECK(utterlane_engine_get_info(nullptr) == UTTERLANE_ENGINE_ERR_INVALID_ARGUMENT);
    CHECK(!last_error().empty());

    char error_buffer[256] = {};
    CHECK(utterlane_engine_check_compatibility(expected_version, required, error_buffer, sizeof(error_buffer)) == UTTERLANE_ENGINE_OK);
    CHECK(error_buffer[0] == '\0');
    CHECK(last_error().empty());
    CHECK(utterlane_engine_check_compatibility(expected_version, required, nullptr, 0) == UTTERLANE_ENGINE_OK);

    const uint32_t wrong_major = (UINT32_C(2) << 16) | UINT32_C(0);
    CHECK(utterlane_engine_check_compatibility(wrong_major, required, error_buffer, sizeof(error_buffer)) ==
          UTTERLANE_ENGINE_ERR_INCOMPATIBLE_API);
    CHECK(contains(error_buffer, "required 2.0"));
    CHECK(contains(error_buffer, "runtime 1.2"));
    CHECK(last_error() == error_buffer);

    const uint32_t newer_minor = (UINT32_C(1) << 16) | UINT32_C(3);
    CHECK(utterlane_engine_check_compatibility(newer_minor, required, error_buffer, sizeof(error_buffer)) ==
          UTTERLANE_ENGINE_ERR_INCOMPATIBLE_API);
    CHECK(contains(error_buffer, "required 1.3"));
    CHECK(contains(error_buffer, "runtime 1.2"));

    const uint64_t missing = UINT64_C(1) << 40;
    error_buffer[0] = '\0';
    CHECK(utterlane_engine_check_compatibility(expected_version, required | missing, error_buffer, sizeof(error_buffer)) ==
          UTTERLANE_ENGINE_ERR_MISSING_CAPABILITY);
    CHECK(contains(error_buffer, "capabilit"));
    CHECK(contains(error_buffer, "10000000000"));
    CHECK(last_error() == error_buffer);
    CHECK(utterlane_engine_check_compatibility(expected_version, required | missing, nullptr, 0) ==
          UTTERLANE_ENGINE_ERR_MISSING_CAPABILITY);
    CHECK(last_error() == error_buffer);

    char short_buffer[12] = {};
    CHECK(utterlane_engine_check_compatibility(wrong_major, required, short_buffer, sizeof(short_buffer)) ==
          UTTERLANE_ENGINE_ERR_INCOMPATIBLE_API);
    CHECK(std::strlen(short_buffer) == sizeof(short_buffer) - 1);
    CHECK(contains(last_error().c_str(), "required 2.0"));
}

void test_null_and_invalid_arguments() {
    fake_reset();
    CHECK(utterlane_engine_last_error() != nullptr);
    utterlane_parakeet_close(nullptr);
    utterlane_parakeet_result_free(nullptr);
    utterlane_session_close(nullptr);
    utterlane_session_result_free(nullptr);
    utterlane_session_set_progress_callback(nullptr, nullptr, nullptr);
    utterlane_speaker_stream_close(nullptr);
    utterlane_speaker_stream_set_progress_callback(nullptr, nullptr, nullptr);
    utterlane_speaker_chunk_free(nullptr);
    CHECK(utterlane_parakeet_result_token_count(nullptr) == -1);
    CHECK(utterlane_parakeet_result_token_text(nullptr, 0) == nullptr);
    CHECK(utterlane_parakeet_result_token_t0_cs(nullptr, 0) == 0);
    CHECK(utterlane_parakeet_result_token_t1_cs(nullptr, 0) == 0);
    CHECK(utterlane_session_result_segment_count(nullptr) == -1);
    CHECK(utterlane_session_result_segment_text(nullptr, 0) == nullptr);
    CHECK(utterlane_session_result_word_count(nullptr, 0) == -1);
    CHECK(utterlane_session_result_word_text(nullptr, 0, 0) == nullptr);
    CHECK(utterlane_session_result_word_t0_cs(nullptr, 0, 0) == 0);
    CHECK(utterlane_session_result_word_t1_cs(nullptr, 0, 0) == 0);
    CHECK(utterlane_speaker_chunk_row_count(nullptr) == -1);
    CHECK(utterlane_speaker_chunk_data(nullptr) == nullptr);

    CHECK(utterlane_parakeet_open(nullptr, 4) == nullptr);
    CHECK(!last_error().empty());
    CHECK(utterlane_parakeet_open("model.gguf", 0) == nullptr);
    CHECK(last_error() == "Invalid ASR thread count");
    CHECK(utterlane_parakeet_open("model.gguf", 33) == nullptr);
    CHECK(last_error() == "Invalid ASR thread count");
    CHECK(fake_state().parakeet_init_calls == 0);

    CHECK(utterlane_session_open(nullptr, nullptr, nullptr, 4) == nullptr);
    CHECK(utterlane_session_open("model.gguf", nullptr, nullptr, 0) == nullptr);
    CHECK(last_error() == "Invalid ASR thread count");
    CHECK(utterlane_session_open("model.gguf", nullptr, nullptr, 33) == nullptr);
    CHECK(last_error() == "Invalid ASR thread count");
    CHECK(fake_state().session_open_calls == 0);

    const float pcm[] = {0.1f, 0.2f};
    CHECK(utterlane_parakeet_transcribe(nullptr, pcm, 2) == nullptr);
    CHECK(utterlane_session_transcribe(nullptr, pcm, 2) == nullptr);
    CHECK(utterlane_speaker_stream_open(nullptr, 4, "low_latency", 1, 192, 192, 160) == nullptr);
    CHECK(last_error() == "Invalid speaker runtime options");
    CHECK(utterlane_speaker_stream_open("diar.gguf", 4, nullptr, 1, 192, 192, 160) == nullptr);
    CHECK(last_error() == "Invalid speaker runtime options");
    CHECK(utterlane_speaker_stream_open("diar.gguf", 0, "low_latency", 1, 192, 192, 160) == nullptr);
    CHECK(utterlane_speaker_stream_open("diar.gguf", 4, "low_latency", 17, 192, 192, 160) == nullptr);
    CHECK(last_error() == "Invalid speaker runtime options");
    CHECK(fake_state().speaker_init_calls == 0);
    CHECK(utterlane_speaker_stream_push(nullptr, pcm, 2, 0) == nullptr);
}

void test_parakeet_surface() {
    fake_reset();
    utterlane_parakeet_context* context = utterlane_parakeet_open("parakeet.gguf", 6);
    CHECK(context != nullptr);
    CHECK(fake_state().parakeet_default_calls == 1);
    CHECK(fake_state().parakeet_init_calls == 1);
    CHECK(std::strcmp(fake_state().last_parakeet_path, "parakeet.gguf") == 0);
    CHECK(fake_state().last_parakeet_threads == 6);
    CHECK(fake_state().last_parakeet_use_gpu == 0);
    CHECK(fake_state().last_parakeet_verbosity == 0);
    CHECK(fake_state().last_parakeet_use_flash == 1);

    const float pcm[] = {0.25f, -0.5f, 0.75f};
    CHECK(utterlane_parakeet_transcribe(context, nullptr, 3) == nullptr);
    CHECK(utterlane_parakeet_transcribe(context, pcm, 0) == nullptr);
    utterlane_parakeet_result* result = utterlane_parakeet_transcribe(context, pcm, 3);
    CHECK(result != nullptr);
    CHECK(fake_state().parakeet_transcribe_calls == 1);
    CHECK(fake_state().last_parakeet_samples == 3);
    CHECK(fake_state().last_parakeet_sample0 == 0.25f);
    CHECK(fake_state().last_parakeet_offset == 0);
    CHECK(utterlane_parakeet_result_token_count(result) == 2);
    CHECK(utterlane_parakeet_result_token_count(nullptr) == -1);
    CHECK(std::strcmp(utterlane_parakeet_result_token_text(result, 0), "he") == 0);
    CHECK(std::strcmp(utterlane_parakeet_result_token_text(result, 1), "llo") == 0);
    CHECK(utterlane_parakeet_result_token_text(result, -1) == nullptr);
    CHECK(utterlane_parakeet_result_token_text(result, 2) == nullptr);
    CHECK(utterlane_parakeet_result_token_t0_cs(result, 0) == 10);
    CHECK(utterlane_parakeet_result_token_t1_cs(result, 0) == 25);
    CHECK(utterlane_parakeet_result_token_t0_cs(result, 1) == 25);
    CHECK(utterlane_parakeet_result_token_t1_cs(result, 1) == 80);
    CHECK(utterlane_parakeet_result_token_t0_cs(result, 2) == 0);
    utterlane_parakeet_result_free(result);
    CHECK(fake_state().parakeet_result_free_calls == 1);
    utterlane_parakeet_close(context);
    CHECK(fake_state().parakeet_free_calls == 1);
    utterlane_parakeet_close(nullptr);

    fake_reset();
    fake_state().fail_parakeet_open = true;
    CHECK(utterlane_parakeet_open("bad.gguf", 4) == nullptr);
    CHECK(last_error() == "Cannot load the selected GGUF model");

    fake_reset();
    fake_state().throw_parakeet_open = true;
    CHECK(utterlane_parakeet_open("bad.gguf", 4) == nullptr);
    CHECK(last_error() == "upstream parakeet open failed");

    fake_reset();
    context = utterlane_parakeet_open("parakeet.gguf", 4);
    CHECK(context != nullptr);
    fake_state().fail_parakeet_transcribe = true;
    CHECK(utterlane_parakeet_transcribe(context, pcm, 3) == nullptr);
    CHECK(last_error() == "GGUF transcription failed");
    fake_state().fail_parakeet_transcribe = false;
    fake_state().throw_parakeet_transcribe = true;
    CHECK(utterlane_parakeet_transcribe(context, pcm, 3) == nullptr);
    CHECK(last_error() == "upstream parakeet transcribe failed");
    utterlane_parakeet_close(context);
}

struct LocalProgressObserver {
    int calls = 0;
    int64_t last_completed = -1;
    const char* last_stage = nullptr;
    void* last_user = nullptr;
};

void local_progress(int64_t completed, const char* stage, void* user_data) {
    auto* observer = static_cast<LocalProgressObserver*>(user_data);
    ++observer->calls;
    observer->last_completed = completed;
    observer->last_stage = stage;
    observer->last_user = user_data;
}

void test_parakeet_local_surface() {
    fake_reset();
    const float pcm[] = {0.25f, -0.5f, 0.75f};
    utterlane_parakeet_context* context = utterlane_parakeet_open("parakeet.gguf", 4);
    CHECK(context != nullptr);
    LocalProgressObserver observer{};
    utterlane_parakeet_result* result = utterlane_parakeet_transcribe_local(
        context, pcm, 3, 256, 256, local_progress, &observer);
    CHECK(result != nullptr);
    CHECK(fake_state().parakeet_att_calls == 2);
    CHECK(fake_state().parakeet_att_left == -1);
    CHECK(fake_state().parakeet_att_right == -1);
    CHECK(fake_state().parakeet_encode_calls == 1);
    CHECK(fake_state().parakeet_encode_samples == 3);
    CHECK(fake_state().parakeet_encode_sample0 == 0.25f);
    CHECK(fake_state().parakeet_decode_frames_calls == 1);
    CHECK(fake_state().parakeet_decode_frames_T == 2);
    CHECK(fake_state().parakeet_decode_frames_d == 2);
    CHECK(observer.calls == 3);
    CHECK(observer.last_completed == 2);
    CHECK(observer.last_stage != nullptr && std::strcmp(observer.last_stage, "decode") == 0);
    CHECK(observer.last_user == &observer);
    CHECK(utterlane_parakeet_result_token_count(result) == 2);
    utterlane_parakeet_result_free(result);

    CHECK(utterlane_parakeet_transcribe_local(nullptr, pcm, 3, 256, 256, nullptr, nullptr) == nullptr);
    CHECK(last_error() == "Invalid bounded audio input");
    CHECK(utterlane_parakeet_transcribe_local(context, nullptr, 3, 256, 256, nullptr, nullptr) == nullptr);
    CHECK(utterlane_parakeet_transcribe_local(context, pcm, 0, 256, 256, nullptr, nullptr) == nullptr);
    CHECK(utterlane_parakeet_transcribe_local(context, pcm, 3, -1, 256, nullptr, nullptr) == nullptr);
    CHECK(last_error() == "Local attention context must be non-negative");
    CHECK(fake_state().parakeet_encode_calls == 1);

    fake_state().fail_parakeet_encode = true;
    CHECK(utterlane_parakeet_transcribe_local(context, pcm, 3, 256, 256, nullptr, nullptr) == nullptr);
    CHECK(last_error() == "GGUF precise transcription failed");
    CHECK(fake_state().parakeet_att_left == -1);
    fake_state().fail_parakeet_encode = false;
    fake_state().throw_parakeet_encode = true;
    CHECK(utterlane_parakeet_transcribe_local(context, pcm, 3, 256, 256, nullptr, nullptr) == nullptr);
    CHECK(last_error() == "upstream parakeet encode failed");
    CHECK(fake_state().parakeet_att_left == -1);
    fake_state().throw_parakeet_encode = false;
    fake_state().fail_parakeet_decode_frames = true;
    CHECK(utterlane_parakeet_transcribe_local(context, pcm, 3, 256, 256, nullptr, nullptr) == nullptr);
    CHECK(last_error() == "GGUF precise transcription failed");
    CHECK(fake_state().parakeet_att_left == -1);
    fake_state().fail_parakeet_decode_frames = false;
    fake_state().throw_parakeet_decode_frames = true;
    CHECK(utterlane_parakeet_transcribe_local(context, pcm, 3, 256, 256, nullptr, nullptr) == nullptr);
    CHECK(last_error() == "upstream parakeet decode failed");
    CHECK(fake_state().parakeet_att_left == -1);
    utterlane_parakeet_close(context);
}

void test_parakeet_stream_surface() {
    fake_reset();
    utterlane_parakeet_context* context = utterlane_parakeet_open("parakeet.gguf", 4);
    CHECK(context != nullptr);
    utterlane_parakeet_stream* stream = utterlane_parakeet_stream_open(context, 256, 256, 2, 1);
    CHECK(stream != nullptr);
    CHECK(fake_state().parakeet_att_calls == 1);
    CHECK(fake_state().parakeet_att_left == 256);
    CHECK(fake_state().parakeet_att_right == 256);
    std::vector<float> chunk(16000, 0.25f);
    CHECK(utterlane_parakeet_stream_push(nullptr, chunk.data(), 16000, 0) == nullptr);
    CHECK(utterlane_parakeet_stream_push(stream, nullptr, 16000, 0) == nullptr);
    CHECK(utterlane_parakeet_stream_push(stream, chunk.data(), -1, 0) == nullptr);
    CHECK(utterlane_parakeet_stream_push(stream, chunk.data(), 192001, 0) == nullptr);
    CHECK(std::strcmp(utterlane_parakeet_stream_push(stream, chunk.data(), 16000, 0), "") == 0);
    CHECK(utterlane_parakeet_stream_stable_samples(stream) == 0);
    CHECK(fake_state().parakeet_encode_calls == 0);
    CHECK(std::strcmp(utterlane_parakeet_stream_push(stream, chunk.data(), 16000, 0), "hello") == 0);
    CHECK(utterlane_parakeet_stream_stable_samples(stream) == 16000);
    CHECK(fake_state().parakeet_encode_calls == 1);
    CHECK(fake_state().parakeet_decode_frames_calls == 1);
    const char* tail = utterlane_parakeet_stream_push(stream, nullptr, 0, 1);
    CHECK(tail != nullptr && std::strcmp(tail, "") == 0);
    CHECK(utterlane_parakeet_stream_stable_samples(stream) == 32000);
    CHECK(utterlane_parakeet_stream_push(stream, chunk.data(), 16000, 0) == nullptr);
    CHECK(last_error() == "Stream is finished");
    utterlane_parakeet_stream_close(stream);
    CHECK(fake_state().parakeet_att_left == -1);
    CHECK(fake_state().parakeet_att_right == -1);

    CHECK(utterlane_parakeet_stream_open(nullptr, 256, 256, 2, 1) == nullptr);
    CHECK(utterlane_parakeet_stream_open(context, -1, 256, 2, 1) == nullptr);
    CHECK(last_error() == "Invalid streaming runtime options");
    CHECK(utterlane_parakeet_stream_open(context, 256, 256, 1, 0) == nullptr);
    CHECK(utterlane_parakeet_stream_open(context, 256, 256, 2, 2) == nullptr);
    fake_state().fail_parakeet_encode = true;
    stream = utterlane_parakeet_stream_open(context, 256, 256, 2, 1);
    CHECK(stream != nullptr);
    CHECK(utterlane_parakeet_stream_push(stream, chunk.data(), 32000 / 2, 0) != nullptr);
    CHECK(utterlane_parakeet_stream_push(stream, chunk.data(), 16000, 0) == nullptr);
    CHECK(last_error() == "GGUF streaming transcription failed");
    utterlane_parakeet_stream_close(stream);
    CHECK(fake_state().parakeet_att_left == -1);
    utterlane_parakeet_stream_close(nullptr);
    utterlane_parakeet_close(context);
}

void test_parakeet_stream_probe_schedule() {
    // The fix-4 diagnostic probe must request the full 20 s or 30 s chunk and
    // carry exactly 2 s of overlap. The fake encoder reports the first sample
    // of each encoded chunk, so the second encode proves the overlap shift.
    const struct {
        int chunk_seconds;
        int overlap_seconds;
    } cases[] = {{20, 2}, {30, 2}};
    for (const auto& probe : cases) {
        fake_reset();
        utterlane_parakeet_context* context = utterlane_parakeet_open("parakeet.gguf", 4);
        CHECK(context != nullptr);
        utterlane_parakeet_stream* stream =
            utterlane_parakeet_stream_open(context, 256, 256, probe.chunk_seconds, probe.overlap_seconds);
        CHECK(stream != nullptr);
        std::vector<float> block(16000);
        for (int second = 0; second < probe.chunk_seconds; ++second) {
            std::fill(block.begin(), block.end(), static_cast<float>(second));
            CHECK(utterlane_parakeet_stream_push(stream, block.data(), 16000, 0) != nullptr);
            const int expected_encodes = second + 1 == probe.chunk_seconds ? 1 : 0;
            CHECK(fake_state().parakeet_encode_calls == expected_encodes);
        }
        CHECK(fake_state().parakeet_encode_samples == probe.chunk_seconds * 16000);
        CHECK(std::fabs(fake_state().parakeet_encode_sample0) < 0.0001f);
        const int shift_seconds = probe.chunk_seconds - probe.overlap_seconds;
        for (int offset = 0; offset < shift_seconds; ++offset) {
            std::fill(block.begin(), block.end(), static_cast<float>(probe.chunk_seconds + offset));
            CHECK(utterlane_parakeet_stream_push(stream, block.data(), 16000, 0) != nullptr);
            const int expected_encodes = offset + 1 == shift_seconds ? 2 : 1;
            CHECK(fake_state().parakeet_encode_calls == expected_encodes);
        }
        CHECK(fake_state().parakeet_encode_samples == probe.chunk_seconds * 16000);
        CHECK(std::fabs(fake_state().parakeet_encode_sample0 - static_cast<float>(shift_seconds)) < 0.0001f);
        utterlane_parakeet_stream_close(stream);
        CHECK(fake_state().parakeet_att_left == -1);
        CHECK(fake_state().parakeet_att_right == -1);
        utterlane_parakeet_close(context);
    }

    fake_reset();
    utterlane_parakeet_context* context = utterlane_parakeet_open("parakeet.gguf", 4);
    CHECK(context != nullptr);
    CHECK(utterlane_parakeet_stream_open(context, 256, 256, 31, 2) == nullptr);
    CHECK(last_error() == "Invalid streaming runtime options");
    CHECK(utterlane_parakeet_stream_open(context, 256, 256, 20, 20) == nullptr);
    CHECK(last_error() == "Invalid streaming runtime options");
    utterlane_parakeet_close(context);
}

struct ProgressObserver {
    int calls = 0;
    int last_processed = 0;
    int last_total = 0;
    void* last_user = nullptr;
};

void session_progress(int processed, int total, void* user_data) {
    auto* observer = static_cast<ProgressObserver*>(user_data);
    ++observer->calls;
    observer->last_processed = processed;
    observer->last_total = total;
    observer->last_user = user_data;
}

void test_session_surface() {
    fake_reset();
    utterlane_session* session = utterlane_session_open("session.gguf", "cohere_v2", "codec.gguf", 5);
    CHECK(session != nullptr);
    CHECK(fake_state().session_open_calls == 1);
    CHECK(fake_state().session_codec_calls == 1);
    CHECK(!fake_state().session_backend_is_null);
    CHECK(std::strcmp(fake_state().session_last_backend, "cohere_v2") == 0);
    CHECK(!fake_state().session_codec_is_null);
    CHECK(std::strcmp(fake_state().session_last_codec, "codec.gguf") == 0);
    CHECK(fake_state().session_last_abi_version == 2);
    CHECK(fake_state().session_last_threads == 5);
    CHECK(fake_state().session_last_use_gpu == 0);
    CHECK(fake_state().session_last_verbosity == 0);
    CHECK(fake_state().session_last_flash_attn == 1);
    CHECK(fake_state().session_last_n_gpu_layers == 0);
    CHECK(fake_state().session_last_reserved_nonzero == 0);

    ProgressObserver observer{};
    utterlane_session_set_progress_callback(session, session_progress, &observer);
    const float pcm[] = {0.25f, -0.5f, 0.75f, 0.125f};
    CHECK(utterlane_session_transcribe(session, nullptr, 4) == nullptr);
    CHECK(utterlane_session_transcribe(session, pcm, 0) == nullptr);
    utterlane_session_result* result = utterlane_session_transcribe(session, pcm, 4);
    CHECK(result != nullptr);
    CHECK(fake_state().session_transcribe_calls == 1);
    CHECK(fake_state().session_last_samples == 4);
    CHECK(std::fabs(fake_state().session_last_sample0 - 0.25f) < 0.0001f);
    CHECK(fake_state().session_progress_invocations == 2);
    CHECK(observer.calls == 2);
    CHECK(observer.last_processed == 2000);
    CHECK(observer.last_total == 2000);
    CHECK(observer.last_user == &observer);
    CHECK(utterlane_session_result_segment_count(result) == 2);
    CHECK(std::strcmp(utterlane_session_result_segment_text(result, 0), "hello world") == 0);
    CHECK(std::strcmp(utterlane_session_result_segment_text(result, 1), "again") == 0);
    CHECK(utterlane_session_result_segment_text(result, 2) == nullptr);
    CHECK(utterlane_session_result_segment_text(result, -1) == nullptr);
    CHECK(utterlane_session_result_segment_count(nullptr) == -1);
    CHECK(utterlane_session_result_word_count(result, 0) == 2);
    CHECK(utterlane_session_result_word_count(result, 1) == 1);
    CHECK(utterlane_session_result_word_count(result, 2) == -1);
    CHECK(std::strcmp(utterlane_session_result_word_text(result, 0, 0), "hello") == 0);
    CHECK(std::strcmp(utterlane_session_result_word_text(result, 0, 1), "world") == 0);
    CHECK(std::strcmp(utterlane_session_result_word_text(result, 1, 0), "again") == 0);
    CHECK(utterlane_session_result_word_text(result, 0, 2) == nullptr);
    CHECK(utterlane_session_result_word_text(result, -1, 0) == nullptr);
    CHECK(utterlane_session_result_word_t0_cs(result, 0, 0) == 10);
    CHECK(utterlane_session_result_word_t1_cs(result, 0, 0) == 35);
    CHECK(utterlane_session_result_word_t0_cs(result, 0, 1) == 40);
    CHECK(utterlane_session_result_word_t1_cs(result, 0, 1) == 80);
    CHECK(utterlane_session_result_word_t0_cs(result, 2, 0) == 0);
    utterlane_session_result_free(result);
    CHECK(fake_state().session_result_free_calls == 1);

    utterlane_session_set_progress_callback(session, nullptr, nullptr);
    result = utterlane_session_transcribe(session, pcm, 4);
    CHECK(result != nullptr);
    CHECK(observer.calls == 2);
    CHECK(!fake_state().session_last_transcribe_had_callback);
    utterlane_session_result_free(result);
    utterlane_session_close(session);
    CHECK(fake_state().session_close_calls == 1);

    fake_reset();
    session = utterlane_session_open("session.gguf", "", nullptr, 4);
    CHECK(session != nullptr);
    CHECK(fake_state().session_backend_is_null);
    CHECK(fake_state().session_codec_calls == 0);
    CHECK(fake_state().session_last_threads == 4);
    utterlane_session_close(session);
    CHECK(fake_state().session_close_calls == 1);

    fake_reset();
    session = utterlane_session_open("session.gguf", nullptr, "", 4);
    CHECK(session != nullptr);
    CHECK(fake_state().session_backend_is_null);
    CHECK(fake_state().session_codec_calls == 1);
    CHECK(fake_state().session_codec_is_null == false);
    CHECK(fake_state().session_last_codec[0] == '\0');
    utterlane_session_close(session);

    fake_reset();
    fake_state().fail_session_open = true;
    CHECK(utterlane_session_open("bad.gguf", nullptr, nullptr, 4) == nullptr);
    CHECK(last_error() == "CrispASR could not load this model. Import a supported speech model and its companion files.");

    fake_reset();
    fake_state().throw_session_open = true;
    CHECK(utterlane_session_open("bad.gguf", nullptr, nullptr, 4) == nullptr);
    CHECK(last_error() == "upstream session open failed");

    fake_reset();
    fake_state().fail_session_codec = true;
    CHECK(utterlane_session_open("session.gguf", nullptr, "bad-codec.gguf", 4) == nullptr);
    CHECK(last_error() == "Cannot load the selected audio tokenizer / codec companion");
    CHECK(fake_state().session_close_calls == 1);

    fake_reset();
    session = utterlane_session_open("session.gguf", nullptr, nullptr, 4);
    CHECK(session != nullptr);
    fake_state().fail_session_transcribe = true;
    CHECK(utterlane_session_transcribe(session, pcm, 4) == nullptr);
    CHECK(last_error() == "CrispASR speech transcription failed");
    fake_state().fail_session_transcribe = false;
    fake_state().throw_session_transcribe = true;
    CHECK(utterlane_session_transcribe(session, pcm, 4) == nullptr);
    CHECK(last_error() == "upstream session transcribe failed");
    utterlane_session_close(session);
}

struct SpeakerObserver {
    int calls = 0;
    int last_stage = -1;
    void* last_user = nullptr;
};

void speaker_progress(void* user_data, int stage) {
    auto* observer = static_cast<SpeakerObserver*>(user_data);
    ++observer->calls;
    observer->last_stage = stage;
    observer->last_user = user_data;
}

void test_speaker_surface() {
    fake_reset();
    utterlane_speaker_stream* stream = utterlane_speaker_stream_open(
        "diar.gguf", 3, "low_latency", 2, 192, 192, 160);
    CHECK(stream != nullptr);
    CHECK(fake_state().speaker_default_calls == 1);
    CHECK(fake_state().speaker_init_calls == 1);
    CHECK(std::strcmp(fake_state().speaker_last_path, "diar.gguf") == 0);
    CHECK(fake_state().speaker_last_threads == 3);
    CHECK(fake_state().speaker_last_use_gpu == 0);
    CHECK(fake_state().speaker_last_verbosity == 0);
    CHECK(fake_state().speaker_n_speakers_calls == 1);
    CHECK(fake_state().speaker_options_calls == 1);
    CHECK(fake_state().speaker_last_cache == 192);
    CHECK(fake_state().speaker_last_fifo == 192);
    CHECK(fake_state().speaker_last_update == 160);
    CHECK(fake_state().speaker_stream_begin_calls == 1);
    CHECK(std::strcmp(fake_state().speaker_last_mode, "low_latency") == 0);
    CHECK(fake_state().speaker_catchup_calls == 1);
    CHECK(fake_state().speaker_last_catchup == 2);

    SpeakerObserver observer{};
    utterlane_speaker_stream_set_progress_callback(stream, speaker_progress, &observer);
    const float pcm[] = {0.25f, -0.5f};
    CHECK(utterlane_speaker_stream_push(stream, nullptr, 2, 0) == nullptr);
    CHECK(utterlane_speaker_stream_push(stream, pcm, -1, 0) == nullptr);
    utterlane_speaker_chunk* chunk = utterlane_speaker_stream_push(stream, pcm, 2, 0);
    CHECK(chunk != nullptr);
    CHECK(fake_state().speaker_push_calls == 1);
    CHECK(fake_state().speaker_end_calls == 0);
    CHECK(fake_state().speaker_last_samples == 2);
    CHECK(fake_state().speaker_last_sample0 == 0.25f);
    CHECK(utterlane_speaker_chunk_row_count(chunk) == 1);
    const float* data = utterlane_speaker_chunk_data(chunk);
    CHECK(data != nullptr);
    for (int index = 0; index < 8; ++index) CHECK(data[index] == static_cast<float>(1 + index));
    CHECK(fake_state().speaker_work_invocations == 1);
    CHECK(observer.calls == 1);
    CHECK(observer.last_stage == 0);
    CHECK(observer.last_user == &observer);
    utterlane_speaker_chunk_free(chunk);

    const int push_calls_before_empty = fake_state().speaker_push_calls;
    chunk = utterlane_speaker_stream_push(stream, nullptr, 0, 0);
    CHECK(chunk != nullptr);
    CHECK(utterlane_speaker_chunk_row_count(chunk) == 0);
    CHECK(utterlane_speaker_chunk_data(chunk) == nullptr);
    CHECK(fake_state().speaker_push_calls == push_calls_before_empty);
    utterlane_speaker_chunk_free(chunk);

    chunk = utterlane_speaker_stream_push(stream, pcm, 2, 1);
    CHECK(chunk != nullptr);
    CHECK(fake_state().speaker_push_calls == push_calls_before_empty + 1);
    CHECK(fake_state().speaker_end_calls == 1);
    CHECK(utterlane_speaker_chunk_row_count(chunk) == 2);
    data = utterlane_speaker_chunk_data(chunk);
    CHECK(data != nullptr);
    for (int index = 0; index < 8; ++index) CHECK(data[index] == static_cast<float>(1 + index));
    for (int index = 0; index < 8; ++index) CHECK(data[8 + index] == static_cast<float>(9 + index));
    CHECK(observer.calls == 3);
    CHECK(observer.last_stage == 2);
    utterlane_speaker_chunk_free(chunk);

    utterlane_speaker_stream_set_progress_callback(stream, nullptr, nullptr);
    const int callbacks_before = observer.calls;
    const int invocations_before = fake_state().speaker_work_invocations;
    chunk = utterlane_speaker_stream_push(stream, pcm, 2, 0);
    CHECK(chunk != nullptr);
    CHECK(observer.calls == callbacks_before);
    CHECK(fake_state().speaker_work_invocations == invocations_before);
    utterlane_speaker_chunk_free(chunk);

    utterlane_speaker_stream_close(stream);
    CHECK(fake_state().speaker_stream_free_calls == 1);
    CHECK(fake_state().speaker_free_calls == 1);
    CHECK(fake_state().speaker_stream_free_order < fake_state().speaker_model_free_order);
    utterlane_speaker_stream_close(nullptr);

    fake_reset();
    fake_state().speaker_fail_init = true;
    CHECK(utterlane_speaker_stream_open("diar.gguf", 4, "low_latency", 1, 192, 192, 160) == nullptr);
    CHECK(last_error() == "Cannot load the eight-speaker diarization model");
    CHECK(fake_state().speaker_speakers == 8);

    fake_reset();
    fake_state().speaker_speakers = 7;
    CHECK(utterlane_speaker_stream_open("diar.gguf", 4, "low_latency", 1, 192, 192, 160) == nullptr);
    CHECK(last_error() == "Cannot load the eight-speaker diarization model");
    CHECK(fake_state().speaker_free_calls == 1);

    fake_reset();
    fake_state().speaker_fail_options = true;
    CHECK(utterlane_speaker_stream_open("diar.gguf", 4, "low_latency", 1, 192, 192, 160) == nullptr);
    CHECK(last_error() == "Invalid speaker cache/FIFO/update configuration");
    CHECK(fake_state().speaker_free_calls == 1);
    CHECK(fake_state().speaker_stream_begin_calls == 0);

    fake_reset();
    fake_state().speaker_fail_stream_begin = true;
    CHECK(utterlane_speaker_stream_open("diar.gguf", 4, "low_latency", 1, 192, 192, 160) == nullptr);
    CHECK(last_error() == "Cannot start speaker stream");
    CHECK(fake_state().speaker_free_calls == 1);

    fake_reset();
    fake_state().speaker_throw_stream_begin = true;
    CHECK(utterlane_speaker_stream_open("diar.gguf", 4, "low_latency", 1, 192, 192, 160) == nullptr);
    CHECK(last_error() == "upstream speaker stream failed");
    CHECK(fake_state().speaker_free_calls == 1);

    fake_reset();
    stream = utterlane_speaker_stream_open("diar.gguf", 4, "low_latency", 1, 192, 192, 160);
    CHECK(stream != nullptr);
    fake_state().speaker_push_marks_failed = true;
    CHECK(utterlane_speaker_stream_push(stream, pcm, 2, 0) == nullptr);
    CHECK(last_error() == "Native speaker inference failed; the speaker session must be restarted");
    utterlane_speaker_stream_close(stream);
    CHECK(fake_state().speaker_stream_free_calls == 1);
    CHECK(fake_state().speaker_free_calls == 1);

    fake_reset();
    stream = utterlane_speaker_stream_open("diar.gguf", 4, "low_latency", 1, 192, 192, 160);
    CHECK(stream != nullptr);
    fake_state().speaker_push_rows = 1401;
    CHECK(utterlane_speaker_stream_push(stream, pcm, 2, 0) == nullptr);
    CHECK(last_error() == "Invalid diarization result");
    utterlane_speaker_stream_close(stream);

    fake_reset();
    stream = utterlane_speaker_stream_open("diar.gguf", 4, "low_latency", 1, 192, 192, 160);
    CHECK(stream != nullptr);
    fake_state().speaker_throw_push = true;
    CHECK(utterlane_speaker_stream_push(stream, pcm, 2, 0) == nullptr);
    CHECK(last_error() == "upstream speaker push failed");
    utterlane_speaker_stream_close(stream);

    fake_reset();
    stream = utterlane_speaker_stream_open("diar.gguf", 4, "low_latency", 1, 192, 192, 160);
    CHECK(stream != nullptr);
    fake_state().speaker_end_marks_failed = true;
    CHECK(utterlane_speaker_stream_push(stream, pcm, 2, 1) == nullptr);
    CHECK(last_error() == "Native speaker inference failed; the speaker session must be restarted");
    utterlane_speaker_stream_close(stream);
}
}

int main() {
    try {
        test_version_and_compatibility_contract();
        test_null_and_invalid_arguments();
        test_parakeet_surface();
        test_parakeet_local_surface();
        test_parakeet_stream_surface();
        test_parakeet_stream_probe_schedule();
        test_session_surface();
        test_speaker_surface();
    } catch (const std::exception& error) {
        std::fprintf(stderr, "FAIL: %s\n", error.what());
        return 1;
    }
    std::printf("OK: %d checks passed\n", g_checks);
    return 0;
}

#include "utterlane_engine.h"

#include "crispasr_session.h"
#include "nemotron3_diar.h"
#include "parakeet.h"

#include <algorithm>
#include <cstddef>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <memory>
#include <new>
#include <stdexcept>
#include <string>
#include <vector>

// All upstream CrispASR headers and symbol names stay inside this adapter. The public JNI layer only sees utterlane_engine.h opaque handles and status queries.

#ifndef UTTERLANE_ENGINE_UPSTREAM_REVISION
#define UTTERLANE_ENGINE_UPSTREAM_REVISION "bundled"
#endif

namespace {
thread_local char g_last_error[512] = {};

void clear_error() noexcept { g_last_error[0] = '\0'; }

void set_error(const char* message) noexcept {
    std::snprintf(g_last_error, sizeof(g_last_error), "%s", message ? message : "");
}

void append_capability_names(char* destination, std::size_t capacity, uint64_t mask) noexcept {
    if (!destination || capacity == 0) return;
    destination[0] = '\0';
    struct NamedCapability {
        uint64_t bit;
        const char* name;
    };
    const NamedCapability capabilities[] = {
        {UTTERLANE_ENGINE_CAPABILITY_PARAKEET, "parakeet"},
        {UTTERLANE_ENGINE_CAPABILITY_SESSION, "session"},
        {UTTERLANE_ENGINE_CAPABILITY_STREAMING_DIARIZATION, "streaming-diarization"},
    };
    std::size_t used = 0;
    for (const auto& capability : capabilities) {
        if ((mask & capability.bit) == 0) continue;
        const int written = std::snprintf(destination + used, capacity - used, "%s%s", used ? ", " : "", capability.name);
        if (written < 0) break;
        const auto count = static_cast<std::size_t>(written);
        if (count >= capacity - used) {
            destination[capacity - 1] = '\0';
            break;
        }
        used += count;
    }
    if (used == 0) {
        std::snprintf(destination, capacity, "unsupported bits");
    }
}

void copy_message(char* destination, std::size_t capacity, const char* message) noexcept {
    if (!destination || capacity == 0) return;
    std::snprintf(destination, capacity, "%s", message ? message : "");
}

void format_mask_hex(uint64_t mask, char* high, std::size_t high_capacity, char* low, std::size_t low_capacity) noexcept {
    const auto high_word = static_cast<unsigned>(mask >> 32);
    const auto low_word = static_cast<unsigned>(mask & UINT64_C(0xffffffff));
    std::snprintf(high, high_capacity, "%08x", high_word);
    std::snprintf(low, low_capacity, "%08x", low_word);
}

bool ensure_engine_compatible() noexcept {
    return utterlane_engine_check_compatibility(
               UTTERLANE_ENGINE_API_VERSION, UTTERLANE_ENGINE_REQUIRED_CAPABILITIES, nullptr, 0) == UTTERLANE_ENGINE_OK;
}
}

// Layout copied from the pinned crispasr_c_api.cpp because the published header only forward-declares it. Keep this layout pinned and isolated here.
struct crispasr_open_params_v1 {
    int abi_version;
    int n_threads;
    int use_gpu;
    int verbosity;
    int flash_attn;
    int n_gpu_layers;
    int reserved[6];
};

static_assert(sizeof(crispasr_open_params_v1) == 48, "CrispASR open-params ABI changed; update the facade adapter");
static_assert(offsetof(crispasr_open_params_v1, flash_attn) == 16, "CrispASR open-params offset changed; update the facade adapter");

struct utterlane_parakeet_context {
    parakeet_context* native = nullptr;
};

struct utterlane_parakeet_result {
    parakeet_result* native = nullptr;
};

namespace {
utterlane_parakeet_result* wrap_parakeet_result(parakeet_result* native) {
    std::unique_ptr<parakeet_result, decltype(&parakeet_result_free)> guard(native, parakeet_result_free);
    auto wrapper = std::make_unique<utterlane_parakeet_result>();
    wrapper->native = guard.release();
    return wrapper.release();
}

// Restore the normal short-window attention setting even when a long decode
// fails or throws, so later dictation windows keep the model's default mode.
struct ParakeetAttentionRestore {
    parakeet_context* native;
    ~ParakeetAttentionRestore() {
        try {
            parakeet_set_att_context(native, -1, -1);
        } catch (...) {
        }
    }
};
}

struct utterlane_parakeet_stream {
    parakeet_context* native = nullptr;
    int sample_rate = 16000;
    int att_left = 256;
    int att_right = 256;
    int chunk_samples = 0;
    int overlap_samples = 0;
    int shift_samples = 0;
    int frame_dur_cs = 8;
    int overlap_frames = 0;
    std::vector<float> pcm;
    std::vector<float> enc;
    int t_enc_total = 0;
    int d_model = 0;
    long long buffer_start = 0;
    long long encoded_end = 0;
    long long total_samples = 0;
    long long stable_end = 0;
    int chunks = 0;
    int emitted_words = 0;
    bool finished = false;
    std::string output;
};

struct utterlane_session {
    crispasr_session* native = nullptr;
    utterlane_session_progress_callback callback = nullptr;
    void* callback_user = nullptr;

    static void progress_trampoline(int processed, int total, void* user_data) {
        auto* session = static_cast<utterlane_session*>(user_data);
        if (!session || !session->callback) return;
        try {
            session->callback(processed, total, session->callback_user);
        } catch (...) {
            // A callback must not unwind through the upstream C ABI.
        }
    }
};

struct utterlane_session_result {
    crispasr_session_result* native = nullptr;
};

struct utterlane_speaker_stream {
    nemotron3_diar_context* model = nullptr;
    nemotron3_diar_stream* stream = nullptr;
    utterlane_speaker_progress_callback callback = nullptr;
    void* callback_user = nullptr;
};

struct utterlane_speaker_chunk {
    std::vector<float> probabilities;
};

namespace {
struct SpeakerCallbackContext {
    utterlane_speaker_progress_callback callback = nullptr;
    void* user = nullptr;
};

void speaker_work_trampoline(void* user_data, int stage) {
    auto* context = static_cast<SpeakerCallbackContext*>(user_data);
    if (!context || !context->callback) return;
    try {
        context->callback(context->user, stage);
    } catch (...) {
        // A callback must not unwind through the upstream C ABI.
    }
}

bool stream_encode_chunk(utterlane_parakeet_stream* stream, int count) {
    int t_enc = 0;
    int d_model = 0;
    float* frames = parakeet_encode(stream->native, stream->pcm.data(), count, &t_enc, &d_model);
    if (!frames || t_enc <= 0 || d_model <= 0) {
        if (frames) std::free(frames);
        return false;
    }
    std::unique_ptr<float, decltype(&std::free)> owner(frames, std::free);
    if (stream->d_model == 0) stream->d_model = d_model;
    else if (stream->d_model != d_model) return false;
    const int skip = stream->chunks > 0 ? std::min(stream->overlap_frames, t_enc) : 0;
    const int keep = t_enc - skip;
    if (keep > 0) {
        stream->enc.insert(stream->enc.end(), frames + static_cast<std::size_t>(skip) * d_model,
            frames + static_cast<std::size_t>(skip + keep) * d_model);
    }
    stream->t_enc_total += keep;
    stream->chunks++;
    return true;
}
}

extern "C" {

uint32_t utterlane_engine_api_version(void) { return UTTERLANE_ENGINE_API_VERSION; }

uint64_t utterlane_engine_capabilities(void) { return UTTERLANE_ENGINE_REQUIRED_CAPABILITIES; }

const char* utterlane_engine_identity(void) { return "CrispASR"; }

utterlane_engine_status utterlane_engine_get_info(utterlane_engine_info* out_info) {
    if (!out_info) {
        set_error("Engine info output must not be null");
        return UTTERLANE_ENGINE_ERR_INVALID_ARGUMENT;
    }
    out_info->api_version = UTTERLANE_ENGINE_API_VERSION;
    out_info->capabilities = UTTERLANE_ENGINE_REQUIRED_CAPABILITIES;
    out_info->engine_name = utterlane_engine_identity();
    out_info->engine_version = UTTERLANE_ENGINE_UPSTREAM_REVISION;
    clear_error();
    return UTTERLANE_ENGINE_OK;
}

utterlane_engine_status utterlane_engine_check_compatibility(
    uint32_t required_api_version, uint64_t required_capabilities, char* error_message, size_t error_message_size) {
    if (error_message && error_message_size > 0) error_message[0] = '\0';
    const uint32_t runtime_api_version = UTTERLANE_ENGINE_API_VERSION;
    const uint64_t runtime_capabilities = UTTERLANE_ENGINE_REQUIRED_CAPABILITIES;
    const uint32_t required_major = required_api_version >> 16;
    const uint32_t required_minor = required_api_version & UINT32_C(0xffff);
    const uint32_t runtime_major = runtime_api_version >> 16;
    const uint32_t runtime_minor = runtime_api_version & UINT32_C(0xffff);
    const bool version_incompatible = required_major != runtime_major || required_minor > runtime_minor;
    const uint64_t missing_capabilities = required_capabilities & ~runtime_capabilities;
    if (!version_incompatible && missing_capabilities == 0) {
        clear_error();
        return UTTERLANE_ENGINE_OK;
    }
    char names[256] = {};
    append_capability_names(names, sizeof(names), missing_capabilities);
    char high[16] = {};
    char low[16] = {};
    format_mask_hex(missing_capabilities, high, sizeof(high), low, sizeof(low));
    char message[512] = {};
    if (version_incompatible && missing_capabilities != 0) {
        std::snprintf(message, sizeof(message),
            "Incompatible Utterlane engine: API required %u.%u, runtime %u.%u; missing capabilities (0x%s%s): %s",
            required_major, required_minor, runtime_major, runtime_minor, high, low, names);
    } else if (version_incompatible) {
        std::snprintf(message, sizeof(message),
            "Incompatible Utterlane engine API: required %u.%u, runtime %u.%u",
            required_major, required_minor, runtime_major, runtime_minor);
    } else {
        std::snprintf(message, sizeof(message),
            "Utterlane engine lacks required capabilities (0x%s%s): %s", high, low, names);
    }
    set_error(message);
    copy_message(error_message, error_message_size, message);
    return version_incompatible ? UTTERLANE_ENGINE_ERR_INCOMPATIBLE_API : UTTERLANE_ENGINE_ERR_MISSING_CAPABILITY;
}

const char* utterlane_engine_last_error(void) { return g_last_error; }

utterlane_parakeet_context* utterlane_parakeet_open(const char* model_path, int threads) {
    try {
        if (!ensure_engine_compatible()) return nullptr;
        if (threads < 1 || threads > 32) {
            set_error("Invalid ASR thread count");
            return nullptr;
        }
        if (!model_path || !*model_path) {
            set_error("Invalid model path");
            return nullptr;
        }
        auto wrapper = std::make_unique<utterlane_parakeet_context>();
        auto params = parakeet_context_default_params();
        params.n_threads = threads;
        params.use_gpu = false;
        params.verbosity = 0;
        wrapper->native = parakeet_init_from_file(model_path, params);
        if (!wrapper->native) {
            set_error("Cannot load the selected GGUF model");
            return nullptr;
        }
        clear_error();
        return wrapper.release();
    } catch (const std::exception& error) {
        set_error(error.what());
        return nullptr;
    } catch (...) {
        set_error("Unknown native engine failure");
        return nullptr;
    }
}

void utterlane_parakeet_close(utterlane_parakeet_context* context) {
    if (!context) return;
    try {
        if (context->native) parakeet_free(context->native);
    } catch (...) {
        // Closing must not unwind through the C ABI.
    }
    delete context;
}

utterlane_parakeet_result* utterlane_parakeet_transcribe(utterlane_parakeet_context* context, const float* pcm, int n_samples) {
    try {
        if (!context || !context->native || !pcm || n_samples <= 0) {
            set_error("Invalid bounded audio input");
            return nullptr;
        }
        parakeet_result* native = parakeet_transcribe_ex(context->native, pcm, n_samples, 0);
        if (!native) {
            set_error("GGUF transcription failed");
            return nullptr;
        }
        clear_error();
        return wrap_parakeet_result(native);
    } catch (const std::exception& error) {
        set_error(error.what());
        return nullptr;
    } catch (...) {
        set_error("Unknown native engine failure");
        return nullptr;
    }
}

utterlane_parakeet_result* utterlane_parakeet_transcribe_local(
    utterlane_parakeet_context* context, const float* pcm, int n_samples, int att_left, int att_right,
    utterlane_parakeet_progress_callback progress, void* user_data) {
    try {
        if (!context || !context->native || !pcm || n_samples <= 0) {
            set_error("Invalid bounded audio input");
            return nullptr;
        }
        if (att_left < 0 || att_right < 0) {
            set_error("Local attention context must be non-negative");
            return nullptr;
        }
        parakeet_set_att_context(context->native, att_left, att_right);
        ParakeetAttentionRestore restore{context->native};
        if (progress) progress(0, "encode", user_data);
        int t_enc = 0;
        int d_model = 0;
        float* frames = parakeet_encode(context->native, pcm, n_samples, &t_enc, &d_model);
        if (!frames || t_enc <= 0 || d_model <= 0) {
            if (frames) std::free(frames);
            set_error("GGUF precise transcription failed");
            return nullptr;
        }
        std::unique_ptr<float, decltype(&std::free)> frame_owner(frames, std::free);
        if (progress) progress(1, "encode", user_data);
        parakeet_result* native = parakeet_decode_frames(context->native, frame_owner.get(), t_enc, d_model, 0);
        if (!native) {
            set_error("GGUF precise transcription failed");
            return nullptr;
        }
        if (progress) progress(2, "decode", user_data);
        clear_error();
        return wrap_parakeet_result(native);
    } catch (const std::exception& error) {
        set_error(error.what());
        return nullptr;
    } catch (...) {
        set_error("Unknown native engine failure");
        return nullptr;
    }
}

utterlane_parakeet_stream* utterlane_parakeet_stream_open(
    utterlane_parakeet_context* context, int att_left, int att_right, int chunk_seconds, int overlap_seconds) {
    try {
        if (!context || !context->native) {
            set_error("Model is closed");
            return nullptr;
        }
        if (att_left < 0 || att_right < 0 || chunk_seconds < 2 || chunk_seconds > 30 ||
            overlap_seconds < 0 || overlap_seconds >= chunk_seconds) {
            set_error("Invalid streaming runtime options");
            return nullptr;
        }
        auto wrapper = std::make_unique<utterlane_parakeet_stream>();
        wrapper->native = context->native;
        wrapper->att_left = att_left;
        wrapper->att_right = att_right;
        wrapper->chunk_samples = chunk_seconds * wrapper->sample_rate;
        wrapper->overlap_samples = overlap_seconds * wrapper->sample_rate;
        wrapper->shift_samples = wrapper->chunk_samples - wrapper->overlap_samples;
        const int frame_dur_cs = parakeet_frame_dur_cs(context->native);
        wrapper->frame_dur_cs = frame_dur_cs > 0 ? frame_dur_cs : 8;
        wrapper->overlap_frames = static_cast<int>(
            static_cast<long long>(wrapper->overlap_samples) * 100 /
            (static_cast<long long>(wrapper->sample_rate) * wrapper->frame_dur_cs));
        parakeet_set_att_context(context->native, att_left, att_right);
        clear_error();
        return wrapper.release();
    } catch (const std::exception& error) {
        set_error(error.what());
        return nullptr;
    } catch (...) {
        set_error("Unknown native engine failure");
        return nullptr;
    }
}

const char* utterlane_parakeet_stream_push(
    utterlane_parakeet_stream* stream, const float* pcm, int n_samples, int final) {
    try {
        if (!stream || !stream->native) {
            set_error("Stream is closed");
            return nullptr;
        }
        if (n_samples < 0 || n_samples > 192000 || (n_samples > 0 && !pcm)) {
            set_error("Invalid bounded audio input");
            return nullptr;
        }
        if (stream->finished) {
            set_error("Stream is finished");
            return nullptr;
        }
        stream->output.clear();
        if (n_samples > 0) {
            stream->pcm.insert(stream->pcm.end(), pcm, pcm + n_samples);
            stream->total_samples += n_samples;
        }
        bool encoded_any = false;
        while (true) {
            const std::size_t available = stream->pcm.size();
            if (available >= static_cast<std::size_t>(stream->chunk_samples)) {
                if (!stream_encode_chunk(stream, stream->chunk_samples)) {
                    set_error("GGUF streaming transcription failed");
                    return nullptr;
                }
                stream->encoded_end = stream->buffer_start + stream->chunk_samples;
                stream->pcm.erase(stream->pcm.begin(), stream->pcm.begin() + stream->shift_samples);
                stream->buffer_start += stream->shift_samples;
                encoded_any = true;
                continue;
            }
            if (final && available > 0 && stream->total_samples > stream->encoded_end) {
                if (!stream_encode_chunk(stream, static_cast<int>(available))) {
                    set_error("GGUF streaming transcription failed");
                    return nullptr;
                }
                stream->encoded_end = stream->total_samples;
                stream->buffer_start = stream->total_samples;
                stream->pcm.clear();
                encoded_any = true;
            }
            break;
        }
        if (final) {
            stream->pcm.clear();
            stream->buffer_start = stream->total_samples;
        }
        if (encoded_any || final) {
            if (stream->t_enc_total <= 0 || stream->d_model <= 0) {
                if (final) stream->stable_end = stream->total_samples;
                clear_error();
                return stream->output.c_str();
            }
            std::unique_ptr<parakeet_result, decltype(&parakeet_result_free)> result(
                parakeet_decode_frames(stream->native, stream->enc.data(), stream->t_enc_total, stream->d_model, 0),
                parakeet_result_free);
            if (!result || result->n_words < 0 || (result->n_words > 0 && !result->words)) {
                set_error("GGUF streaming transcription failed");
                return nullptr;
            }
            int64_t cut_cs = INT64_MAX;
            if (final) {
                stream->stable_end = stream->total_samples;
            } else {
                const long long stable = std::max(0LL, stream->encoded_end - stream->overlap_samples);
                stream->stable_end = stable;
                cut_cs = stable * 100 / stream->sample_rate;
            }
            int emitted = std::min(stream->emitted_words, result->n_words);
            for (int index = emitted; index < result->n_words; ++index) {
                const parakeet_word_data& word = result->words[index];
                if (!final && word.t1 > cut_cs) break;
                if (word.text[0] != '\0') {
                    if (!stream->output.empty()) stream->output.push_back(' ');
                    stream->output += word.text;
                }
                stream->emitted_words = index + 1;
            }
        }
        if (final) stream->finished = true;
        clear_error();
        return stream->output.c_str();
    } catch (const std::exception& error) {
        set_error(error.what());
        return nullptr;
    } catch (...) {
        set_error("Unknown native engine failure");
        return nullptr;
    }
}

int64_t utterlane_parakeet_stream_stable_samples(const utterlane_parakeet_stream* stream) {
    return stream ? stream->stable_end : 0;
}

void utterlane_parakeet_stream_close(utterlane_parakeet_stream* stream) {
    if (!stream) return;
    try {
        if (stream->native) parakeet_set_att_context(stream->native, -1, -1);
    } catch (...) {
    }
    delete stream;
}

int utterlane_parakeet_result_token_count(const utterlane_parakeet_result* result) {
    if (!result || !result->native) return -1;
    return result->native->n_tokens >= 0 && result->native->tokens ? result->native->n_tokens : -1;
}

const char* utterlane_parakeet_result_token_text(const utterlane_parakeet_result* result, int index) {
    if (!result || !result->native || !result->native->tokens) return nullptr;
    if (index < 0 || index >= result->native->n_tokens) return nullptr;
    return result->native->tokens[index].text;
}

int64_t utterlane_parakeet_result_token_t0_cs(const utterlane_parakeet_result* result, int index) {
    if (!result || !result->native || !result->native->tokens) return 0;
    if (index < 0 || index >= result->native->n_tokens) return 0;
    return result->native->tokens[index].t0;
}

int64_t utterlane_parakeet_result_token_t1_cs(const utterlane_parakeet_result* result, int index) {
    if (!result || !result->native || !result->native->tokens) return 0;
    if (index < 0 || index >= result->native->n_tokens) return 0;
    return result->native->tokens[index].t1;
}

void utterlane_parakeet_result_free(utterlane_parakeet_result* result) {
    if (!result) return;
    try {
        if (result->native) parakeet_result_free(result->native);
    } catch (...) {
        // Freeing must not unwind through the C ABI.
    }
    delete result;
}

utterlane_session* utterlane_session_open(const char* model_path, const char* backend_name, const char* codec_path, int threads) {
    try {
        if (!ensure_engine_compatible()) return nullptr;
        if (threads < 1 || threads > 32) {
            set_error("Invalid ASR thread count");
            return nullptr;
        }
        if (!model_path || !*model_path) {
            set_error("Invalid model path");
            return nullptr;
        }
        auto wrapper = std::make_unique<utterlane_session>();
        crispasr_open_params_v1 params{};
        params.abi_version = 2;
        params.n_threads = threads;
        params.use_gpu = 0;
        params.verbosity = 0;
        params.flash_attn = 1;
        params.n_gpu_layers = 0;
        const char* explicit_backend = backend_name && *backend_name ? backend_name : nullptr;
        crispasr_session* native = crispasr_session_open_with_params(model_path, explicit_backend, &params);
        if (!native) {
            set_error("CrispASR could not load this model. Import a supported speech model and its companion files.");
            return nullptr;
        }
        std::unique_ptr<crispasr_session, decltype(&crispasr_session_close)> guard(native, crispasr_session_close);
        if (codec_path != nullptr && crispasr_session_set_codec_path(guard.get(), codec_path) != 0) {
            set_error("Cannot load the selected audio tokenizer / codec companion");
            return nullptr;
        }
        wrapper->native = guard.release();
        clear_error();
        return wrapper.release();
    } catch (const std::exception& error) {
        set_error(error.what());
        return nullptr;
    } catch (...) {
        set_error("Unknown native engine failure");
        return nullptr;
    }
}

void utterlane_session_set_progress_callback(
    utterlane_session* session, utterlane_session_progress_callback callback, void* user_data) {
    try {
        if (!session || !session->native) {
            set_error("Session is closed");
            return;
        }
        session->callback = callback;
        session->callback_user = user_data;
        crispasr_session_set_progress_callback(
            session->native, callback ? &utterlane_session::progress_trampoline : nullptr, callback ? session : nullptr);
    } catch (...) {
        set_error("Unknown native engine failure");
    }
}

utterlane_session_result* utterlane_session_transcribe(utterlane_session* session, const float* pcm, int n_samples) {
    try {
        if (!session || !session->native) {
            set_error("Model is closed");
            return nullptr;
        }
        if (!pcm || n_samples <= 0) {
            set_error("Invalid bounded audio input");
            return nullptr;
        }
        crispasr_session_result* native = crispasr_session_transcribe(session->native, pcm, n_samples);
        if (!native) {
            set_error("CrispASR speech transcription failed");
            return nullptr;
        }
        std::unique_ptr<crispasr_session_result, decltype(&crispasr_session_result_free)> guard(native, crispasr_session_result_free);
        auto wrapper = std::make_unique<utterlane_session_result>();
        wrapper->native = guard.release();
        clear_error();
        return wrapper.release();
    } catch (const std::exception& error) {
        set_error(error.what());
        return nullptr;
    } catch (...) {
        set_error("Unknown native engine failure");
        return nullptr;
    }
}

int utterlane_session_result_segment_count(const utterlane_session_result* result) {
    if (!result || !result->native) return -1;
    return crispasr_session_result_n_segments(result->native);
}

const char* utterlane_session_result_segment_text(const utterlane_session_result* result, int segment) {
    if (!result || !result->native) return nullptr;
    const int count = crispasr_session_result_n_segments(result->native);
    if (segment < 0 || segment >= count) return nullptr;
    return crispasr_session_result_segment_text(result->native, segment);
}

int utterlane_session_result_word_count(const utterlane_session_result* result, int segment) {
    if (!result || !result->native) return -1;
    const int count = crispasr_session_result_n_segments(result->native);
    if (segment < 0 || segment >= count) return -1;
    return crispasr_session_result_n_words(result->native, segment);
}

const char* utterlane_session_result_word_text(const utterlane_session_result* result, int segment, int word) {
    if (!result || !result->native) return nullptr;
    const int segments = crispasr_session_result_n_segments(result->native);
    if (segment < 0 || segment >= segments) return nullptr;
    const int words = crispasr_session_result_n_words(result->native, segment);
    if (word < 0 || word >= words) return nullptr;
    return crispasr_session_result_word_text(result->native, segment, word);
}

int64_t utterlane_session_result_word_t0_cs(const utterlane_session_result* result, int segment, int word) {
    if (!result || !result->native) return 0;
    const int segments = crispasr_session_result_n_segments(result->native);
    if (segment < 0 || segment >= segments) return 0;
    const int words = crispasr_session_result_n_words(result->native, segment);
    if (word < 0 || word >= words) return 0;
    return crispasr_session_result_word_t0(result->native, segment, word);
}

int64_t utterlane_session_result_word_t1_cs(const utterlane_session_result* result, int segment, int word) {
    if (!result || !result->native) return 0;
    const int segments = crispasr_session_result_n_segments(result->native);
    if (segment < 0 || segment >= segments) return 0;
    const int words = crispasr_session_result_n_words(result->native, segment);
    if (word < 0 || word >= words) return 0;
    return crispasr_session_result_word_t1(result->native, segment, word);
}

void utterlane_session_result_free(utterlane_session_result* result) {
    if (!result) return;
    try {
        if (result->native) crispasr_session_result_free(result->native);
    } catch (...) {
        // Freeing must not unwind through the C ABI.
    }
    delete result;
}

void utterlane_session_close(utterlane_session* session) {
    if (!session) return;
    try {
        if (session->native) {
            crispasr_session_set_progress_callback(session->native, nullptr, nullptr);
            crispasr_session_close(session->native);
        }
    } catch (...) {
        // Closing must not unwind through the C ABI.
    }
    delete session;
}

utterlane_speaker_stream* utterlane_speaker_stream_open(
    const char* model_path, int threads, const char* mode, int batch, int cache, int fifo, int update) {
    try {
        if (!ensure_engine_compatible()) return nullptr;
        if (threads < 1 || threads > 32 || batch < 1 || batch > 16 || !model_path || !*model_path || !mode || !*mode) {
            set_error("Invalid speaker runtime options");
            return nullptr;
        }
        auto wrapper = std::make_unique<utterlane_speaker_stream>();
        auto params = nemotron3_diar_default_params();
        params.n_threads = threads;
        params.use_gpu = false;
        params.verbosity = 0;
        std::unique_ptr<nemotron3_diar_context, decltype(&nemotron3_diar_free)> model_guard(
            nemotron3_diar_init_from_file(model_path, params), nemotron3_diar_free);
        if (!model_guard || nemotron3_diar_n_speakers(model_guard.get()) != 8) {
            set_error("Cannot load the eight-speaker diarization model");
            return nullptr;
        }
        if (utterlane_n3d_options_v1(model_guard.get(), cache, fifo, update) != 0) {
            set_error("Invalid speaker cache/FIFO/update configuration");
            return nullptr;
        }
        std::unique_ptr<nemotron3_diar_stream, decltype(&nemotron3_diar_stream_free)> stream_guard(
            nemotron3_diar_stream_begin(model_guard.get(), mode), nemotron3_diar_stream_free);
        if (!stream_guard) {
            set_error("Cannot start speaker stream");
            return nullptr;
        }
        nemotron3_diar_stream_set_catchup(stream_guard.get(), batch);
        wrapper->model = model_guard.release();
        wrapper->stream = stream_guard.release();
        clear_error();
        return wrapper.release();
    } catch (const std::exception& error) {
        set_error(error.what());
        return nullptr;
    } catch (...) {
        set_error("Unknown native engine failure");
        return nullptr;
    }
}

void utterlane_speaker_stream_set_progress_callback(
    utterlane_speaker_stream* stream, utterlane_speaker_progress_callback callback, void* user_data) {
    if (!stream) {
        set_error("Speaker stream is closed");
        return;
    }
    stream->callback = callback;
    stream->callback_user = user_data;
}

utterlane_speaker_chunk* utterlane_speaker_stream_push(
    utterlane_speaker_stream* stream, const float* pcm, int n_samples, int final) {
    try {
        if (!stream || !stream->model || !stream->stream) {
            set_error("Speaker stream is closed");
            return nullptr;
        }
        if (n_samples < 0 || (n_samples > 0 && !pcm)) {
            set_error("Invalid bounded audio input");
            return nullptr;
        }
        auto chunk = std::make_unique<utterlane_speaker_chunk>();
        SpeakerCallbackContext callback_context{stream->callback, stream->callback_user};
        utterlane_n3d_set_work_callback(
            stream->model, stream->callback ? &speaker_work_trampoline : nullptr, stream->callback ? &callback_context : nullptr);
        struct CallbackLease {
            nemotron3_diar_context* model;
            ~CallbackLease() {
                try {
                    utterlane_n3d_set_work_callback(model, nullptr, nullptr);
                } catch (...) {
                    // Clearing the callback must not unwind through the C ABI.
                }
            }
        } lease{stream->model};
        auto collect = [&](float* raw, int rows) {
            std::unique_ptr<float, decltype(&std::free)> owner(raw, std::free);
            if (utterlane_n3d_stream_failed(stream->stream)) {
                throw std::runtime_error("Native speaker inference failed; the speaker session must be restarted");
            }
            if (rows < 0 || rows > 1400 || (rows > 0 && !raw)) {
                throw std::runtime_error("Invalid diarization result");
            }
            if (rows > 0) {
                chunk->probabilities.insert(
                    chunk->probabilities.end(), raw, raw + static_cast<std::size_t>(rows) * std::size_t{8});
            }
        };
        int rows = 0;
        if (n_samples > 0) {
            float* raw = nemotron3_diar_stream_push(stream->stream, pcm, n_samples, &rows);
            collect(raw, rows);
        }
        if (final) {
            rows = 0;
            float* raw = nemotron3_diar_stream_end(stream->stream, &rows);
            collect(raw, rows);
        }
        clear_error();
        return chunk.release();
    } catch (const std::exception& error) {
        set_error(error.what());
        return nullptr;
    } catch (...) {
        set_error("Unknown native engine failure");
        return nullptr;
    }
}

int utterlane_speaker_chunk_row_count(const utterlane_speaker_chunk* chunk) {
    if (!chunk || chunk->probabilities.size() % 8 != 0) return -1;
    return static_cast<int>(chunk->probabilities.size() / 8);
}

const float* utterlane_speaker_chunk_data(const utterlane_speaker_chunk* chunk) {
    if (!chunk || chunk->probabilities.empty()) return nullptr;
    return chunk->probabilities.data();
}

void utterlane_speaker_chunk_free(utterlane_speaker_chunk* chunk) { delete chunk; }

void utterlane_speaker_stream_close(utterlane_speaker_stream* stream) {
    if (!stream) return;
    try {
        if (stream->stream) {
            nemotron3_diar_stream_free(stream->stream);
            stream->stream = nullptr;
        }
    } catch (...) {
        // Closing must not unwind through the C ABI.
    }
    try {
        if (stream->model) {
            utterlane_n3d_set_work_callback(stream->model, nullptr, nullptr);
            nemotron3_diar_free(stream->model);
            stream->model = nullptr;
        }
    } catch (...) {
        // Closing must not unwind through the C ABI.
    }
    delete stream;
}

}

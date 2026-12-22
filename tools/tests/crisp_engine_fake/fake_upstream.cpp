#include "fake_upstream.h"

#include "crispasr_session.h"
#include "nemotron3_diar.h"
#include "parakeet.h"

#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <stdexcept>

namespace {
FakeEngineState g_state;

void copy_text(char* destination, std::size_t capacity, const char* source) {
    if (capacity == 0) return;
    std::snprintf(destination, capacity, "%s", source ? source : "");
}
}

FakeEngineState& fake_state() { return g_state; }
void fake_reset() { g_state = FakeEngineState{}; }

struct parakeet_context {
    int marker = 1;
};

struct crispasr_session {
    crispasr_progress_callback callback = nullptr;
    void* callback_user = nullptr;
};

struct crispasr_session_result {
    const char* segments[2] = {"hello world", "again"};
    int words[2] = {2, 1};
    const char* word_text[2][2] = {{"hello", "world"}, {"again", nullptr}};
    int64_t t0[2][2] = {{10, 40}, {0, 0}};
    int64_t t1[2][2] = {{35, 80}, {0, 0}};
};

struct nemotron3_diar_context {
    int speakers = 8;
    utterlane_n3d_work_callback callback = nullptr;
    void* callback_user = nullptr;
};

struct nemotron3_diar_stream {
    int catchup = 1;
    bool failed = false;
    nemotron3_diar_context* owner = nullptr;
};

namespace {
float* make_rows(int rows, float base) {
    if (rows <= 0) return nullptr;
    auto* data = static_cast<float*>(std::malloc(sizeof(float) * 8 * static_cast<std::size_t>(rows)));
    if (!data) throw std::bad_alloc();
    for (int row = 0; row < rows; ++row) {
        for (int column = 0; column < 8; ++column) {
            data[row * 8 + column] = base + static_cast<float>(row * 8 + column);
        }
    }
    return data;
}
}

extern "C" {

struct parakeet_context_params parakeet_context_default_params(void) {
    ++g_state.parakeet_default_calls;
    parakeet_context_params params{};
    params.n_threads = 4;
    params.use_flash = true;
    params.verbosity = 2;
    params.use_gpu = true;
    return params;
}

struct parakeet_context* parakeet_init_from_file(const char* path_model, struct parakeet_context_params params) {
    ++g_state.parakeet_init_calls;
    g_state.last_parakeet_threads = params.n_threads;
    g_state.last_parakeet_use_gpu = params.use_gpu ? 1 : 0;
    g_state.last_parakeet_verbosity = params.verbosity;
    g_state.last_parakeet_use_flash = params.use_flash ? 1 : 0;
    copy_text(g_state.last_parakeet_path, sizeof(g_state.last_parakeet_path), path_model);
    if (g_state.throw_parakeet_open) throw std::runtime_error("upstream parakeet open failed");
    if (g_state.fail_parakeet_open) return nullptr;
    try {
        return new parakeet_context();
    } catch (...) {
        return nullptr;
    }
}

void parakeet_free(struct parakeet_context* ctx) {
    if (!ctx) return;
    ++g_state.parakeet_free_calls;
    delete ctx;
}

namespace {
parakeet_result* make_fake_parakeet_result() {
    auto* result = new parakeet_result{};
    result->text = nullptr;
    result->tokens = static_cast<parakeet_token_data*>(std::calloc(2, sizeof(parakeet_token_data)));
    result->n_tokens = 2;
    result->words = nullptr;
    result->n_words = 0;
    result->tokens[0].id = 1;
    copy_text(result->tokens[0].text, sizeof(result->tokens[0].text), "he");
    result->tokens[0].t0 = 10;
    result->tokens[0].t1 = 25;
    result->tokens[1].id = 2;
    copy_text(result->tokens[1].text, sizeof(result->tokens[1].text), "llo");
    result->tokens[1].t0 = 25;
    result->tokens[1].t1 = 80;
    result->words = static_cast<parakeet_word_data*>(std::calloc(1, sizeof(parakeet_word_data)));
    result->n_words = 1;
    copy_text(result->words[0].text, sizeof(result->words[0].text), "hello");
    result->words[0].t0 = 10;
    result->words[0].t1 = 80;
    result->words[0].p = 0.9f;
    return result;
}
}

void parakeet_set_att_context(struct parakeet_context* ctx, int left, int right) {
    (void)ctx;
    ++g_state.parakeet_att_calls;
    g_state.parakeet_att_left = left;
    g_state.parakeet_att_right = right;
}

int parakeet_frame_dur_cs(struct parakeet_context* ctx) {
    (void)ctx;
    return 8;
}

float* parakeet_encode(struct parakeet_context* ctx, const float* samples, int n_samples, int* out_T_enc, int* out_d_model) {
    (void)ctx;
    ++g_state.parakeet_encode_calls;
    g_state.parakeet_encode_samples = n_samples;
    g_state.parakeet_encode_sample0 = samples && n_samples > 0 ? samples[0] : 0.0f;
    if (g_state.throw_parakeet_encode) throw std::runtime_error("upstream parakeet encode failed");
    if (g_state.fail_parakeet_encode) return nullptr;
    float* out = static_cast<float*>(std::malloc(sizeof(float) * 4));
    if (out) {
        out[0] = 0.5f;
        out[1] = -0.25f;
        out[2] = 0.125f;
        out[3] = 0.75f;
    }
    if (out_T_enc) *out_T_enc = 2;
    if (out_d_model) *out_d_model = 2;
    return out;
}

struct parakeet_result* parakeet_decode_frames(struct parakeet_context* ctx, const float* enc_frames, int T_enc, int d_model, int64_t t_offset_cs) {
    (void)ctx;
    (void)enc_frames;
    (void)t_offset_cs;
    ++g_state.parakeet_decode_frames_calls;
    g_state.parakeet_decode_frames_T = T_enc;
    g_state.parakeet_decode_frames_d = d_model;
    if (g_state.throw_parakeet_decode_frames) throw std::runtime_error("upstream parakeet decode failed");
    if (g_state.fail_parakeet_decode_frames) return nullptr;
    return make_fake_parakeet_result();
}

struct parakeet_result* parakeet_transcribe_ex(struct parakeet_context* ctx, const float* samples, int n_samples, int64_t t_offset_cs) {
    ++g_state.parakeet_transcribe_calls;
    g_state.last_parakeet_samples = n_samples;
    g_state.last_parakeet_sample0 = samples && n_samples > 0 ? samples[0] : 0.0f;
    g_state.last_parakeet_offset = t_offset_cs;
    (void)ctx;
    if (g_state.throw_parakeet_transcribe) throw std::runtime_error("upstream parakeet transcribe failed");
    if (g_state.fail_parakeet_transcribe) return nullptr;
    return make_fake_parakeet_result();
}

void parakeet_result_free(struct parakeet_result* r) {
    if (!r) return;
    ++g_state.parakeet_result_free_calls;
    std::free(r->tokens);
    std::free(r->words);
    delete r;
}

struct crispasr_open_params_v1 {
    int abi_version;
    int n_threads;
    int use_gpu;
    int verbosity;
    int flash_attn;
    int n_gpu_layers;
    int reserved[6];
};

struct crispasr_session* crispasr_session_open_with_params(const char* model_path, const char* backend_name, const struct crispasr_open_params_v1* params) {
    (void)model_path;
    ++g_state.session_open_calls;
    g_state.session_backend_is_null = backend_name == nullptr;
    g_state.session_last_backend[0] = '\0';
    if (backend_name) copy_text(g_state.session_last_backend, sizeof(g_state.session_last_backend), backend_name);
    if (params) {
        g_state.session_last_abi_version = params->abi_version;
        g_state.session_last_threads = params->n_threads;
        g_state.session_last_use_gpu = params->use_gpu;
        g_state.session_last_verbosity = params->verbosity;
        g_state.session_last_flash_attn = params->flash_attn;
        g_state.session_last_n_gpu_layers = params->n_gpu_layers;
        g_state.session_last_reserved_nonzero = 0;
        for (int value : params->reserved) {
            if (value != 0) ++g_state.session_last_reserved_nonzero;
        }
    }
    if (g_state.throw_session_open) throw std::runtime_error("upstream session open failed");
    if (g_state.fail_session_open) return nullptr;
    try {
        return new crispasr_session();
    } catch (...) {
        return nullptr;
    }
}

void crispasr_session_set_progress_callback(struct crispasr_session* s, crispasr_progress_callback cb, void* user_data) {
    ++g_state.session_set_progress_calls;
    if (!s) return;
    s->callback = cb;
    s->callback_user = user_data;
}

int crispasr_session_set_codec_path(struct crispasr_session* s, const char* path) {
    (void)s;
    ++g_state.session_codec_calls;
    g_state.session_codec_is_null = path == nullptr;
    g_state.session_last_codec[0] = '\0';
    if (path) copy_text(g_state.session_last_codec, sizeof(g_state.session_last_codec), path);
    if (g_state.throw_session_codec) throw std::runtime_error("upstream session codec failed");
    if (g_state.fail_session_codec) return -1;
    return 0;
}

struct crispasr_session_result* crispasr_session_transcribe(struct crispasr_session* s, const float* pcm, int n_samples) {
    ++g_state.session_transcribe_calls;
    g_state.session_last_samples = n_samples;
    g_state.session_last_sample0 = pcm && n_samples > 0 ? pcm[0] : 0.0f;
    g_state.session_last_transcribe_had_callback = s && s->callback != nullptr;
    if (g_state.throw_session_transcribe) throw std::runtime_error("upstream session transcribe failed");
    if (g_state.fail_session_transcribe) return nullptr;
    if (s && s->callback) {
        s->callback(1000, 2000, s->callback_user);
        ++g_state.session_progress_invocations;
        s->callback(2000, 2000, s->callback_user);
        ++g_state.session_progress_invocations;
    }
    try {
        return new crispasr_session_result();
    } catch (...) {
        return nullptr;
    }
}

int crispasr_session_result_n_segments(struct crispasr_session_result* r) { return r ? 2 : 0; }

const char* crispasr_session_result_segment_text(struct crispasr_session_result* r, int i) {
    if (!r || i < 0 || i >= 2) return nullptr;
    return r->segments[i];
}

int crispasr_session_result_n_words(struct crispasr_session_result* r, int i_seg) {
    if (!r || i_seg < 0 || i_seg >= 2) return -1;
    return r->words[i_seg];
}

const char* crispasr_session_result_word_text(struct crispasr_session_result* r, int i_seg, int i_word) {
    if (!r || i_seg < 0 || i_seg >= 2 || i_word < 0 || i_word >= r->words[i_seg]) return nullptr;
    return r->word_text[i_seg][i_word];
}

int64_t crispasr_session_result_word_t0(struct crispasr_session_result* r, int i_seg, int i_word) {
    if (!r || i_seg < 0 || i_seg >= 2 || i_word < 0 || i_word >= r->words[i_seg]) return 0;
    return r->t0[i_seg][i_word];
}

int64_t crispasr_session_result_word_t1(struct crispasr_session_result* r, int i_seg, int i_word) {
    if (!r || i_seg < 0 || i_seg >= 2 || i_word < 0 || i_word >= r->words[i_seg]) return 0;
    return r->t1[i_seg][i_word];
}

void crispasr_session_result_free(struct crispasr_session_result* r) {
    if (!r) return;
    ++g_state.session_result_free_calls;
    delete r;
}

void crispasr_session_close(struct crispasr_session* s) {
    if (!s) return;
    ++g_state.session_close_calls;
    delete s;
}

struct nemotron3_diar_params nemotron3_diar_default_params(void) {
    ++g_state.speaker_default_calls;
    nemotron3_diar_params params{};
    params.n_threads = 4;
    params.use_gpu = true;
    params.verbosity = 3;
    return params;
}

struct nemotron3_diar_context* nemotron3_diar_init_from_file(const char* path, struct nemotron3_diar_params params) {
    ++g_state.speaker_init_calls;
    g_state.speaker_last_threads = params.n_threads;
    g_state.speaker_last_use_gpu = params.use_gpu ? 1 : 0;
    g_state.speaker_last_verbosity = params.verbosity;
    copy_text(g_state.speaker_last_path, sizeof(g_state.speaker_last_path), path);
    if (g_state.speaker_throw_init) throw std::runtime_error("upstream speaker init failed");
    if (g_state.speaker_fail_init) return nullptr;
    try {
        auto* context = new nemotron3_diar_context();
        context->speakers = g_state.speaker_speakers;
        return context;
    } catch (...) {
        return nullptr;
    }
}

void nemotron3_diar_free(struct nemotron3_diar_context* ctx) {
    if (!ctx) return;
    ++g_state.speaker_free_calls;
    g_state.order_clock++;
    g_state.speaker_model_free_order = g_state.order_clock;
    delete ctx;
}

int nemotron3_diar_n_speakers(struct nemotron3_diar_context* ctx) {
    ++g_state.speaker_n_speakers_calls;
    return ctx ? ctx->speakers : 0;
}

int utterlane_n3d_options_v1(struct nemotron3_diar_context* ctx, int cache, int fifo, int update) {
    (void)ctx;
    ++g_state.speaker_options_calls;
    g_state.speaker_last_cache = cache;
    g_state.speaker_last_fifo = fifo;
    g_state.speaker_last_update = update;
    return g_state.speaker_fail_options ? -1 : 0;
}

void utterlane_n3d_set_work_callback(struct nemotron3_diar_context* ctx, utterlane_n3d_work_callback callback, void* user) {
    ++g_state.speaker_set_callback_calls;
    if (!ctx) return;
    ctx->callback = callback;
    ctx->callback_user = user;
}

struct nemotron3_diar_stream* nemotron3_diar_stream_begin(struct nemotron3_diar_context* ctx, const char* mode) {
    (void)ctx;
    ++g_state.speaker_stream_begin_calls;
    copy_text(g_state.speaker_last_mode, sizeof(g_state.speaker_last_mode), mode);
    if (g_state.speaker_throw_stream_begin) throw std::runtime_error("upstream speaker stream failed");
    if (g_state.speaker_fail_stream_begin) return nullptr;
    auto* stream = new nemotron3_diar_stream();
    stream->owner = ctx;
    return stream;
}

float* nemotron3_diar_stream_push(struct nemotron3_diar_stream* st, const float* pcm, int n_samples, int* out_rows) {
    ++g_state.speaker_push_calls;
    g_state.speaker_last_samples = n_samples;
    g_state.speaker_last_sample0 = pcm && n_samples > 0 ? pcm[0] : 0.0f;
    if (g_state.speaker_throw_push) throw std::runtime_error("upstream speaker push failed");
    if (st && st->owner && st->owner->callback) {
        st->owner->callback(st->owner->callback_user, 0);
        ++g_state.speaker_work_invocations;
        g_state.speaker_last_stage = 0;
    }
    if (g_state.speaker_push_marks_failed && st) st->failed = true;
    int rows = g_state.speaker_push_rows;
    if (out_rows) *out_rows = rows;
    return make_rows(rows, 1.0f);
}

float* nemotron3_diar_stream_end(struct nemotron3_diar_stream* st, int* out_rows) {
    ++g_state.speaker_end_calls;
    if (g_state.speaker_throw_end) throw std::runtime_error("upstream speaker end failed");
    if (st && st->owner && st->owner->callback) {
        st->owner->callback(st->owner->callback_user, 2);
        ++g_state.speaker_work_invocations;
        g_state.speaker_last_stage = 2;
    }
    if (g_state.speaker_end_marks_failed && st) st->failed = true;
    int rows = g_state.speaker_end_rows;
    if (out_rows) *out_rows = rows;
    return make_rows(rows, 9.0f);
}

void nemotron3_diar_stream_free(struct nemotron3_diar_stream* st) {
    if (!st) return;
    ++g_state.speaker_stream_free_calls;
    g_state.order_clock++;
    g_state.speaker_stream_free_order = g_state.order_clock;
    delete st;
}

void nemotron3_diar_stream_set_catchup(struct nemotron3_diar_stream* st, int max_chunks) {
    ++g_state.speaker_catchup_calls;
    g_state.speaker_last_catchup = max_chunks;
    if (st) st->catchup = max_chunks;
}

bool utterlane_n3d_stream_failed(const struct nemotron3_diar_stream* stream) { return !stream || stream->failed; }

}

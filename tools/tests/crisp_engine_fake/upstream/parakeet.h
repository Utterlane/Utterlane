#pragma once

#include <stdbool.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

struct parakeet_context;

struct parakeet_context_params {
    int n_threads;
    bool use_flash;
    int verbosity;
    bool use_gpu;
};

struct parakeet_token_data {
    int id;
    char text[48];
    int64_t t0;
    int64_t t1;
    float p;
};

struct parakeet_word_data {
    char text[64];
    int64_t t0;
    int64_t t1;
    float p;
};

struct parakeet_result {
    char* text;
    struct parakeet_token_data* tokens;
    int n_tokens;
    struct parakeet_word_data* words;
    int n_words;
};

struct parakeet_context_params parakeet_context_default_params(void);
struct parakeet_context* parakeet_init_from_file(const char* path_model, struct parakeet_context_params params);
void parakeet_free(struct parakeet_context* ctx);
void parakeet_set_att_context(struct parakeet_context* ctx, int left, int right);
int parakeet_frame_dur_cs(struct parakeet_context* ctx);
float* parakeet_encode(struct parakeet_context* ctx, const float* samples, int n_samples, int* out_T_enc, int* out_d_model);
struct parakeet_result* parakeet_decode_frames(struct parakeet_context* ctx, const float* enc_frames, int T_enc, int d_model, int64_t t_offset_cs);
struct parakeet_result* parakeet_transcribe_ex(struct parakeet_context* ctx, const float* samples, int n_samples, int64_t t_offset_cs);
void parakeet_result_free(struct parakeet_result* r);

#ifdef __cplusplus
}
#endif

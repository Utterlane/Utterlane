#pragma once

#include <stdbool.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

struct nemotron3_diar_context;
struct nemotron3_diar_stream;

struct nemotron3_diar_params {
    int n_threads;
    bool use_gpu;
    int verbosity;
};

struct nemotron3_diar_params nemotron3_diar_default_params(void);
struct nemotron3_diar_context* nemotron3_diar_init_from_file(const char* path, struct nemotron3_diar_params params);
void nemotron3_diar_free(struct nemotron3_diar_context* ctx);
int nemotron3_diar_n_speakers(struct nemotron3_diar_context* ctx);
int utterlane_n3d_options_v1(struct nemotron3_diar_context* ctx, int cache, int fifo, int update);
typedef void (*utterlane_n3d_work_callback)(void* user, int stage);
void utterlane_n3d_set_work_callback(struct nemotron3_diar_context* ctx, utterlane_n3d_work_callback callback, void* user);
struct nemotron3_diar_stream* nemotron3_diar_stream_begin(struct nemotron3_diar_context* ctx, const char* mode);
float* nemotron3_diar_stream_push(struct nemotron3_diar_stream* st, const float* pcm, int n_samples, int* out_rows);
float* nemotron3_diar_stream_end(struct nemotron3_diar_stream* st, int* out_rows);
void nemotron3_diar_stream_free(struct nemotron3_diar_stream* st);
void nemotron3_diar_stream_set_catchup(struct nemotron3_diar_stream* st, int max_chunks);
bool utterlane_n3d_stream_failed(const struct nemotron3_diar_stream* stream);

#ifdef __cplusplus
}
#endif

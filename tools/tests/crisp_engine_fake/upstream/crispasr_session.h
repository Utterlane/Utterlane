#pragma once

#include <stdbool.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

struct crispasr_open_params_v1;
struct crispasr_session;
struct crispasr_session_result;

typedef void (*crispasr_progress_callback)(int processed, int total, void* user_data);

struct crispasr_session* crispasr_session_open_with_params(const char* model_path, const char* backend_name, const struct crispasr_open_params_v1* params);
void crispasr_session_set_progress_callback(struct crispasr_session* s, crispasr_progress_callback cb, void* user_data);
int crispasr_session_set_codec_path(struct crispasr_session* s, const char* path);
struct crispasr_session_result* crispasr_session_transcribe(struct crispasr_session* s, const float* pcm, int n_samples);
int crispasr_session_result_n_segments(struct crispasr_session_result* r);
const char* crispasr_session_result_segment_text(struct crispasr_session_result* r, int i);
int crispasr_session_result_n_words(struct crispasr_session_result* r, int i_seg);
const char* crispasr_session_result_word_text(struct crispasr_session_result* r, int i_seg, int i_word);
int64_t crispasr_session_result_word_t0(struct crispasr_session_result* r, int i_seg, int i_word);
int64_t crispasr_session_result_word_t1(struct crispasr_session_result* r, int i_seg, int i_word);
void crispasr_session_result_free(struct crispasr_session_result* r);
void crispasr_session_close(struct crispasr_session* s);

#ifdef __cplusplus
}
#endif

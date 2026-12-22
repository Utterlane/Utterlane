#ifndef UTTERLANE_ENGINE_H
#define UTTERLANE_ENGINE_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

// App-owned C ABI version. The bundled engine and the JNI layer must agree on the major version and runtime minor compatibility; capability bits gate optional surfaces.
#define UTTERLANE_ENGINE_API_VERSION_MAJOR UINT32_C(1)
#define UTTERLANE_ENGINE_API_VERSION_MINOR UINT32_C(2)
#define UTTERLANE_ENGINE_API_VERSION ((UTTERLANE_ENGINE_API_VERSION_MAJOR << 16) | UTTERLANE_ENGINE_API_VERSION_MINOR)

// Capability bits describe the engine surfaces Utterlane requires; future engines must implement every required bit before any model is opened.
#define UTTERLANE_ENGINE_CAPABILITY_PARAKEET (UINT64_C(1) << 0)
#define UTTERLANE_ENGINE_CAPABILITY_SESSION (UINT64_C(1) << 1)
#define UTTERLANE_ENGINE_CAPABILITY_STREAMING_DIARIZATION (UINT64_C(1) << 2)
#define UTTERLANE_ENGINE_REQUIRED_CAPABILITIES (UTTERLANE_ENGINE_CAPABILITY_PARAKEET | UTTERLANE_ENGINE_CAPABILITY_SESSION | UTTERLANE_ENGINE_CAPABILITY_STREAMING_DIARIZATION)

typedef enum utterlane_engine_status {
    UTTERLANE_ENGINE_OK = 0,
    UTTERLANE_ENGINE_ERR_INVALID_ARGUMENT = 1,
    UTTERLANE_ENGINE_ERR_INCOMPATIBLE_API = 2,
    UTTERLANE_ENGINE_ERR_MISSING_CAPABILITY = 3,
    UTTERLANE_ENGINE_ERR_OPEN_FAILED = 4,
    UTTERLANE_ENGINE_ERR_INFERENCE_FAILED = 5,
    UTTERLANE_ENGINE_ERR_INTERNAL = 6
} utterlane_engine_status;

typedef struct utterlane_engine_info {
    uint32_t api_version;
    uint64_t capabilities;
    const char* engine_name;
    const char* engine_version;
} utterlane_engine_info;

// Opaque engine-owned handles. Callers never inspect their layouts and release each non-null handle with the matching close or free function; null close and free calls are safe no-ops.
typedef struct utterlane_parakeet_context utterlane_parakeet_context;
typedef struct utterlane_parakeet_result utterlane_parakeet_result;
typedef struct utterlane_parakeet_stream utterlane_parakeet_stream;
typedef struct utterlane_session utterlane_session;
typedef struct utterlane_session_result utterlane_session_result;
typedef struct utterlane_speaker_stream utterlane_speaker_stream;
typedef struct utterlane_speaker_chunk utterlane_speaker_chunk;

// Progress callbacks are invocation-scoped and run synchronously on the calling transcribe or push thread; they must not re-enter the same handle.
typedef void (*utterlane_session_progress_callback)(int processed, int total, void* user_data);
typedef void (*utterlane_speaker_progress_callback)(void* user_data, int stage);
// Monotonic completed computational units for the long-form local-attention path. Stage is informational only.
typedef void (*utterlane_parakeet_progress_callback)(int64_t completed_units, const char* stage, void* user_data);

// Runtime version, capability and identity queries. Returned strings live for the process lifetime; last_error is thread-local and remains valid until the next engine call on the same thread.
uint32_t utterlane_engine_api_version(void);
uint64_t utterlane_engine_capabilities(void);
const char* utterlane_engine_identity(void);
utterlane_engine_status utterlane_engine_get_info(utterlane_engine_info* out_info);
utterlane_engine_status utterlane_engine_check_compatibility(uint32_t required_api_version, uint64_t required_capabilities, char* error_message, size_t error_message_size);
const char* utterlane_engine_last_error(void);

// Direct Parakeet GGUF session: CPU-only open, token text and centisecond token times. The caller owns the input PCM; the engine owns the result until utterlane_parakeet_result_free.
utterlane_parakeet_context* utterlane_parakeet_open(const char* model_path, int threads);
void utterlane_parakeet_close(utterlane_parakeet_context* context);
utterlane_parakeet_result* utterlane_parakeet_transcribe(utterlane_parakeet_context* context, const float* pcm, int n_samples);
// Whole-recording Parakeet decode with bounded local attention (encoder frames on each side) and one continuous TDT decoder pass. This is the opt-in saved-audio "Precise" path; short live windows keep utterlane_parakeet_transcribe. The attention setting is restored after the call.
utterlane_parakeet_result* utterlane_parakeet_transcribe_local(utterlane_parakeet_context* context, const float* pcm, int n_samples, int att_left, int att_right, utterlane_parakeet_progress_callback progress, void* user_data);
int utterlane_parakeet_result_token_count(const utterlane_parakeet_result* result);
const char* utterlane_parakeet_result_token_text(const utterlane_parakeet_result* result, int index);
int64_t utterlane_parakeet_result_token_t0_cs(const utterlane_parakeet_result* result, int index);
int64_t utterlane_parakeet_result_token_t1_cs(const utterlane_parakeet_result* result, int index);
void utterlane_parakeet_result_free(utterlane_parakeet_result* result);

// Incremental live Parakeet stream: encodes overlapping chunks with bounded attention and continuously decodes the accumulated encoder frames. push returns newly committed UTF-8 words (engine-owned, valid until the next push/finish/close on this stream); non-zero final flushes remaining audio and finishes the stream. stable_samples reports the conservative decoded audio end for recovery checkpoints. The caller must not concurrently use the context while the stream is open.
utterlane_parakeet_stream* utterlane_parakeet_stream_open(utterlane_parakeet_context* context, int att_left, int att_right, int chunk_seconds, int overlap_seconds);
const char* utterlane_parakeet_stream_push(utterlane_parakeet_stream* stream, const float* pcm, int n_samples, int final);
int64_t utterlane_parakeet_stream_stable_samples(const utterlane_parakeet_stream* stream);
void utterlane_parakeet_stream_close(utterlane_parakeet_stream* stream);

// Generic CrispASR session: CPU-only open with an optional explicit backend name and codec companion path set before transcription; segments and words carry centisecond times. The caller owns the input PCM; the engine owns the result until utterlane_session_result_free.
utterlane_session* utterlane_session_open(const char* model_path, const char* backend_name, const char* codec_path, int threads);
void utterlane_session_set_progress_callback(utterlane_session* session, utterlane_session_progress_callback callback, void* user_data);
utterlane_session_result* utterlane_session_transcribe(utterlane_session* session, const float* pcm, int n_samples);
int utterlane_session_result_segment_count(const utterlane_session_result* result);
const char* utterlane_session_result_segment_text(const utterlane_session_result* result, int segment);
int utterlane_session_result_word_count(const utterlane_session_result* result, int segment);
const char* utterlane_session_result_word_text(const utterlane_session_result* result, int segment, int word);
int64_t utterlane_session_result_word_t0_cs(const utterlane_session_result* result, int segment, int word);
int64_t utterlane_session_result_word_t1_cs(const utterlane_session_result* result, int segment, int word);
void utterlane_session_result_free(utterlane_session_result* result);
void utterlane_session_close(utterlane_session* session);

// Streaming Nemotron diarization: open checks the eight-speaker model and configures cache, FIFO and update sizes before starting the stream; push returns owned rows of eight speaker probabilities, and a non-zero final value flushes remaining rows. The caller owns input PCM; the engine owns returned chunks until utterlane_speaker_chunk_free.
utterlane_speaker_stream* utterlane_speaker_stream_open(const char* model_path, int threads, const char* mode, int batch, int cache, int fifo, int update);
void utterlane_speaker_stream_set_progress_callback(utterlane_speaker_stream* stream, utterlane_speaker_progress_callback callback, void* user_data);
utterlane_speaker_chunk* utterlane_speaker_stream_push(utterlane_speaker_stream* stream, const float* pcm, int n_samples, int final);
int utterlane_speaker_chunk_row_count(const utterlane_speaker_chunk* chunk);
const float* utterlane_speaker_chunk_data(const utterlane_speaker_chunk* chunk);
void utterlane_speaker_chunk_free(utterlane_speaker_chunk* chunk);
void utterlane_speaker_stream_close(utterlane_speaker_stream* stream);

#ifdef __cplusplus
}
#endif

#endif

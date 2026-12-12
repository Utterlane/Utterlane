/* Host smoke for the same C99 decoder linked into Android. Inputs are a pinned
 * model, signed little-endian 16 kHz mono PCM, and an expected phrase. */
#include "nd_whistle.h"

#include <ctype.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#ifdef WHISTLE_TEST_ALLOC
static unsigned int allocations_before_failure;

void *whistle_test_malloc(size_t size)
{
    if (allocations_before_failure && --allocations_before_failure == 0)
        return NULL;
    return malloc(size);
}
#endif

static void *read_file(const char *path, size_t *size)
{
    FILE *file = fopen(path, "rb");
    if (!file)
        return NULL;
    if (fseek(file, 0, SEEK_END) != 0) {
        fclose(file);
        return NULL;
    }
    long length = ftell(file);
    if (length <= 0 || fseek(file, 0, SEEK_SET) != 0) {
        fclose(file);
        return NULL;
    }
    void *bytes = malloc((size_t)length);
    if (!bytes || fread(bytes, 1, (size_t)length, file) != (size_t)length) {
        free(bytes);
        bytes = NULL;
    }
    fclose(file);
    *size = (size_t)length;
    return bytes;
}

int main(int argc, char **argv)
{
    if (argc != 4) {
        fprintf(stderr, "usage: whistle_native_smoke model.cact clip.pcm expected-text|--expect-loop\n");
        return 2;
    }
    size_t model_size = 0, pcm_size = 0;
    void *model = read_file(argv[1], &model_size);
    uint8_t *pcm = read_file(argv[2], &pcm_size);
    nd_whistle recognizer = {0};
    float *samples = NULL, *encoded = NULL;
    int status = 1;
    if (!model || model_size != 16919407 || !pcm || pcm_size % 2 || pcm_size > 384000)
        goto cleanup;
    if (nd_whistle_open(&recognizer, model, model_size) != 0)
        goto cleanup;
    uint32_t count = (uint32_t)(pcm_size / 2);
    uint32_t padded = (count + 159) / 160 * 160;
    samples = calloc(padded, sizeof(*samples));
    uint32_t frames = nd_whistle_frames(&recognizer, padded);
    encoded = malloc((size_t)frames * recognizer.d * sizeof(*encoded));
    if (!samples || !encoded)
        goto cleanup;
    for (uint32_t i = 0; i < count; ++i) {
        uint16_t bits = (uint16_t)(pcm[2 * i] | (pcm[2 * i + 1] << 8));
        samples[i] = (int16_t)bits / 32768.0f;
    }
#ifdef WHISTLE_TEST_ALLOC
    allocations_before_failure = 1;
    if (nd_whistle_encode(&recognizer, samples, padded, encoded) >= 0) {
        fprintf(stderr, "encoder accepted a failed allocation\n");
        goto cleanup;
    }
#endif
    if (nd_whistle_encode(&recognizer, samples, padded, encoded) != 0)
        goto cleanup;
    uint32_t ids[320];
#ifdef WHISTLE_TEST_ALLOC
    allocations_before_failure = 3;
    if (nd_whistle_decode(&recognizer, encoded, frames, -1, ids, 320) != -1 ||
        recognizer.cross_k != NULL || recognizer.cross_v != NULL) {
        fprintf(stderr, "failed decoder allocation did not release its partial session\n");
        goto cleanup;
    }
#endif
    int limited = nd_whistle_decode(&recognizer, encoded, frames, -1, ids, 1);
    int tokens = nd_whistle_decode(&recognizer, encoded, frames, -1, ids, 320);
    if (strcmp(argv[3], "--expect-loop") == 0) {
        printf("limit=%d repeated-speech=%d\n", limited, tokens);
        status = limited == -2 && tokens == -3 ? 0 : 1;
        goto cleanup;
    }
    char text[32768];
    char tiny_text[1];
    if (tokens <= 0 || nd_whistle_detok(&recognizer, ids, (uint32_t)tokens, text, sizeof(text)) < 0) {
        fprintf(stderr, "full decode returned %d\n", tokens);
        goto cleanup;
    }
    if (nd_whistle_detok(&recognizer, ids, (uint32_t)tokens, tiny_text, sizeof(tiny_text)) >= 0) {
        fprintf(stderr, "detokenization reported success with a truncated buffer\n");
        goto cleanup;
    }
    printf("limit=%d tokens=%d language=%d text=%s\n", limited, tokens, recognizer.lang, text);
    for (char *p = text; *p; ++p)
        *p = (char)tolower((unsigned char)*p);
    if (limited != -2)
        fprintf(stderr, "a capped decode did not return the context-limit status\n");
    else if (!strstr(text, argv[3]))
        fprintf(stderr, "expected phrase not found: %s\n", argv[3]);
    else
        status = 0;

cleanup:
    nd_whistle_close(&recognizer);
    free(encoded);
    free(samples);
    free(pcm);
    free(model);
    return status;
}

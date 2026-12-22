package io.github.lrq3000.utterlane.asr

import java.io.Closeable

/** Standard windowed dictation, or the opt-in whole-recording local-attention retry. */
enum class RecognitionMode { STANDARD, PRECISE }

/**
 * Experimental native live stream switch, off by default after the search-2026
 * host benchmark showed severe accuracy and inference regressions; see
 * docs/qa/transcription-quality-2026-12-22.md.
 */
const val NATIVE_LIVE_STREAMING_ENABLED = false

/**
 * Streaming input adapter for one Precise attempt. Audio is forwarded in
 * bounded chunks; finish performs the single local-attention decode and returns
 * the complete plain transcript. Speaker labeling stays on the Standard path.
 */
interface PreciseRecognition : Closeable {
    suspend fun accept(samples: ShortArray)
    suspend fun finish(): String
    override fun close() {}
}

/** Text committed by the streaming decoder plus the conservative decoded sample frontier. */
data class StreamUpdate(val text: String, val stableSamples: Long)

/**
 * Live incremental decoder adapter. Each accept returns newly committed words
 * (possibly empty); finish flushes the remaining words. The native stream keeps
 * encoder and decoder state across calls instead of restarting every window.
 */
interface ContinuousRecognition : Closeable {
    suspend fun accept(samples: ShortArray): StreamUpdate
    suspend fun finish(): String
    override fun close() {}
}

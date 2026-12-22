package io.github.lrq3000.utterlane.asr

import java.io.Closeable

/** Standard windowed dictation, or the opt-in whole-recording local-attention retry. */
enum class RecognitionMode { STANDARD, PRECISE }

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

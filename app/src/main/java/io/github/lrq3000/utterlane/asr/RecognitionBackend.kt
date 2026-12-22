package io.github.lrq3000.utterlane.asr

import java.io.Closeable
import io.github.lrq3000.utterlane.settings.RuntimeOptions

data class WindowResult(val tokens: Array<String>, val timestamps: FloatArray, val text: String? = null,
                        val ends: FloatArray = floatArrayOf())

/** One window decode; timestamped overlap models yield candidates for the shared seam join. */
data class WindowDecode(val text: String? = null, val candidates: List<WindowText.Word>? = null)

/** Backends expose the same bounded, timestamped contract to every input path. */
interface RecognitionBackend : Closeable {
    /** Load/warm-up is separate so a published candidate can be aborted during preparation. */
    fun prepare() {}
    fun configure(options: RuntimeOptions) {}
    /** Cumulative completed units per invocation/stage; opaque backends keep the no-op. */
    fun setProgressListener(listener: (Long, String) -> Unit) {}
    fun setActivityListener(listener: (RecognitionActivity) -> Unit) {}
    fun setFailureListener(listener: (String) -> Unit) {}
    fun isAvailable(): Boolean = true
    fun transcribeWindow(samples: ShortArray): WindowResult
    /** Whole-file saved-audio retry; only direct local-attention Parakeet backends implement it. */
    fun transcribePrecise(samples: ShortArray): WindowResult = error("This model does not support Precise transcription")
    fun beginPrecise(): Long = error("This model does not support Precise transcription")
    fun pushPrecise(session: Long, samples: ShortArray): Unit = error("This model does not support Precise transcription")
    fun finishPrecise(session: Long): WindowResult = error("This model does not support Precise transcription")
    fun cancelPrecise(session: Long) {}
    fun openStream(): Long = error("This model does not support native streaming")
    fun pushStream(stream: Long, samples: ShortArray): StreamUpdate = error("This model does not support native streaming")
    fun finishStream(stream: Long): String = error("This model does not support native streaming")
    fun cancelStream(stream: Long) {}
    fun transcribeSpeakers(sessionId: Long, window: AudioWindow, count: Int, options: RuntimeOptions = RuntimeOptions()): List<SpeechSpan> = error("This backend does not support streaming diarization")
    /** Drain existing speaker state only; never recognize or load a model at EOF. */
    fun finishSpeakers(sessionId: Long, options: RuntimeOptions = RuntimeOptions()): List<SpeechSpan> = emptyList()
    fun endSession(sessionId: Long) {}
}

/** Without usable overlap timings, send only this window's owned samples so text cannot repeat at cuts. */
internal fun RecognitionBackend.decodePlainWindow(window: AudioWindow, ownedAudioOnly: Boolean): String {
    val pcm = if (ownedAudioOnly) window.samples.copyOfRange((window.ownedStart - window.startSample).toInt(),
        (window.ownedEnd - window.startSample).toInt()) else window.samples
    val result = transcribeWindow(pcm)
    return result.text ?: WindowText.select(result.tokens, result.timestamps, window)
}

/**
 * Decode once and retain either raw text (disjoint-owned/untimed models) or all
 * timestamped candidate words (overlap models) for the shared seam join.
 */
internal fun RecognitionBackend.decodeWindow(
    window: AudioWindow, ownedAudioOnly: Boolean, options: RuntimeOptions = RuntimeOptions(),
): WindowDecode {
    val pcm = if (ownedAudioOnly) window.samples.copyOfRange((window.ownedStart - window.startSample).toInt(),
        (window.ownedEnd - window.startSample).toInt()) else window.samples
    val result = transcribeWindow(pcm)
    if (!ownedAudioOnly && WindowText.hasTimings(result)) {
        return WindowDecode(candidates = WindowText.candidateWords(
            result.tokens, result.timestamps, window, result.ends, options = options))
    }
    return WindowDecode(text = result.text ?: WindowText.select(result.tokens, result.timestamps, window))
}

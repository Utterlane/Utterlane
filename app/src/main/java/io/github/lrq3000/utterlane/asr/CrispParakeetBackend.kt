package io.github.lrq3000.utterlane.asr

class CrispParakeetBackend(path: String, threads: Int = 4) : RecognitionBackend {
    companion object { init { System.loadLibrary("utterlane_crisp") } }
    private var handle = openNative(path, io.github.lrq3000.utterlane.settings.RuntimeOptions.resolveThreads(threads))
    private var streamHandle = 0L
    private var progress: (Long, String) -> Unit = { _, _ -> }
    init { check(handle != 0L) { "GGUF model initialization failed" } }

    override fun setProgressListener(listener: (Long, String) -> Unit) { progress = listener }
    @androidx.annotation.Keep private fun onNativeProgress(completed: Long, stage: String) { progress(completed, stage) }

    @Synchronized override fun transcribeWindow(samples: ShortArray): WindowResult {
        check(handle != 0L) { "GGUF model was released" }
        require(samples.size in 1..192000)
        val result = decodeNative(handle, FloatArray(samples.size) { samples[it] / 32768f })
        @Suppress("UNCHECKED_CAST")
        return WindowResult(result[0] as Array<String>, result[1] as FloatArray, ends = result[2] as FloatArray)
    }

    @Synchronized override fun transcribePrecise(samples: ShortArray): WindowResult {
        check(handle != 0L) { "GGUF model was released" }
        require(samples.isNotEmpty()) { "Precise transcription requires audio" }
        val result = decodePreciseNative(handle, FloatArray(samples.size) { samples[it] / 32768f }, 256, 256)
        @Suppress("UNCHECKED_CAST")
        val tokens = result[0] as Array<String>
        val timestamps = result[1] as FloatArray
        val ends = result[2] as FloatArray
        // The native result text is the token concatenation with one leading space
        // removed; trimming here keeps word-correction input identical to the
        // standard path, which trims every selected window.
        val text = tokens.joinToString("").trim()
        return WindowResult(tokens, timestamps, text, ends)
    }

    @Synchronized override fun openStream(): Long {
        check(handle != 0L) { "GGUF model was released" }
        check(streamHandle == 0L) { "A native stream is already active" }
        val opened = openStreamNative(handle, 256, 256, 6, 2)
        check(opened != 0L) { "Native streaming initialization failed" }
        streamHandle = opened
        return opened
    }

    @Synchronized override fun pushStream(stream: Long, samples: ShortArray): StreamUpdate {
        check(handle != 0L && streamHandle == stream && stream != 0L) { "Stream is closed" }
        require(samples.isNotEmpty()) { "Streaming audio chunk is empty" }
        val text = pushStreamNative(stream, FloatArray(samples.size) { samples[it] / 32768f }, false)
            ?: error("GGUF streaming transcription failed")
        return StreamUpdate(text, stableStreamNative(stream))
    }

    @Synchronized override fun finishStream(stream: Long): String {
        check(handle != 0L && streamHandle == stream && stream != 0L) { "Stream is closed" }
        try {
            return pushStreamNative(stream, FloatArray(0), true) ?: error("GGUF streaming transcription failed")
        } finally {
            closeStreamNative(stream)
            streamHandle = 0L
        }
    }

    @Synchronized override fun cancelStream(stream: Long) {
        if (stream != 0L && stream == streamHandle) {
            closeStreamNative(stream)
            streamHandle = 0L
        }
    }

    @Synchronized override fun close() {
        if (streamHandle != 0L) { closeStreamNative(streamHandle); streamHandle = 0L }
        if (handle != 0L) { closeNative(handle); handle = 0 }
    }
    private external fun openNative(path: String, threads: Int): Long
    private external fun decodeNative(handle: Long, samples: FloatArray): Array<Any>
    private external fun decodePreciseNative(handle: Long, samples: FloatArray, left: Int, right: Int): Array<Any>
    private external fun openStreamNative(handle: Long, left: Int, right: Int, chunkSeconds: Int, overlapSeconds: Int): Long
    private external fun pushStreamNative(stream: Long, samples: FloatArray, final: Boolean): String?
    private external fun stableStreamNative(stream: Long): Long
    private external fun closeStreamNative(stream: Long)
    private external fun closeNative(handle: Long)
}

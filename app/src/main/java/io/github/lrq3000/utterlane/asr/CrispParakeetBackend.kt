package io.github.lrq3000.utterlane.asr

class CrispParakeetBackend(path: String, threads: Int = 4) : RecognitionBackend {
    companion object { init { System.loadLibrary("utterlane_crisp") } }
    private var handle = openNative(path, io.github.lrq3000.utterlane.settings.RuntimeOptions.resolveThreads(threads))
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

    @Synchronized override fun close() { if (handle != 0L) { closeNative(handle); handle = 0 } }
    private external fun openNative(path: String, threads: Int): Long
    private external fun decodeNative(handle: Long, samples: FloatArray): Array<Any>
    private external fun decodePreciseNative(handle: Long, samples: FloatArray, left: Int, right: Int): Array<Any>
    private external fun closeNative(handle: Long)
}

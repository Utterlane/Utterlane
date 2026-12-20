package io.github.lrq3000.utterlane.asr

/**
 * Generic CrispASR session dispatcher. Built-in Cohere models pass an explicit
 * backend name (`cohere_v2`); user-added models leave it null for GGUF architecture
 * detection. Text-only backends are given disjoint audio spans by the pipeline.
 */
class CrispGenericBackend(path: String, codecPath: String? = null, threads: Int = 4, backend: String? = null) : RecognitionBackend {
    companion object { init { System.loadLibrary("utterlane_crisp") } }
    private var progress: (Long, String) -> Unit = { _, _ -> }
    override fun setProgressListener(listener: (Long, String) -> Unit) { progress = listener }
    @androidx.annotation.Keep private fun onNativeProgress(samples: Long) { progress(samples, "encoded_audio") }
    private var handle = openNative(path, codecPath, io.github.lrq3000.utterlane.settings.RuntimeOptions.resolveThreads(threads),
        backend?.takeIf { it.isNotBlank() }).also { check(it != 0L) }
    @Synchronized override fun transcribeWindow(samples: ShortArray): WindowResult {
        check(handle != 0L)
        val result = decodeNative(handle, FloatArray(samples.size) { samples[it] / 32768f })
        @Suppress("UNCHECKED_CAST")
        return WindowResult(result[0] as Array<String>, result[1] as FloatArray, result[3] as String, result[2] as FloatArray)
    }
    @Synchronized override fun close() { if (handle != 0L) { closeNative(handle); handle = 0 } }
    private external fun openNative(path: String, codecPath: String?, threads: Int, backend: String?): Long
    private external fun decodeNative(handle: Long, samples: FloatArray): Array<Any>
    private external fun closeNative(handle: Long)
}

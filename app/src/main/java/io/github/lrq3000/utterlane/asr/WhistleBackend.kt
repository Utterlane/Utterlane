package io.github.lrq3000.utterlane.asr

import android.util.Log
import kotlin.math.abs

/** Called only by the recognition worker after selecting and verifying the Whistle model. */
internal class WhistleBackend(path: String, private val incompleteMessage: String) : RecognitionBackend {
    private val utf8 = ByteArray(32768)
    private var handle = openNative(path).also { check(it != 0L) }

    override fun prepare() {
        // Exercise both native stages before announcing readiness. The ordinary silence path is still cheap.
        decodeNative(handle, ShortArray(16000), utf8, warmup = true)
    }

    override fun transcribeWindow(samples: ShortArray): WindowResult {
        check(handle != 0L) { "Whistle model is closed" }
        val text = decodeWhistleWindow(samples, incompleteMessage) {
            when (val size = decodeNative(handle, it, utf8, warmup = false)) {
                -2 -> { Log.w("WhistleBackend", "Decode reached its context limit"); null }
                -3 -> { Log.w("WhistleBackend", "Decode stopped on a repeated token sequence"); null }
                else -> utf8.decodeToString(endIndex = size, throwOnInvalidSequence = true)
            }
        }
        return WindowResult(emptyArray(), floatArrayOf(), text)
    }

    override fun close() {
        if (handle == 0L) return
        closeNative(handle)
        handle = 0L
    }

    private external fun openNative(path: String): Long
    private external fun decodeNative(handle: Long, samples: ShortArray, output: ByteArray, warmup: Boolean): Int
    private external fun closeNative(handle: Long)

    companion object {
        init { System.loadLibrary("utterlane_whistle") }
    }
}

/** Null signals a loop or cap stopped decoding before EOS; empty text is a completed window. */
internal fun decodeWhistleWindow(samples: ShortArray, incompleteMessage: String, decode: (ShortArray) -> String?): String {
    decode(samples)?.let { return it }
    val cut = quietWhistleCut(samples) ?: error(incompleteMessage)
    // At most two re-decodes. Nothing from this owned span is visible until both halves complete.
    val left = decode(samples.copyOfRange(0, cut)) ?: error(incompleteMessage)
    val right = decode(samples.copyOfRange(cut, samples.size)) ?: error(incompleteMessage)
    return listOf(left, right).filter { it.isNotBlank() }.joinToString(" ")
}

private fun quietWhistleCut(samples: ShortArray): Int? {
    val minimumHalf = maxOf(16000, samples.size / 4)
    val middle = samples.size / 2
    var quietStart = minimumHalf
    var best: Int? = null
    val end = samples.size - minimumHalf
    for (index in minimumHalf..end) {
        if (index < end && abs(samples[index].toInt()) <= 200) continue
        if (index - quietStart >= 1600) {
            val cut = (quietStart + index) / 2
            if (best == null || abs(middle - cut) < abs(middle - best)) best = cut
        }
        quietStart = index + 1
    }
    return best
}

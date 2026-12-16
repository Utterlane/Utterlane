package io.github.lrq3000.utterlane.asr

import org.junit.Assert.*
import org.junit.Test

class WhistleWindowTest {
    private val speechWithPause = ShortArray(64000) { if (it in 30000 until 34000) 0 else 900 }

    @Test fun incompleteAttemptRetriesAtAQuietCutWithoutDiscardingSamples() {
        val attempts = mutableListOf<ShortArray>()
        val result = decodeWhistleWindow(speechWithPause, "Incomplete") {
            attempts += it
            when (attempts.size) {
                1 -> null
                2 -> "First"
                else -> "last word."
            }
        }
        assertEquals("First last word.", result)
        assertEquals(3, attempts.size)
        assertArrayEquals(speechWithPause, attempts[1] + attempts[2])
        assertEquals(32000, attempts[1].size)
    }

    @Test fun retryCannotPublishTheFirstHalfIfTheSecondHalfFails() {
        var attempts = 0
        val failure = assertThrows(IllegalStateException::class.java) {
            decodeWhistleWindow(speechWithPause, "Incomplete") {
                if (++attempts == 2) "First half" else null
            }
        }
        assertEquals("Incomplete", failure.message)
        assertEquals(3, attempts)
    }

    @Test fun incompleteContinuousSpeechIsNotCutAtAnArbitrarySample() {
        var attempts = 0
        assertThrows(IllegalStateException::class.java) {
            decodeWhistleWindow(ShortArray(64000) { 900 }, "Incomplete") { attempts++; null }
        }
        assertEquals(1, attempts)
    }

    @Test fun completeSilentWindowDoesNotRetry() {
        var attempts = 0
        assertEquals("", decodeWhistleWindow(ShortArray(33), "Incomplete") { attempts++; "" })
        assertEquals(1, attempts)
    }
}

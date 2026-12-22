package io.github.lrq3000.utterlane.asr

import io.github.lrq3000.utterlane.settings.RuntimeOptions
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioSegmenterPauseTest {
    private suspend fun windows(
        audio: ShortArray,
        options: RuntimeOptions,
        block: Int = audio.size,
    ): List<AudioWindow> {
        val out = mutableListOf<AudioWindow>()
        val segmenter = AudioSegmenter(sampleRate = 100, options = options) { out += it }
        for (start in audio.indices step block) {
            segmenter.accept(audio.copyOfRange(start, minOf(start + block, audio.size)))
        }
        segmenter.finish()
        return out
    }

    @Test fun quietCutIsCenteredInThePause() = runBlocking {
        val options = RuntimeOptions(
            asrWindowSeconds = 5.0,
            asrMinSeconds = 2.0,
            asrLeftContextSeconds = 0.5,
            asrRightContextSeconds = 0.5,
            silenceDurationMs = 600,
            silenceAmplitude = 200,
        )
        val audio = ShortArray(500) { if (it in 300..450) 0 else 1000 }
        val first = windows(audio, options).first()
        // Quiet begins at sample 300 and reaches 600 ms at sample 360. The
        // centered cut is half a pause earlier: 360 - 30 = 330.
        assertEquals(330L, first.ownedEnd)
        assertEquals(380, first.samples.size)
        assertEquals(0L, first.ownedStart)
    }

    @Test fun centeredCutFallsBackWhenTheMidpointWouldViolateTheMinimum() = runBlocking {
        val options = RuntimeOptions(
            asrWindowSeconds = 5.0,
            asrMinSeconds = 2.0,
            asrLeftContextSeconds = 0.0,
            asrRightContextSeconds = 0.0,
            silenceDurationMs = 600,
            silenceAmplitude = 200,
        )
        // Quiet starts at 150 and reaches 600 ms at 210, while the minimum is
        // 200. The centered candidate 180 is too short, so the end of the quiet
        // run is used rather than violating the minimum owned window.
        val audio = ShortArray(300) { if (it >= 150) 0 else 1000 }
        val first = windows(audio, options).first()
        assertEquals(210L, first.ownedEnd)
    }

    @Test fun adaptiveFloorCutsInBackgroundNoiseAboveTheAbsoluteThreshold() = runBlocking {
        val options = RuntimeOptions(
            asrWindowSeconds = 10.0,
            asrMinSeconds = 2.0,
            asrLeftContextSeconds = 0.5,
            asrRightContextSeconds = 0.5,
            silenceDurationMs = 600,
            silenceAmplitude = 200,
        )
        // Background noise (350) is above the absolute 200 threshold, while
        // speech (3000) establishes a clear dynamic range. About 60 samples of
        // background after speech at sample 400 qualify; the first block of
        // background becomes visible in the floor at sample 401.
        val audio = ShortArray(800) { index ->
            when {
                index < 100 -> 350
                index < 400 -> 3000
                else -> 350
            }.toShort()
        }
        val first = windows(audio, options).first()
        assertTrue("Expected an adaptive quiet cut, got ${first.ownedEnd}", first.ownedEnd < 500L)
        assertEquals(431L, first.ownedEnd)
    }

    @Test fun constantLoudSpeechIsNeverMistakenForBackgroundNoise() = runBlocking {
        val options = RuntimeOptions(
            asrWindowSeconds = 5.0,
            asrMinSeconds = 2.0,
            asrLeftContextSeconds = 0.5,
            asrRightContextSeconds = 0.5,
            silenceDurationMs = 600,
            silenceAmplitude = 200,
        )
        val windows = windows(ShortArray(800) { 1000 }, options)
        assertEquals(500L, windows.first().ownedEnd)
    }

    @Test fun centeredAdaptiveCutsAreIndependentOfInputPartitioning() = runBlocking {
        val options = RuntimeOptions(
            asrWindowSeconds = 3.0,
            asrMinSeconds = 1.0,
            asrLeftContextSeconds = 0.3,
            asrRightContextSeconds = 0.4,
            silenceDurationMs = 300,
            silenceAmplitude = 200,
        )
        val audio = ShortArray(1400) { index ->
            when {
                index in 500..620 || index in 900..1050 -> 350
                else -> 2500
            }.toShort()
        }
        val baseline = windows(audio, options)
        for (block in listOf(1, 13, 97, audio.size)) {
            val actual = windows(audio, options, block)
            assertEquals(baseline.size, actual.size)
            baseline.zip(actual).forEach { (expected, got) ->
                assertEquals(expected.startSample, got.startSample)
                assertEquals(expected.ownedStart, got.ownedStart)
                assertEquals(expected.ownedEnd, got.ownedEnd)
                assertEquals(expected.isFinal, got.isFinal)
                assertArrayEquals(expected.samples, got.samples)
            }
        }
    }
}

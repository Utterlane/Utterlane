package io.github.lrq3000.utterlane.asr

import io.github.lrq3000.utterlane.settings.RuntimeOptions
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Compact end-to-end regression checks for the core transcription and speaker
 * labeling behavior. These tests use deterministic PCM and fake decoders so
 * they remain fast and model-free in local builds and GitHub Actions.
 */
@RunWith(RobolectricTestRunner::class)
class CoreTranscriptionRegressionTest {
    @get:Rule val directory = TemporaryFolder()

    @Test fun standardPauseAndSeamPipelineKeepsReferenceWordsAndBoundedWork() = runBlocking {
        val store = TranscriptStore(directory.newFile())
        val decodedWindows = mutableListOf<AudioWindow>()
        val published = mutableListOf<String>()
        val options = RuntimeOptions(
            asrWindowSeconds = 3.0,
            asrMinSeconds = 0.5,
            asrLeftContextSeconds = 0.1,
            asrRightContextSeconds = 0.1,
            silenceDurationMs = 100,
            silenceAmplitude = 200,
        )
        // One quiet pause after 0.75 s makes the centered adaptive cut land at
        // 0.8 s (sample 12800). The pause ends at sample 15000, too soon for a
        // second minimum-length window before the speech continues to 3 s EOF.
        val audio = ShortArray(48000) { index -> if (index in 12000 until 15000) 0 else 1000 }
        val session = TranscriptionSession(
            store = store,
            corrections = StreamingCorrections(emptyList()),
            onSegment = { published += it },
            decode = { error("Structured window decoding must be used") },
            decodeWindow = { window ->
                decodedWindows += window
                val tokens: Array<String>
                val times: FloatArray
                when (window.ownedStart) {
                    0L -> {
                        // "Currently" is just outside the first owned range:
                        // both windows drop it on timestamp ownership alone.
                        tokens = arrayOf(" alpha", " Currently")
                        times = floatArrayOf(0.10f, 13000f / 16000f)
                    }
                    12800L -> {
                        // In the overlapping context "Currently" now lands
                        // before the shared seam, so the reconciler restores it.
                        tokens = arrayOf(" Currently", " omega")
                        times = floatArrayOf(
                            (12600f - window.startSample) / 16000f,
                            (30000f - window.startSample) / 16000f,
                        )
                    }
                    else -> error("Unexpected window start ${window.ownedStart}")
                }
                WindowDecode(candidates = WindowText.candidateWords(tokens, times, window))
            },
            options = options,
        )
        try {
            session.accept(audio)
            session.finish()
            assertEquals("alpha Currently omega", store.file.readText().trim())
            assertEquals(listOf("alpha", "Currently omega"), published)
            assertEquals(2, decodedWindows.size)
            assertEquals(listOf(0L to 12800L, 12800L to 48000L),
                decodedWindows.map { it.ownedStart to it.ownedEnd })
            assertEquals(0L, decodedWindows.first().ownedStart)
            assertEquals(48000L, decodedWindows.last().ownedEnd)
            val decodedSamples = decodedWindows.sumOf { it.samples.size.toLong() }
            assertTrue("Window context duplicated too much audio: $decodedSamples",
                decodedSamples <= audio.size.toLong() * 5 / 4)
        } finally {
            session.close()
            store.dispose()
        }
    }

    @Test fun streamingProgressNeverReportsMoreAudioThanAccepted() = runBlocking {
        val store = TranscriptStore(directory.newFile())
        val processed = mutableListOf<Long>()
        val fake = object : ContinuousRecognition {
            override suspend fun accept(samples: ShortArray) = StreamUpdate("alpha", Long.MAX_VALUE)
            override suspend fun finish(): String = "omega"
            override fun close() {}
        }
        val session = TranscriptionSession(
            store = store,
            corrections = StreamingCorrections(emptyList()),
            onSegment = {},
            decode = { error("Standard segmenter must not run in streaming mode") },
            onProcessed = { samples, _ -> processed += samples },
            streaming = fake,
        )
        try {
            session.accept(ShortArray(1600))
            assertTrue("Native stable frontier exceeded accepted audio: $processed",
                processed.all { it <= 1600L })
            session.finish()
            assertEquals(1600L, processed.last())
            assertEquals("alpha omega", store.file.readText())
        } finally {
            session.close()
            store.dispose()
        }
    }

    @Test fun adaptivePauseWindowsKeepDiarizedSeamTextAndFeedEverySampleOnce() = runBlocking {
        val options = RuntimeOptions(
            asrWindowSeconds = 3.0,
            asrMinSeconds = 0.5,
            asrLeftContextSeconds = 0.1,
            asrRightContextSeconds = 0.1,
            silenceDurationMs = 100,
            silenceAmplitude = 200,
        )
        val audio = ShortArray(48000) { index -> if (index in 12000 until 15000) 0 else 1000 }
        val windows = mutableListOf<AudioWindow>()
        val segmenter = AudioSegmenter(flushPendingOnFinish = true, options = options) { windows += it }
        segmenter.accept(audio)
        segmenter.finish()
        assertEquals(listOf(0L to 12800L, 12800L to 48000L),
            windows.map { it.ownedStart to it.ownedEnd })

        var fed = 0
        var pushes = 0
        val stream = object : SpeakerProbabilityStream {
            override fun push(samples: ShortArray, final: Boolean): FloatArray {
                pushes++
                val startFrame = fed / 160
                fed += samples.size
                val endFrame = fed / 160
                return FloatArray((endFrame - startFrame) * 8) { index ->
                    val frame = startFrame + index / 8
                    val speaker = if (frame < 150) 0 else 1
                    if (index % 8 == speaker) 0.95f else 0.01f
                }
            }
            override fun close() {}
        }
        var calls = 0
        val asr = object : RecognitionBackend {
            override fun transcribeWindow(samples: ShortArray): WindowResult {
                val index = calls++
                return when (index) {
                    0 -> WindowResult(arrayOf(" alpha", " Currently"),
                        floatArrayOf(0.10f, 13000f / 16000f))
                    1 -> WindowResult(arrayOf(" Currently", " omega"),
                        floatArrayOf((12600f - 11200f) / 16000f, (30000f - 11200f) / 16000f))
                    else -> error("Unexpected extra recognition window")
                }
            }
            override fun close() {}
        }
        val output = mutableListOf<SpeechSpan>()
        DiarizedWindowProcessor(asr, stream, 0, options = options).use { processor ->
            for (window in windows) output += processor.process(window)
            output += processor.finish()
        }
        assertEquals("alpha Currently omega", output.joinToString(" ") { it.text.trim() })
        assertTrue(output.none { it.speaker == SpeechSpan.UNLABELED })
        assertEquals(0, output.first { it.text.contains("alpha") }.speaker)
        assertEquals(0, output.first { it.text.contains("Currently") }.speaker)
        assertEquals(1, output.first { it.text.contains("omega") }.speaker)
        assertEquals(audio.size, fed)
        assertEquals(2, pushes)
        assertEquals(2, calls)
    }

    @Test fun malformedSpeakerProbabilitiesPreserveEveryWordAndBypassOptionalLabels() {
        for (payload in listOf(floatArrayOf(0.5f, 0.5f), FloatArray(8) { Float.NaN })) {
            var pushes = 0
            var failures = 0
            val stream = object : SpeakerProbabilityStream {
                override fun push(samples: ShortArray, final: Boolean): FloatArray {
                    pushes++
                    return payload
                }
                override fun close() {}
            }
            val asr = object : RecognitionBackend {
                var calls = 0
                override fun transcribeWindow(samples: ShortArray): WindowResult {
                    val word = if (calls++ == 0) " first" else " second"
                    return WindowResult(arrayOf(word), floatArrayOf(0.4f))
                }
                override fun close() {}
            }
            val spans = mutableListOf<SpeechSpan>()
            DiarizedWindowProcessor(asr, stream, 0, onSpeakerFailure = { failures++ }).use { processor ->
                spans += processor.process(AudioWindow(ShortArray(16000), 0, 0, 16000))
                spans += processor.process(AudioWindow(ShortArray(16000), 16000, 16000, 32000, true))
            }
            assertEquals(listOf(SpeechSpan("first", SpeechSpan.UNLABELED),
                SpeechSpan("second", SpeechSpan.UNLABELED)), spans)
            assertEquals(1, pushes)
            assertEquals(1, failures)
            assertEquals(2, asr.calls)
        }
    }
}

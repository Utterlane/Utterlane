package io.github.lrq3000.utterlane.asr

import io.github.lrq3000.utterlane.settings.RuntimeOptions
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TranscriptionSessionSeamTest {
    @get:Rule val directory = TemporaryFolder()

    @Test fun plainSessionReconcilesAWordAtTheWindowCut() = runBlocking {
        val store = TranscriptStore(directory.newFile())
        val options = RuntimeOptions(
            asrWindowSeconds = 1.0,
            asrMinSeconds = 1.0,
            asrLeftContextSeconds = 0.0,
            asrRightContextSeconds = 0.0,
            silenceDurationMs = 600,
            silenceAmplitude = 200,
        )
        val session = TranscriptionSession(
            store = store,
            corrections = StreamingCorrections(emptyList()),
            onSegment = {},
            decode = { error("Structured window decoder must be used") },
            decodeWindow = { window ->
                when (window.ownedStart) {
                    0L -> WindowDecode(candidates = WindowText.candidateWords(
                        arrayOf(" ex", "tent"), floatArrayOf(0.96f, 1.04f), window,
                    ))
                    16000L -> WindowDecode(candidates = WindowText.candidateWords(
                        arrayOf(" extent"), floatArrayOf(0.04f), window,
                    ))
                    else -> WindowDecode(text = "")
                }
            },
            options = options,
        )
        try {
            session.accept(ShortArray(40000) { 1000 })
            session.finish()
            assertEquals("extent", store.file.readText().trim())
        } finally {
            session.close()
            store.dispose()
        }
    }

    @Test fun plainSessionKeepsTheLegacyDecoderContract() = runBlocking {
        val store = TranscriptStore(directory.newFile())
        val session = TranscriptionSession(
            store = store,
            corrections = StreamingCorrections(emptyList()),
            onSegment = {},
            decode = { "hello world" },
        )
        try {
            session.accept(ShortArray(16000) { 1000 })
            session.finish()
            assertEquals("hello world", store.file.readText().trim())
        } finally {
            session.close()
            store.dispose()
        }
    }
}

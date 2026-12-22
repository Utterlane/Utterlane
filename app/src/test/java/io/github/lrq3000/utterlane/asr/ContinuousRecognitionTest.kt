package io.github.lrq3000.utterlane.asr

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ContinuousRecognitionTest {
    @get:Rule val directory = TemporaryFolder()

    private class FakeContinuous(private val updates: List<StreamUpdate>, private val tail: String) : ContinuousRecognition {
        var index = 0
        var closes = 0
        var finishes = 0
        override suspend fun accept(samples: ShortArray): StreamUpdate = updates[index++]
        override suspend fun finish(): String { finishes++; return tail }
        override fun close() { closes++ }
    }

    @Test fun streamSessionEmitsUpdatesAndReportsOnlyCommittedFrontier() = runBlocking {
        val store = TranscriptStore(directory.newFile())
        val fake = FakeContinuous(listOf(StreamUpdate("", 8000), StreamUpdate("one", 16000)), "two")
        val processed = mutableListOf<Long>()
        val published = mutableListOf<String>()
        val session = TranscriptionSession(
            store = store,
            corrections = StreamingCorrections(emptyList()),
            onSegment = { published += it },
            decode = { error("Standard segmenter must not run in streaming mode") },
            onProcessed = { samples, _ -> processed += samples },
            streaming = fake,
        )
        try {
            session.accept(ShortArray(16000))
            assertEquals("", store.file.readText())
            assertEquals(listOf(8000L), processed)
            session.accept(ShortArray(8000))
            assertEquals("one", store.file.readText())
            assertEquals(listOf(8000L, 16000L), processed)
            session.finish()
            assertEquals("one two", store.file.readText())
            assertEquals(listOf("one", "two"), published)
            assertEquals(listOf(8000L, 16000L, 24000L), processed)
            assertEquals(1, fake.finishes)
            assertTrue(session.finished)
            assertFalse(session.hasSpeakerLabels)
            session.close()
            assertEquals(1, fake.closes)
        } finally {
            session.close()
            store.dispose()
        }
    }

    @Test fun failedStreamFinishClosesDelegateWithoutMarkingFinished() = runBlocking {
        val store = TranscriptStore(directory.newFile())
        val fake = object : ContinuousRecognition {
            var closes = 0
            override suspend fun accept(samples: ShortArray): StreamUpdate = StreamUpdate("kept", 16000)
            override suspend fun finish(): String = error("stream finalization failed")
            override fun close() { closes++ }
        }
        val session = TranscriptionSession(
            store = store,
            corrections = StreamingCorrections(emptyList()),
            onSegment = {},
            decode = { error("Standard segmenter must not run in streaming mode") },
            streaming = fake,
        )
        try {
            session.accept(ShortArray(16000))
            val failure = runCatching { session.finish() }.exceptionOrNull()
            assertEquals("stream finalization failed", failure?.message)
            assertFalse(session.finished)
            assertEquals("kept", store.file.readText())
            assertEquals(1, fake.closes)
        } finally {
            session.close()
            store.dispose()
        }
    }

    @Test fun closingStreamingSessionCancelsDelegateOnceAndRejectsFurtherAudio() = runBlocking {
        val store = TranscriptStore(directory.newFile())
        val fake = FakeContinuous(emptyList(), "")
        val session = TranscriptionSession(
            store = store,
            corrections = StreamingCorrections(emptyList()),
            onSegment = {},
            decode = { error("Standard segmenter must not run in streaming mode") },
            streaming = fake,
        )
        try {
            session.close()
            session.close()
            assertEquals(1, fake.closes)
            val failure = runCatching { session.accept(ShortArray(1600)) }.exceptionOrNull()
            assertEquals("Transcription session is closed", failure?.message)
            assertEquals("", store.file.readText())
        } finally {
            store.dispose()
        }
    }
}

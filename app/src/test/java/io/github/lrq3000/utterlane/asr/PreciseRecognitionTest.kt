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
class PreciseRecognitionTest {
    @get:Rule val directory = TemporaryFolder()

    private class FakePrecise(private val output: String) : PreciseRecognition {
        val chunks = mutableListOf<Int>()
        var finishes = 0
        var closes = 0
        override suspend fun accept(samples: ShortArray) { chunks += samples.size }
        override suspend fun finish(): String { finishes++; return output }
        override fun close() { closes++ }
    }

    @Test fun preciseSessionStreamsChunksAndAppliesCorrectionsOnce() = runBlocking {
        val store = TranscriptStore(directory.newFile())
        val precise = FakePrecise("visit New York tomorrow")
        val processed = mutableListOf<Long>()
        val published = mutableListOf<String>()
        val session = TranscriptionSession(
            store = store,
            corrections = StreamingCorrections(listOf(DictionaryManager.ReplacementRule("New York", "NYC"))),
            onSegment = { published += it },
            decode = { error("Standard window decode must not run in precise mode") },
            onProcessed = { samples, _ -> processed += samples },
            precise = precise,
        )
        try {
            session.accept(ShortArray(16000))
            session.accept(ShortArray(8000))
            session.finish()
            assertEquals(listOf(16000, 8000), precise.chunks)
            assertEquals(1, precise.finishes)
            assertEquals(listOf(16000L, 24000L), processed)
            assertEquals("visit NYC tomorrow", store.file.readText())
            // The correction stage holds the trailing word until EOF, as on the standard path.
            assertEquals(listOf("visit NYC", "tomorrow"), published)
            assertTrue(session.finished)
            session.close()
            assertEquals(1, precise.closes)
        } finally {
            session.close()
            store.dispose()
        }
    }

    @Test fun preciseSessionFailureKeepsPartialProvenanceAndClosesDelegate() = runBlocking {
        val store = TranscriptStore(directory.newFile())
        val precise = object : PreciseRecognition {
            var closeCalls = 0
            override suspend fun accept(samples: ShortArray) {}
            override suspend fun finish(): String = error("precise decode failed")
            override fun close() { closeCalls++ }
        }
        val session = TranscriptionSession(
            store = store,
            corrections = StreamingCorrections(emptyList()),
            onSegment = {},
            decode = { error("Standard window decode must not run in precise mode") },
            precise = precise,
        )
        try {
            session.accept(ShortArray(16000))
            val failure = runCatching { session.finish() }.exceptionOrNull()
            assertEquals("precise decode failed", failure?.message)
            assertFalse(session.finished)
            assertEquals(1, precise.closeCalls)
            assertEquals(0, store.segments)
        } finally {
            session.close()
            store.dispose()
        }
    }
}

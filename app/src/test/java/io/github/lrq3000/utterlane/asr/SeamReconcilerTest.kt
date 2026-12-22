package io.github.lrq3000.utterlane.asr

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Regression cases for one shared join across adjacent overlapping windows.
 * The first window owns 0..2 s and the second owns 2..4 s at 100 Hz; each
 * window also carries one second of contextual audio, exactly like the real
 * segmenter. Timestamps in these fixtures are in centiseconds.
 */
class SeamReconcilerTest {
    private data class PairWindow(val tokens: Array<String>, val times: FloatArray)

    private fun words(window: AudioWindow, tokens: Array<String>, times: FloatArray): List<WindowText.Word> =
        WindowText.candidateWords(tokens, times, window, sampleRate = 100)

    private fun runPair(
        left: List<Pair<String, Float>>,
        right: List<Pair<String, Float>>,
        reconciler: SeamReconciler = SeamReconciler(sampleRate = 100),
    ): String {
        val leftWindow = AudioWindow(ShortArray(300), 0, 0, 200)
        val rightWindow = AudioWindow(ShortArray(400), 100, 200, 400)
        val leftWords = words(leftWindow, left.map { it.first }.toTypedArray(), left.map { it.second }.toFloatArray())
        val rightWords = words(rightWindow, right.map { it.first }.toTypedArray(), right.map { it.second }.toFloatArray())
        val first = reconciler.accept(leftWindow, leftWords).joinToString("") { it.text }.trim()
        val second = reconciler.accept(rightWindow, rightWords).joinToString("") { it.text }.trim()
        return listOf(first, second).filter { it.isNotEmpty() }.joinToString(" ")
    }

    @Test fun doubleKeptMultiPieceWordKeepsOneCopy() {
        assertEquals("extent", runPair(listOf(" ex" to 1.96f, "tent" to 2.04f), listOf(" extent" to 1.04f)))
    }

    @Test fun doubleDroppedWordIsRestoredFromTheLaterWindow() {
        assertEquals("Currently", runPair(listOf(" Currently" to 2.01f), listOf(" Currently" to 0.96f)))
    }

    @Test fun oneCopyAlreadyKeptIsNotDuplicated() {
        assertEquals("once", runPair(listOf(" once" to 1.96f), listOf(" once" to 0.96f)))
    }

    @Test fun spokenRepeatPresentInBothWindowsIsKept() {
        assertEquals("that that", runPair(
            listOf(" that" to 1.89f, " that" to 2.10f),
            listOf(" that" to 0.89f, " that" to 1.10f),
        ))
    }

    @Test fun differingWordsAtTheSeamAreBothKept() {
        assertEquals("a cat", runPair(listOf(" a" to 1.96f), listOf(" cat" to 1.04f)))
    }

    @Test fun farRepetitionIsNotMistakenForASeamDuplicate() {
        assertEquals("very very", runPair(listOf(" very" to 1.72f), listOf(" very" to 1.25f)))
    }

    @Test fun exactCutBelongsToTheLaterWindowOnce() {
        assertEquals("here", runPair(listOf(" here" to 2.00f), listOf(" here" to 1.00f)))
    }

    @Test fun singleOccurrenceAmbiguityRemainsTheDocumentedLimit() {
        // Each decoder only saw one of two genuinely spoken words. The input
        // cannot distinguish that from one word duplicated across the seam.
        assertEquals("very", runPair(listOf(" very" to 1.88f), listOf(" very" to 1.12f)))
    }

    @Test fun punctuationAndCaseDoNotHideTheSameWord() {
        assertEquals("Café,", runPair(listOf(" Café," to 1.96f), listOf(" café," to 1.04f)))
    }

    @Test fun unicodeLettersParticipateInMatching() {
        assertEquals("Привет", runPair(listOf(" Привет" to 1.96f), listOf(" привет" to 1.04f)))
    }

    @Test fun nonContiguousWindowsDoNotReconcile() {
        val reconciler = SeamReconciler(sampleRate = 100)
        val leftWindow = AudioWindow(ShortArray(300), 0, 0, 200)
        val rightWindow = AudioWindow(ShortArray(400), 100, 220, 420)
        val left = words(leftWindow, arrayOf(" extent"), floatArrayOf(1.96f))
        val right = words(rightWindow, arrayOf(" extent"), floatArrayOf(1.24f))
        assertEquals("extent", reconciler.accept(leftWindow, left).joinToString("") { it.text }.trim())
        assertEquals("extent", reconciler.accept(rightWindow, right).joinToString("") { it.text }.trim())
    }

    @Test fun singleWindowKeepsExactTimestampOwnership() {
        val reconciler = SeamReconciler(sampleRate = 100)
        val window = AudioWindow(ShortArray(320), 0, 0, 100)
        val candidates = words(window, arrayOf(" a", " context", " b"), floatArrayOf(0.1f, 0.9f, 1.2f))
        assertEquals(
            WindowText.ownedWords(arrayOf(" a", " context", " b"), floatArrayOf(0.1f, 0.9f, 1.2f), window, sampleRate = 100),
            reconciler.accept(window, candidates),
        )
    }
}

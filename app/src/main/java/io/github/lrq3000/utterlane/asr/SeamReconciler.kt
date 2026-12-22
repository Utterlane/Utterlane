package io.github.lrq3000.utterlane.asr

import java.util.Locale
import kotlin.math.abs

/**
 * Reconciles word ownership across two adjacent overlapping window decodes.
 *
 * Each window still decodes its own audio, but a word near the cut can receive
 * timestamps on opposite sides of the cut in the two decodes. Independent
 * timestamp thresholds then keep both copies (a duplicate) or discard both (a
 * dropped word). This reconciler compares the complete candidate word lists of
 * the previous and current windows and flips only the later window's decision
 * when the two local hypotheses place the same word on opposite sides of the
 * seam while the baseline decision is identical for both copies. Keeping the
 * decision in the later window means already-published live text never needs to
 * be retracted, and no extra inference or delayed delivery is required.
 *
 * The match is case-folded and punctuation-insensitive, keeps the order of
 * repeated occurrences so genuinely spoken repetitions survive, and does not
 * reconcile windows whose owned ranges are not contiguous.
 */
class SeamReconciler(
    sampleRate: Int = 16000,
    toleranceMs: Int = 320,
    uniqueWindowMs: Int = 1000,
) {
    init {
        require(sampleRate > 0)
        require(toleranceMs >= 0)
        require(uniqueWindowMs >= 0)
    }

    private val tolerance = (sampleRate.toLong() * toleranceMs / 1000).coerceAtLeast(0)
    private val uniqueWindow = (sampleRate.toLong() * uniqueWindowMs / 1000).coerceAtLeast(0)

    private data class Entry(val word: WindowText.Word, val identity: String, val kept: Boolean)

    private var previous: List<Entry> = emptyList()
    private var seam: Long = 0

    /** Forget the previous window, for example when starting a new recording or after a gap. */
    fun reset() {
        previous = emptyList()
        seam = 0
    }

    /**
     * Return the words owned by [window] after reconciling its seam with the
     * previous window. Candidate words must be in monotonic time order and
     * include the contextual words outside this window's owned range.
     */
    fun accept(window: AudioWindow, candidates: List<WindowText.Word>): List<WindowText.Word> {
        val identities = List(candidates.size) { identity(candidates[it].text) }
        val kept = BooleanArray(candidates.size) { index ->
            val start = candidates[index].start
            start >= window.ownedStart && start < window.ownedEnd
        }
        if (previous.isNotEmpty() && seam == window.ownedStart) {
            reconcile(candidates, identities, kept)
        }
        previous = candidates.indices.map { index -> Entry(candidates[index], identities[index], kept[index]) }
        seam = window.ownedEnd
        return candidates.filterIndexed { index, _ -> kept[index] }
    }

    private fun reconcile(candidates: List<WindowText.Word>, identities: List<String>, kept: BooleanArray) {
        for (index in candidates.indices) {
            val current = candidates[index]
            val id = identities[index]
            if (id.isEmpty() || abs(current.start - seam) > tolerance) continue
            val currentOccurrences = candidates.indices.filter { other ->
                identities[other] == id && abs(candidates[other].start - current.start) <= uniqueWindow
            }
            val previousOccurrences = previous.filter { entry ->
                entry.identity == id && abs(entry.word.start - current.start) <= uniqueWindow
            }
            // Different occurrence counts mean one window heard a repetition the
            // other did not. Refrain from guessing which copy is real.
            if (currentOccurrences.size != previousOccurrences.size) continue
            val rank = currentOccurrences.indexOf(index)
            val left = previousOccurrences.getOrNull(rank) ?: continue
            if (abs(left.word.start - current.start) > tolerance) continue
            // Ownership only conflicts when the two estimates straddle the cut.
            if ((left.word.start < seam) == (current.start < seam)) continue
            // Opposite timestamps with different baseline decisions already keep
            // exactly one copy; only identical decisions duplicate or drop it.
            if (left.kept != kept[index]) continue
            kept[index] = !kept[index]
        }
    }

    private fun identity(text: String): String =
        buildString(text.length) {
            for (character in text) if (character.isLetterOrDigit()) append(character)
        }.lowercase(Locale.ROOT)
}

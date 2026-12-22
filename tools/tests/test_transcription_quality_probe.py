"""Fast regression checks for the transcription-quality benchmark and probe.

These tests do not load a model or device. They guard the Python mirror used
for quality measurements, the 20/30-second diagnostic stream plan, and the
scoring contract that turns raw transcripts into comparable evidence.
"""
from __future__ import annotations

import importlib.util
import pathlib
import sys
import time
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[2]
BENCHMARK = ROOT / "benchmarks" / "transcription_quality" / "benchmark_search_2026.py"


def load_benchmark():
    spec = importlib.util.spec_from_file_location("utterlane_transcription_quality_benchmark", BENCHMARK)
    module = importlib.util.module_from_spec(spec)
    assert spec.loader is not None
    sys.modules[spec.name] = module
    spec.loader.exec_module(module)
    return module


class BenchmarkMirrorContractTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.benchmark = load_benchmark()

    def pair(self, left_tokens, left_times, right_tokens, right_times):
        left = self.benchmark.Window(0, 0, 32000, False, 48000)
        right = self.benchmark.Window(16000, 32000, 64000, False, 80000)
        reconciler = self.benchmark.SeamReconciler()
        left_words = reconciler.accept(left, self.benchmark.candidate_words(
            {"tokens": left_tokens, "timestamps": left_times, "ends": []}, left))
        right_words = reconciler.accept(right, self.benchmark.candidate_words(
            {"tokens": right_tokens, "timestamps": right_times, "ends": []}, right))
        return [self.benchmark.join_words(words) for words in (left_words, right_words)]

    def joined(self, left_tokens, left_times, right_tokens, right_times):
        return " ".join(text for text in self.pair(
            left_tokens, left_times, right_tokens, right_times) if text)

    def test_python_seam_mirror_reconciles_duplicate_and_dropped_boundary_words(self):
        self.assertEqual("extent", self.joined(
            [" ex", "tent"], [1.96, 2.04], [" extent"], [1.04]))
        self.assertEqual("Currently", self.joined(
            [" Currently"], [2.01], [" Currently"], [0.96]))
        self.assertEqual("once", self.joined(
            [" once"], [1.96], [" once"], [0.96]))
        self.assertEqual("here", self.joined(
            [" here"], [2.00], [" here"], [1.00]))

    def test_python_seam_mirror_preserves_real_repetitions_and_normalizes_identity(self):
        self.assertEqual("that that", self.joined(
            [" that", " that"], [1.89, 2.10], [" that", " that"], [0.89, 1.10]))
        self.assertEqual("Caf\u00e9,", self.joined(
            [" Caf\u00e9,"], [1.96], [" caf\u00e9,"], [1.04]))
        self.assertEqual("\u03b1\u03b2\u03b3", self.joined(
            [" \u03b1\u03b2\u03b3"], [1.96], [" \u03b1\u03b2\u03b3"], [1.04]))

    def test_python_seam_mirror_never_reconciles_a_gap_between_windows(self):
        left = self.benchmark.Window(0, 0, 32000, False, 48000)
        right = self.benchmark.Window(16000, 35200, 64000, False, 80000)
        reconciler = self.benchmark.SeamReconciler()
        left_text = self.benchmark.join_words(reconciler.accept(left, self.benchmark.candidate_words(
            {"tokens": [" extent"], "timestamps": [1.96], "ends": []}, left)))
        right_text = self.benchmark.join_words(reconciler.accept(right, self.benchmark.candidate_words(
            {"tokens": [" extent"], "timestamps": [1.24], "ends": []}, right)))
        self.assertEqual(("extent", "extent"), (left_text, right_text))

    def test_python_adaptive_segmenter_matches_kotlin_pause_cuts_and_is_partition_independent(self):
        def segment(audio, **overrides):
            options = dict(adaptive=True, sample_rate=100, max_seconds=5.0, min_seconds=2.0,
                           left_seconds=0.5, right_seconds=0.5, silence_ms=600, silence_amplitude=200)
            options.update(overrides)
            return self.benchmark.AudioSegmenter(**options).run(audio)

        quiet = [0 if 300 <= index <= 450 else 1000 for index in range(500)]
        adaptive = [350 if index < 100 else (3000 if index < 400 else 350) for index in range(800)]
        loud = [1000 for _ in range(800)]
        self.assertEqual(330, segment(quiet)[0].owned_end)
        self.assertEqual(431, segment(adaptive, max_seconds=10.0)[0].owned_end)
        self.assertEqual(500, segment(loud)[0].owned_end)
        baseline = segment(adaptive, max_seconds=10.0)
        for step in (1, 13, 97, len(adaptive)):
            chunked = self.benchmark.AudioSegmenter(
                adaptive=True, sample_rate=100, max_seconds=10.0, min_seconds=2.0,
                left_seconds=0.5, right_seconds=0.5, silence_ms=600, silence_amplitude=200)
            for start in range(0, len(adaptive), step):
                chunked.accept(adaptive[start:start + step])
            chunked.finish()
            self.assertEqual(baseline, chunked.windows)
        owned = 0
        for window in baseline:
            self.assertEqual(owned, window.owned_start)
            self.assertLess(window.owned_start, window.owned_end)
            self.assertLessEqual(window.owned_end - window.owned_start, 1000)
            self.assertLessEqual(window.audio_end - window.start, 1100)
            owned = window.owned_end
        self.assertEqual(800, owned)

    def test_benchmark_score_separates_substitutions_deletions_insertions_and_repeats(self):
        cases = (
            ("alpha wrong gamma delta", (1, 0, 0), 25.0),
            ("alpha beta delta", (0, 1, 0), 25.0),
            ("alpha beta extra gamma delta", (0, 0, 1), 25.0),
        )
        for hypothesis, counts, wer in cases:
            with self.subTest(hypothesis=hypothesis):
                result = self.benchmark.score("alpha beta gamma delta", hypothesis)
                self.assertEqual(counts, (result["substitutions"], result["deletions"], result["insertions"]))
                self.assertEqual(wer, result["wer_percent"])
        boundary = self.benchmark.score("Alpha beta. gamma delta", "Alpha beta. Gamma alpha alpha")
        self.assertEqual(["alpha"], boundary["adjacent_repeats"])
        self.assertEqual([], boundary["lowercase_after_stop"])
        lower = self.benchmark.score("Alpha beta. Gamma", "Alpha beta. gamma")
        self.assertEqual(["gamma"], lower["lowercase_after_stop"])

    def test_elapsed_seconds_keeps_wall_and_cpu_values_with_plain_float_fallback(self):
        elapsed = self.benchmark.ElapsedSeconds(2.5, 1.25)
        self.assertEqual(2.5, float(elapsed))
        self.assertEqual(2.5, elapsed.wall_s)
        self.assertEqual(1.25, elapsed.cpu_s)
        self.assertEqual(0.5, self.benchmark._cpu_seconds(0.5))

    def test_transcribe_windows_accumulates_process_cpu_time_separately_from_wall(self):
        benchmark = self.benchmark

        class FakeWindowEngine:
            def transcribe(self, _pcm, _start, _end):
                return {"tokens": [], "timestamps": [], "ends": []}, benchmark.ElapsedSeconds(0.4, 0.15)

        window = benchmark.Window(0, 0, 16000, True, 16000)
        _, elapsed, calls = benchmark.transcribe_windows(FakeWindowEngine(), [0] * 16000, [window])
        self.assertEqual(1, calls)
        self.assertAlmostEqual(0.4, float(elapsed))
        self.assertAlmostEqual(0.15, elapsed.cpu_s)

    def test_timed_call_excludes_sleep_from_process_cpu_time(self):
        value, elapsed = self.benchmark.timed_call(lambda: time.sleep(0.03) or "result")
        self.assertEqual("result", value)
        self.assertGreaterEqual(float(elapsed), 0.02)
        self.assertLess(elapsed.cpu_s, float(elapsed) / 2)


class StreamProbePlanTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.benchmark = load_benchmark()

    def test_diagnostic_probe_names_the_20_and_30_second_two_second_overlap_variants(self):
        self.assertEqual({"stream_probe20": (20, 2), "stream_probe30": (30, 2)},
                         self.benchmark.PROBE_VARIANTS)

    def test_probe_windows_cover_audio_once_with_exactly_two_seconds_of_overlap(self):
        for chunk, expected_encoded, expected_owned, ratio in (
            (20, [(0, 20), (18, 38), (36, 56), (54, 65)],
             [(0, 20), (20, 38), (38, 56), (56, 65)], 71 / 65),
            (30, [(0, 30), (28, 58), (56, 65)],
             [(0, 30), (30, 58), (58, 65)], 69 / 65),
        ):
            with self.subTest(chunk=chunk):
                sample_rate = self.benchmark.SAMPLE_RATE
                windows = self.benchmark.stream_probe_windows(65 * sample_rate, chunk, 2)
                encoded = [(window.encode_start // sample_rate, window.encode_end // sample_rate)
                           for window in windows]
                owned = [(window.owned_start // sample_rate, window.owned_end // sample_rate)
                         for window in windows]
                self.assertEqual(expected_encoded, encoded)
                self.assertEqual(expected_owned, owned)
                for previous, current in zip(windows, windows[1:]):
                    self.assertEqual(2 * sample_rate, previous.encode_end - current.encode_start)
                    self.assertEqual(previous.owned_end, current.owned_start)
                self.assertAlmostEqual(ratio, sum(window.encode_end - window.encode_start for window in windows) / (65 * sample_rate))

    def test_probe_windows_handle_exact_and_short_tails_without_tiny_duplicate_windows(self):
        rate = self.benchmark.SAMPLE_RATE
        cases = (
            (19, 20, 2, [(0, 19)]),
            (20, 20, 2, [(0, 20)]),
            (21, 20, 2, [(0, 20), (18, 21)]),
            (38, 20, 2, [(0, 20), (18, 38)]),
            (39, 20, 2, [(0, 20), (18, 38), (36, 39)]),
        )
        for total, chunk, overlap, expected in cases:
            with self.subTest(total=total):
                windows = self.benchmark.stream_probe_windows(total * rate, chunk, overlap)
                self.assertEqual(expected, [(window.encode_start // rate, window.encode_end // rate)
                                            for window in windows])
                self.assertEqual(0, windows[0].owned_start)
                self.assertEqual(total * rate, windows[-1].owned_end)
                for previous, current in zip(windows, windows[1:]):
                    self.assertEqual(previous.owned_end, current.owned_start)
                    self.assertEqual(overlap * rate, previous.encode_end - current.encode_start)

    def test_probe_rejects_invalid_windows(self):
        rate = self.benchmark.SAMPLE_RATE
        for chunk, overlap in ((1, 0), (31, 2), (20, -1), (20, 20), (20, 21)):
            with self.subTest(chunk=chunk, overlap=overlap), self.assertRaises(ValueError):
                self.benchmark.stream_probe_windows(60 * rate, chunk, overlap)
        with self.assertRaises(ValueError):
            self.benchmark.stream_probe_windows(0, 20, 2)


if __name__ == "__main__":
    unittest.main()

#!/usr/bin/env python3
"""Compare Utterlane transcription-quality fixes on the search-2026 post.

The script drives the pinned CrispASR host DLL directly so a single model load
can serve every window. It mirrors the Kotlin segmenter, word ownership and
seam reconciler (covered by the JVM unit tests) and scores each transcript
against benchmarks/port19_blog/posts/search-2026/transcript.txt.

Typical use on the maintainer host:
    python benchmarks/transcription_quality/benchmark_search_2026.py \
        --model qa-artifacts/parakeet-ultra-q8_0.gguf \
        --dll C:/UtterlaneScratch/engine-pin-c6f65f1/engine-bundle/crispasr.dll \
        --ffmpeg "C:/Users/33632/AppData/Local/hermes/tools/ffmpeg-9.0.1-win32-x64/bin/ffmpeg.exe" \
        --output-dir qa-artifacts/transcription-quality/search-2026
"""
from __future__ import annotations

import argparse
import array
import collections
import ctypes
import dataclasses
import hashlib
import json
import math
import os
import re
import shutil
import struct
import subprocess
import sys
import time
import unicodedata
import wave
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
AUDIO = ROOT / "benchmarks/port19_blog/posts/search-2026/audio.mp3"
REFERENCE = ROOT / "benchmarks/port19_blog/posts/search-2026/transcript.txt"
MODEL_SHA256 = "ebf1186c3dc7e77f71877a5380a73e39d5c0aaf5cb55e65e56b077b1b2aacef1"
SAMPLE_RATE = 16000
SAMPLE_RATE_HZ = SAMPLE_RATE
TOKEN_RE = re.compile(r"[a-z0-9]+(?:'[a-z0-9]+)?")


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        while True:
            chunk = handle.read(1024 * 1024)
            if not chunk:
                break
            digest.update(chunk)
    return digest.hexdigest()


class ElapsedSeconds(float):
    """Wall-clock duration that also carries measured process CPU time.

    The float value remains wall-clock seconds so existing callers and JSON
    output stay compatible. ``cpu_s`` holds user plus system CPU time consumed
    by this process across all threads during the same call. Shared-host load
    from other applications, agents or virtual-machine guests can inflate the
    wall value without changing ``cpu_s``, so speed comparisons use ``cpu_s``
    and keep wall seconds as a separate latency observation.
    """

    def __new__(cls, wall_s: float, cpu_s: float | None = None):
        instance = super().__new__(cls, wall_s)
        instance.wall_s = float(wall_s)
        instance.cpu_s = float(wall_s if cpu_s is None else cpu_s)
        return instance


def _cpu_seconds(elapsed: float) -> float:
    """Return process CPU seconds, tolerating plain-float synthetic test doubles."""
    return float(getattr(elapsed, "cpu_s", elapsed))


def timed_call(call):
    """Run a native operation and measure wall-clock and process CPU time together."""
    cpu_started = time.process_time()
    wall_started = time.perf_counter()
    result = call()
    wall_s = time.perf_counter() - wall_started
    cpu_s = time.process_time() - cpu_started
    return result, ElapsedSeconds(wall_s, cpu_s)


def decode_pcm(audio: Path, ffmpeg: str) -> tuple[array.array, dict]:
    command = [ffmpeg, "-hide_banner", "-loglevel", "error", "-i", str(audio),
               "-ar", str(SAMPLE_RATE), "-ac", "1", "-f", "s16le", "-acodec", "pcm_s16le", "-"]
    result = subprocess.run(command, check=True, capture_output=True)
    raw = result.stdout
    if len(raw) % 2:
        raise RuntimeError("ffmpeg returned an odd byte count")
    samples = array.array("h")
    samples.frombytes(raw)
    if sys.byteorder != "little":
        samples.byteswap()
    version = subprocess.run([ffmpeg, "-version"], check=True, capture_output=True, text=True).stdout.splitlines()[0]
    return samples, {"ffmpeg": ffmpeg, "ffmpeg_version": version, "pcm_bytes": len(raw),
                     "pcm_sha256": hashlib.sha256(raw).hexdigest(), "samples": len(samples),
                     "seconds": len(samples) / SAMPLE_RATE}


@dataclasses.dataclass
class Window:
    start: int
    owned_start: int
    owned_end: int
    final: bool
    audio_end: int


@dataclasses.dataclass(frozen=True)
class StreamProbeWindow:
    """One encoded audio window planned by the native overlapping stream.

    ``encode_start..encode_end`` is the audio passed to ``parakeet_encode``.
    ``owned_start..owned_end`` is the range whose encoder frames are kept
    after the overlap skip; adjacent windows therefore share exactly
    ``overlap_seconds`` of encoded audio without duplicating owned frames.
    """
    encode_start: int
    encode_end: int
    owned_start: int
    owned_end: int


# Diagnostic probe variants requested for the fix-4 investigation. Long
# context (20 or 30 seconds) avoids the documented short-chunk collapse of the
# multilingual Parakeet v3 encoder while the two-second overlap supplies seam
# context for the continuous decoder.
PROBE_VARIANTS = {"stream_probe20": (20, 2), "stream_probe30": (30, 2)}


def stream_probe_windows(total_samples: int, chunk_seconds: int, overlap_seconds: int,
                         sample_rate: int = SAMPLE_RATE) -> list[StreamProbeWindow]:
    """Mirror the native stream's chunk scheduling without loading a model.

    The real engine encodes a full chunk whenever its retained buffer reaches
    ``chunk_seconds`` and then discards ``overlap_seconds`` from the buffer
    start. A final partial chunk is encoded only when it contains audio beyond
    the previous encoded end, so an exact end inside the overlap does not
    create a tiny duplicate window.
    """
    if not 20 <= chunk_seconds <= 30:
        raise ValueError("Diagnostic probe chunks must be between 20 and 30 seconds")
    if overlap_seconds < 0 or overlap_seconds >= chunk_seconds:
        raise ValueError("Diagnostic probe overlap must be non-negative and shorter than the chunk")
    if total_samples <= 0 or sample_rate <= 0:
        raise ValueError("Audio sample count and sample rate must be positive")
    chunk_samples = chunk_seconds * sample_rate
    shift_samples = (chunk_seconds - overlap_seconds) * sample_rate
    windows: list[StreamProbeWindow] = []
    buffer_start = 0
    encoded_end = 0
    while total_samples - buffer_start >= chunk_samples:
        encode_end = buffer_start + chunk_samples
        owned_start = windows[-1].owned_end if windows else 0
        windows.append(StreamProbeWindow(buffer_start, encode_end, owned_start, encode_end))
        encoded_end = encode_end
        buffer_start += shift_samples
    if total_samples > encoded_end:
        owned_start = windows[-1].owned_end if windows else 0
        windows.append(StreamProbeWindow(buffer_start, total_samples, owned_start, total_samples))
    return windows


class AudioSegmenter:
    """Python mirror of io.github.lrq3000.utterlane.asr.AudioSegmenter."""

    def __init__(self, *, adaptive: bool, sample_rate=SAMPLE_RATE, max_seconds=10.0,
                 min_seconds=3.0, left_seconds=1.0, right_seconds=1.0,
                 silence_ms=600, silence_amplitude=200):
        self.sample_rate = sample_rate
        self.maximum = int(max_seconds * sample_rate)
        self.minimum = int(min_seconds * sample_rate)
        self.left = int(left_seconds * sample_rate)
        self.right = int(right_seconds * sample_rate)
        self.silence = max(1, int(silence_ms * sample_rate / 1000))
        self.amplitude = silence_amplitude
        self.adaptive = adaptive
        self.buffer: list[int] = []
        self.size = 0
        self.start = 0
        self.owned_start = 0
        self.boundary: int | None = None
        self.quiet_samples = 0
        self.finished = False
        self.windows: list[Window] = []
        self.adaptive_blocks: collections.deque[int] = collections.deque(maxlen=50)
        self.block_samples = max(1, sample_rate // 50)
        self.block_peak = 0
        self.block_filled = 0
        self.quiet_threshold = self.amplitude

    def accept(self, samples) -> None:
        if self.finished:
            raise RuntimeError("segmenter already finished")
        for sample in samples:
            self.buffer.append(sample)
            self.size += 1
            if self.adaptive:
                self.observe_level(sample)
            end = self.start + self.size
            self.consider_boundary(sample, end)
            while self.boundary is not None and end >= self.boundary + self.right:
                self.emit(self.boundary)

    def finish(self) -> None:
        if self.finished:
            return
        while self.boundary is not None:
            end = self.boundary
            self.emit(end, final=False)
        if self.start + self.size > self.owned_start:
            self.emit(self.start + self.size, final=True)
        self.finished = True

    def observe_level(self, sample: int) -> None:
        magnitude = abs(int(sample))
        if magnitude > self.block_peak:
            self.block_peak = magnitude
        self.block_filled += 1
        if self.block_filled < self.block_samples:
            return
        self.adaptive_blocks.append(self.block_peak)
        self.block_peak = 0
        self.block_filled = 0
        low = min(self.adaptive_blocks)
        high = max(self.adaptive_blocks)
        self.quiet_threshold = max(self.amplitude, low * 2) if low > 0 and high >= low * 2 else self.amplitude

    def consider_boundary(self, sample: int, end: int) -> None:
        if self.boundary is not None:
            return
        if abs(int(sample)) < self.quiet_threshold:
            self.quiet_samples = min(self.silence, self.quiet_samples + 1)
        else:
            self.quiet_samples = 0
        length = end - self.owned_start
        if self.adaptive:
            if length >= self.maximum:
                self.boundary = end
            elif length >= self.minimum and self.quiet_samples >= self.silence:
                centered = max(end - self.silence // 2, self.owned_start + 1)
                self.boundary = centered if centered - self.owned_start >= self.minimum else end
        else:
            if length >= self.maximum or (length >= self.minimum and self.quiet_samples >= self.silence):
                self.boundary = end

    def emit(self, end: int, final: bool = False) -> None:
        audio_end = min(self.start + self.size, end + self.right)
        self.windows.append(Window(self.start, self.owned_start, end, final, audio_end))
        keep_start = max(self.start, end - self.left)
        drop = keep_start - self.start
        if drop:
            del self.buffer[:drop]
            self.size -= drop
        self.start = keep_start
        self.owned_start = end
        self.boundary = None
        self.quiet_samples = 0
        if not final:
            index = self.owned_start - self.start
            while index < self.size:
                self.consider_boundary(self.buffer[index], self.start + index + 1)
                if self.boundary is not None:
                    break
                index += 1

    def run(self, samples) -> list[Window]:
        self.accept(samples)
        self.finish()
        return self.windows


class FacadeEngine:
    """Drive the app-owned utterlane_engine facade from a host build of the same adapter."""

    def __init__(self, dll_path: Path, model: Path, threads: int):
        os.add_dll_directory(str(dll_path.parent))
        self.lib = ctypes.CDLL(str(dll_path))
        lib = self.lib
        lib.utterlane_parakeet_open.argtypes = [ctypes.c_char_p, ctypes.c_int]
        lib.utterlane_parakeet_open.restype = ctypes.c_void_p
        lib.utterlane_parakeet_close.argtypes = [ctypes.c_void_p]
        lib.utterlane_parakeet_transcribe.argtypes = [ctypes.c_void_p, ctypes.POINTER(ctypes.c_float), ctypes.c_int]
        lib.utterlane_parakeet_transcribe.restype = ctypes.c_void_p
        lib.utterlane_parakeet_transcribe_local.argtypes = [
            ctypes.c_void_p, ctypes.POINTER(ctypes.c_float), ctypes.c_int, ctypes.c_int, ctypes.c_int,
            ctypes.c_void_p, ctypes.c_void_p]
        lib.utterlane_parakeet_transcribe_local.restype = ctypes.c_void_p
        lib.utterlane_parakeet_result_token_count.argtypes = [ctypes.c_void_p]
        lib.utterlane_parakeet_result_token_count.restype = ctypes.c_int
        lib.utterlane_parakeet_result_token_text.argtypes = [ctypes.c_void_p, ctypes.c_int]
        lib.utterlane_parakeet_result_token_text.restype = ctypes.c_char_p
        lib.utterlane_parakeet_result_token_t0_cs.argtypes = [ctypes.c_void_p, ctypes.c_int]
        lib.utterlane_parakeet_result_token_t0_cs.restype = ctypes.c_int64
        lib.utterlane_parakeet_result_token_t1_cs.argtypes = [ctypes.c_void_p, ctypes.c_int]
        lib.utterlane_parakeet_result_token_t1_cs.restype = ctypes.c_int64
        lib.utterlane_parakeet_result_free.argtypes = [ctypes.c_void_p]
        lib.utterlane_parakeet_stream_open.argtypes = [ctypes.c_void_p, ctypes.c_int, ctypes.c_int, ctypes.c_int, ctypes.c_int]
        lib.utterlane_parakeet_stream_open.restype = ctypes.c_void_p
        lib.utterlane_parakeet_stream_push.argtypes = [ctypes.c_void_p, ctypes.POINTER(ctypes.c_float), ctypes.c_int, ctypes.c_int]
        lib.utterlane_parakeet_stream_push.restype = ctypes.c_char_p
        lib.utterlane_parakeet_stream_stable_samples.argtypes = [ctypes.c_void_p]
        lib.utterlane_parakeet_stream_stable_samples.restype = ctypes.c_int64
        lib.utterlane_parakeet_stream_close.argtypes = [ctypes.c_void_p]
        lib.utterlane_engine_last_error.restype = ctypes.c_char_p
        self.context, elapsed = timed_call(lambda: lib.utterlane_parakeet_open(str(model).encode(), threads))
        self.load_s = float(elapsed)
        self.load_cpu_s = _cpu_seconds(elapsed)
        if not self.context:
            error = lib.utterlane_engine_last_error()
            raise RuntimeError(error.decode("utf-8", "replace") if error else "facade model initialization failed")
        self.model = model

    def last_error(self) -> str:
        error = self.lib.utterlane_engine_last_error()
        return error.decode("utf-8", "replace") if error else "native failure"

    def _collect_result(self, result) -> dict:
        try:
            count = self.lib.utterlane_parakeet_result_token_count(result)
            if count < 0:
                raise RuntimeError("invalid facade token count")
            tokens, timestamps, ends = [], [], []
            for index in range(count):
                piece = self.lib.utterlane_parakeet_result_token_text(result, index)
                tokens.append(piece.decode("utf-8", "replace") if piece else "")
                timestamps.append(struct.unpack("f", struct.pack("f", self.lib.utterlane_parakeet_result_token_t0_cs(result, index) / 100.0))[0])
                ends.append(struct.unpack("f", struct.pack("f", self.lib.utterlane_parakeet_result_token_t1_cs(result, index) / 100.0))[0])
            return {"tokens": tokens, "timestamps": timestamps, "ends": ends}
        finally:
            self.lib.utterlane_parakeet_result_free(result)

    def transcribe(self, pcm, start: int, end: int, offset_cs: int = 0):
        if offset_cs != 0:
            raise RuntimeError("facade transcribe does not expose a custom time offset")
        values = (ctypes.c_float * (end - start))(*(pcm[i] / 32768.0 for i in range(start, end)))
        result, elapsed = timed_call(
            lambda: self.lib.utterlane_parakeet_transcribe(self.context, values, end - start))
        if not result:
            raise RuntimeError(self.last_error())
        return self._collect_result(result), elapsed

    def transcribe_precise(self, pcm, att_left: int, att_right: int):
        values = (ctypes.c_float * len(pcm))(*(sample / 32768.0 for sample in pcm))
        result, elapsed = timed_call(
            lambda: self.lib.utterlane_parakeet_transcribe_local(
                self.context, values, len(pcm), att_left, att_right, None, None))
        if not result:
            raise RuntimeError(self.last_error())
        return self._collect_result(result), elapsed

    def transcribe_stream(self, pcm, push_samples: int = 16000, chunk_seconds: int = 6,
                          overlap_seconds: int = 2):
        stream = self.lib.utterlane_parakeet_stream_open(
            self.context, 256, 256, chunk_seconds, overlap_seconds)
        if not stream:
            raise RuntimeError(self.last_error())
        pieces = []
        stable = 0
        pushes = 0
        push_wall_s = 0.0
        push_cpu_s = 0.0
        first_text_s = None
        first_text_cpu_s = None
        first_text_sample = None
        first_text_stable = None
        started = time.perf_counter()
        try:
            for offset in range(0, len(pcm), push_samples):
                end = min(offset + push_samples, len(pcm))
                values = (ctypes.c_float * (end - offset))(*(pcm[i] / 32768.0 for i in range(offset, end)))
                text, elapsed = timed_call(
                    lambda: self.lib.utterlane_parakeet_stream_push(stream, values, end - offset, 0))
                push_wall_s += float(elapsed)
                push_cpu_s += _cpu_seconds(elapsed)
                pushes += 1
                if text is None:
                    raise RuntimeError(self.last_error())
                value = text.decode("utf-8", "replace")
                stable = self.lib.utterlane_parakeet_stream_stable_samples(stream)
                if value:
                    pieces.append(value)
                    if first_text_s is None:
                        first_text_s = time.perf_counter() - started
                        first_text_cpu_s = push_cpu_s
                        first_text_sample = end
                        first_text_stable = int(stable)
            tail, elapsed = timed_call(
                lambda: self.lib.utterlane_parakeet_stream_push(stream, None, 0, 1))
            push_wall_s += float(elapsed)
            push_cpu_s += _cpu_seconds(elapsed)
            if tail is None:
                raise RuntimeError(self.last_error())
            value = tail.decode("utf-8", "replace")
            if value:
                pieces.append(value)
            stable = self.lib.utterlane_parakeet_stream_stable_samples(stream)
        finally:
            self.lib.utterlane_parakeet_stream_close(stream)
        transcript = " ".join(piece.strip() for piece in pieces if piece.strip())
        elapsed = ElapsedSeconds(push_wall_s, push_cpu_s)
        return ({"transcript": transcript, "pushes": pushes, "push_samples": push_samples,
                 "chunk_seconds": chunk_seconds, "overlap_seconds": overlap_seconds,
                 "stable_samples": int(stable), "first_text_s": first_text_s,
                 "first_text_cpu_s": first_text_cpu_s,
                 "first_text_sample": first_text_sample, "first_text_stable_samples": first_text_stable,
                 "push_wall_s": push_wall_s, "push_cpu_s": push_cpu_s}, elapsed)

    def close(self) -> None:
        if self.context:
            self.lib.utterlane_parakeet_close(self.context)
            self.context = None


class Engine:
    def __init__(self, dll_path: Path, model: Path, threads: int, local_attention: tuple[int, int] | None = None):
        os.add_dll_directory(str(dll_path.parent))
        self.lib = ctypes.CDLL(str(dll_path))
        lib = self.lib
        lib.crispasr_parakeet_init.argtypes = [ctypes.c_char_p, ctypes.c_int, ctypes.c_int]
        lib.crispasr_parakeet_init.restype = ctypes.c_void_p
        lib.crispasr_parakeet_transcribe.argtypes = [ctypes.c_void_p, ctypes.POINTER(ctypes.c_float), ctypes.c_int, ctypes.c_int64]
        lib.crispasr_parakeet_transcribe.restype = ctypes.c_void_p
        lib.crispasr_parakeet_result_n_tokens.argtypes = [ctypes.c_void_p]
        lib.crispasr_parakeet_result_n_tokens.restype = ctypes.c_int
        lib.crispasr_parakeet_result_token_text.argtypes = [ctypes.c_void_p, ctypes.c_int]
        lib.crispasr_parakeet_result_token_text.restype = ctypes.c_char_p
        lib.crispasr_parakeet_result_token_t0.argtypes = [ctypes.c_void_p, ctypes.c_int]
        lib.crispasr_parakeet_result_token_t0.restype = ctypes.c_int64
        lib.crispasr_parakeet_result_token_t1.argtypes = [ctypes.c_void_p, ctypes.c_int]
        lib.crispasr_parakeet_result_token_t1.restype = ctypes.c_int64
        lib.crispasr_parakeet_result_free.argtypes = [ctypes.c_void_p]
        lib.crispasr_parakeet_free.argtypes = [ctypes.c_void_p]
        if local_attention is None:
            os.environ.pop("CRISPASR_PARAKEET_ATT_CONTEXT", None)
        else:
            os.environ["CRISPASR_PARAKEET_ATT_CONTEXT"] = f"{local_attention[0]},{local_attention[1]}"
        self.context, elapsed = timed_call(
            lambda: lib.crispasr_parakeet_init(str(model).encode(), threads, 1))
        self.load_s = float(elapsed)
        self.load_cpu_s = _cpu_seconds(elapsed)
        os.environ.pop("CRISPASR_PARAKEET_ATT_CONTEXT", None)
        if not self.context:
            raise RuntimeError("parakeet model initialization failed")

    def transcribe(self, pcm, start: int, end: int, offset_cs: int = 0):
        n = end - start
        values = (ctypes.c_float * n)(*(pcm[i] / 32768.0 for i in range(start, end)))
        result, elapsed = timed_call(
            lambda: self.lib.crispasr_parakeet_transcribe(self.context, values, n, offset_cs))
        if not result:
            raise RuntimeError("parakeet transcription failed")
        count = self.lib.crispasr_parakeet_result_n_tokens(result)
        tokens = []
        timestamps = []
        ends = []
        for index in range(count):
            piece = self.lib.crispasr_parakeet_result_token_text(result, index)
            tokens.append(piece.decode("utf-8", "replace") if piece else "")
            timestamps.append(struct.unpack("f", struct.pack("f", self.lib.crispasr_parakeet_result_token_t0(result, index) / 100.0))[0])
            ends.append(struct.unpack("f", struct.pack("f", self.lib.crispasr_parakeet_result_token_t1(result, index) / 100.0))[0])
        self.lib.crispasr_parakeet_result_free(result)
        return {"tokens": tokens, "timestamps": timestamps, "ends": ends}, elapsed

    def close(self) -> None:
        if self.context:
            self.lib.crispasr_parakeet_free(self.context)
            self.context = None


@dataclasses.dataclass
class Word:
    text: str
    start: int
    end: int


def candidate_words(result: dict, window: Window, word_fallback_ms: int = 400) -> list[Word]:
    tokens = result["tokens"]
    timestamps = result["timestamps"]
    ends = result["ends"]
    if len(tokens) != len(timestamps):
        raise RuntimeError("token/timestamp count mismatch")
    if not tokens:
        return []
    for index, t in enumerate(timestamps):
        if not math.isfinite(t) or t < 0 or (index and timestamps[index - 1] > t):
            return []
    words: list[Word] = []
    word = []
    position = 0
    word_end = 0

    def flush():
        nonlocal word, word_end
        if word:
            words.append(Word("".join(word), position, word_end))
        word = []
        word_end = 0

    for index, token in enumerate(tokens):
        lexical = any(ch.isalnum() for ch in token)
        if token and token[0].isspace() and word:
            flush()
        if not word:
            position = window.start + int(struct.unpack("f", struct.pack("f", timestamps[index] * SAMPLE_RATE))[0])
        if lexical:
            end_cs = ends[index] if index < len(ends) else None
            if end_cs is not None and math.isfinite(end_cs) and end_cs > timestamps[index]:
                word_end = window.start + int(struct.unpack("f", struct.pack("f", end_cs * SAMPLE_RATE))[0])
            else:
                word_end = 0
        word.append(token)
    flush()
    audio_end = window.start + (window.audio_end - window.start)
    output = []
    for index, item in enumerate(words):
        next_start = words[index + 1].start if index + 1 < len(words) else audio_end
        inferred = min(next_start, item.start + SAMPLE_RATE * word_fallback_ms // 1000)
        end = item.end if item.end > item.start else inferred
        end = max(item.start, min(audio_end, end))
        output.append(Word(item.text, item.start, end))
    return output


def owned_baseline(window: Window, candidates: list[Word]) -> list[tuple[Word, bool]]:
    return [(word, word.start >= window.owned_start and word.start < window.owned_end) for word in candidates]


def seam_identity(text: str) -> str:
    return "".join(ch for ch in text if ch.isalnum()).lower()


class SeamReconciler:
    """Mirror of io.github.lrq3000.utterlane.asr.SeamReconciler."""

    def __init__(self, tolerance_ms=320, unique_window_ms=1000):
        self.tolerance = SAMPLE_RATE * tolerance_ms // 1000
        self.unique_window = SAMPLE_RATE * unique_window_ms // 1000
        self.previous: list[tuple[Word, str, bool]] = []
        self.seam = 0

    def accept(self, window: Window, candidates: list[Word]) -> list[Word]:
        identities = [seam_identity(word.text) for word in candidates]
        kept = [window.owned_start <= word.start < window.owned_end for word in candidates]
        if self.previous and self.seam == window.owned_start:
            for index, current in enumerate(candidates):
                identity = identities[index]
                if not identity or abs(current.start - self.seam) > self.tolerance:
                    continue
                current_occurrences = [i for i, candidate in enumerate(candidates)
                                       if identities[i] == identity and abs(candidate.start - current.start) <= self.unique_window]
                previous_occurrences = [entry for entry in self.previous
                                        if entry[1] == identity and abs(entry[0].start - current.start) <= self.unique_window]
                if len(current_occurrences) != len(previous_occurrences):
                    continue
                try:
                    rank = current_occurrences.index(index)
                except ValueError:
                    continue
                left, _, left_kept = previous_occurrences[rank]
                if abs(left.start - current.start) > self.tolerance:
                    continue
                if (left.start < self.seam) == (current.start < self.seam):
                    continue
                if left_kept != kept[index]:
                    continue
                kept[index] = not kept[index]
        self.previous = [(candidates[i], identities[i], kept[i]) for i in range(len(candidates))]
        self.seam = window.owned_end
        return [word for word, selected in zip(candidates, kept) if selected]


def join_words(words: list[Word]) -> str:
    return "".join(word.text for word in words).strip()


def schedule(pcm, adaptive: bool) -> list[Window]:
    return AudioSegmenter(adaptive=adaptive).run(pcm)


def transcribe_windows(engine: Engine, pcm, windows: list[Window], cache: dict | None = None):
    results = []
    new_wall_s = 0.0
    new_cpu_s = 0.0
    new_calls = 0
    for index, window in enumerate(windows):
        key = (window.start, window.audio_end, window.owned_start, window.owned_end)
        if cache is not None and key in cache:
            results.append(cache[key])
            continue
        result, elapsed = engine.transcribe(pcm, window.start, window.audio_end)
        results.append(result)
        if cache is not None:
            cache[key] = result
        new_wall_s += float(elapsed)
        new_cpu_s += _cpu_seconds(elapsed)
        new_calls += 1
    return results, ElapsedSeconds(new_wall_s, new_cpu_s), new_calls


def assemble_baseline(windows: list[Window], results: list[dict]) -> str:
    pieces = []
    for window, result in zip(windows, results):
        words = [word for word, kept in owned_baseline(window, candidate_words(result, window)) if kept]
        text = join_words(words)
        if text:
            pieces.append(text)
    return " ".join(pieces)


def assemble_seam(windows: list[Window], results: list[dict]) -> str:
    reconciler = SeamReconciler()
    pieces = []
    for window, result in zip(windows, results):
        selected = reconciler.accept(window, candidate_words(result, window))
        text = join_words(selected)
        if text:
            pieces.append(text)
    return " ".join(pieces)


def normalize_tokens(text: str) -> list[str]:
    text = unicodedata.normalize("NFKC", text).lower().replace("\u2019", "'").replace("\u2018", "'")
    text = re.sub(r"[-\u2010-\u2015_]", " ", text)
    return TOKEN_RE.findall(text)


def align(reference: list[str], hypothesis: list[str]):
    n, m = len(reference), len(hypothesis)
    width = m + 1
    previous = list(range(width))
    trace = [bytearray([2]) * width]
    for i in range(1, n + 1):
        row = [i] + [0] * m
        direction = bytearray(width)
        direction[0] = 1
        r = reference[i - 1]
        for j in range(1, m + 1):
            diagonal = previous[j - 1] + (0 if r == hypothesis[j - 1] else 1)
            delete = previous[j] + 1
            insert = row[j - 1] + 1
            cost = min(diagonal, delete, insert)
            row[j] = cost
            direction[j] = 0 if cost == diagonal else (1 if cost == delete else 2)
        trace.append(direction)
        previous = row
    i, j = n, m
    operations = []
    while i or j:
        step = trace[i][j]
        if step == 0:
            operations.append(("equal" if reference[i - 1] == hypothesis[j - 1] else "sub", reference[i - 1], hypothesis[j - 1]))
            i -= 1
            j -= 1
        elif step == 1:
            operations.append(("del", reference[i - 1], None))
            i -= 1
        else:
            operations.append(("ins", None, hypothesis[j - 1]))
            j -= 1
    operations.reverse()
    return operations


def score(reference_text: str, hypothesis: str) -> dict:
    reference = normalize_tokens(reference_text)
    tokens = normalize_tokens(hypothesis)
    operations = align(reference, tokens)
    substitutions = sum(1 for kind, _, _ in operations if kind == "sub")
    deletions = sum(1 for kind, _, _ in operations if kind == "del")
    insertions = sum(1 for kind, _, _ in operations if kind == "ins")
    errors = substitutions + deletions + insertions
    repeats = [tokens[index] for index in range(len(tokens) - 1) if tokens[index] == tokens[index + 1]]
    raw = re.sub(r"\s+", " ", hypothesis)
    lowercase_after_stop = re.findall(r"[.!?]\s+([a-z][a-z']*)", raw)
    edits = [{"type": kind, "ref": ref, "hyp": hyp} for kind, ref, hyp in operations if kind != "equal"]
    return {
        "reference_tokens": len(reference),
        "hypothesis_tokens": len(tokens),
        "substitutions": substitutions,
        "deletions": deletions,
        "insertions": insertions,
        "word_edits": errors,
        "wer_percent": round(100.0 * errors / len(reference), 4) if reference else None,
        "adjacent_repeats": repeats,
        "adjacent_repeat_count": len(repeats),
        "lowercase_after_stop": lowercase_after_stop,
        "edits": edits,
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--model", type=Path, default=ROOT / "qa-artifacts/parakeet-ultra-q8_0.gguf")
    parser.add_argument("--dll", type=Path, required=True)
    parser.add_argument("--facade-dll", type=Path, default=None,
                        help="host build of app/src/main/cpp/utterlane_engine.cpp (required for fix4_stream)")
    parser.add_argument("--facade-all", action="store_true",
                        help="drive baseline/fix1/fix2/precise through the same facade host DLL as fix4_stream")
    parser.add_argument("--ffmpeg", default=shutil.which("ffmpeg"))
    parser.add_argument("--audio", type=Path, default=AUDIO)
    parser.add_argument("--reference", type=Path, default=REFERENCE)
    parser.add_argument("--output-dir", type=Path, default=ROOT / "qa-artifacts/transcription-quality/search-2026")
    parser.add_argument("--threads", type=int, default=4)
    parser.add_argument("--variants", default="baseline,fix1_seam,fix2_pause,fix1_2,precise")
    parser.add_argument("--local-left", type=int, default=256)
    parser.add_argument("--local-right", type=int, default=256)
    args = parser.parse_args()

    if not args.ffmpeg:
        parser.error("pass --ffmpeg or place ffmpeg on PATH")
    if not args.model.is_file():
        parser.error(f"model not found: {args.model}")
    model_hash = sha256_file(args.model)
    if model_hash != MODEL_SHA256:
        parser.error(f"unexpected model SHA-256 {model_hash}; expected the issue #4 Ultra Q8_0 file")
    if not args.dll.is_file():
        parser.error(f"CrispASR DLL not found: {args.dll}")
    if args.facade_dll is not None and not args.facade_dll.is_file():
        parser.error(f"facade DLL not found: {args.facade_dll}")
    if args.facade_all and args.facade_dll is None:
        parser.error("--facade-all requires --facade-dll")
    args.output_dir.mkdir(parents=True, exist_ok=True)
    variants_requested = [name.strip() for name in args.variants.split(",") if name.strip()]

    pcm, audio_meta = decode_pcm(args.audio, args.ffmpeg)
    reference_text = args.reference.read_text(encoding="utf-8")
    summary = {
        "generated_utc": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
        "audio": str(args.audio),
        "audio_sha256": sha256_file(args.audio),
        "reference": str(args.reference),
        "reference_sha256": sha256_file(args.reference),
        "model": str(args.model),
        "model_sha256": model_hash,
        "dll": str(args.dll),
        "dll_sha256": sha256_file(args.dll),
        "threads": args.threads,
        "engine_mode": "facade" if args.facade_all else "prebuilt-c-api",
        "timing_metric": {
            "primary_speed_metric": "process_cpu_seconds",
            "cpu_clock": "time.process_time (user plus system CPU time for this Python process across all threads)",
            "includes_helper_processes": False,
            "hardware_cycles": "not measured by this harness; use an external hardware counter when available",
            "wall_clock_note": "wall_seconds and wall latency fields include host scheduling delay; do not rank computational speed from them alone on a shared host",
        },
        "decoded_pcm": audio_meta,
        "variants": {},
    }
    if args.facade_dll is not None:
        summary["facade_dll"] = str(args.facade_dll)
        summary["facade_dll_sha256"] = sha256_file(args.facade_dll)

    cache: dict = {}
    standard_engine = (FacadeEngine(args.facade_dll, args.model, args.threads) if args.facade_all
                       else Engine(args.dll, args.model, args.threads))
    summary["engine_load_s"] = standard_engine.load_s
    summary["engine_load_cpu_s"] = standard_engine.load_cpu_s
    try:
        schedules = {}
        results_by_schedule = {}
        timings_by_schedule = {}
        for name in variants_requested:
            if name in ("baseline", "fix1_seam", "fix2_pause", "fix1_2"):
                adaptive = name in ("fix2_pause", "fix1_2")
                key = "pause" if adaptive else "base"
                paid_inference = key not in schedules
                if paid_inference:
                    schedules[key], segmentation_elapsed = timed_call(lambda: schedule(pcm, adaptive))
                    segmentation_s = float(segmentation_elapsed)
                    segmentation_cpu_s = _cpu_seconds(segmentation_elapsed)
                    results, inference_s, new_calls = transcribe_windows(standard_engine, pcm, schedules[key], cache)
                    results_by_schedule[key] = results
                    timings_by_schedule[key] = {
                        "segmentation_s": segmentation_s,
                        "segmentation_cpu_s": segmentation_cpu_s,
                        "schedule_inference_s": float(inference_s),
                        "schedule_inference_cpu_s": _cpu_seconds(inference_s),
                        "schedule_calls": new_calls,
                        "windows": len(schedules[key]),
                    }
                timings = timings_by_schedule[key]
                entry = {"segmentation_s": timings["segmentation_s"],
                         "segmentation_cpu_s": timings["segmentation_cpu_s"],
                         "schedule_inference_s": timings["schedule_inference_s"],
                         "schedule_inference_cpu_s": timings["schedule_inference_cpu_s"],
                         "window_decode_calls_total": timings["windows"],
                         "new_inference_s": timings["schedule_inference_s"] if paid_inference else 0.0,
                         "new_inference_cpu_s": timings["schedule_inference_cpu_s"] if paid_inference else 0.0,
                         "new_calls": timings["schedule_calls"] if paid_inference else 0,
                         "windows": timings["windows"],
                         "calls": timings["windows"],
                         "total_calls": timings["windows"],
                         "reused_decoded_schedule": not paid_inference}
                if name in ("baseline", "fix2_pause"):
                    text, assemble_elapsed = timed_call(
                        lambda: assemble_baseline(schedules[key], results_by_schedule[key]))
                else:
                    text, assemble_elapsed = timed_call(
                        lambda: assemble_seam(schedules[key], results_by_schedule[key]))
                entry["variant_assembly_s"] = float(assemble_elapsed)
                entry["variant_assembly_cpu_s"] = _cpu_seconds(assemble_elapsed)
                entry["transcript"] = text
                entry["transcript_sha256"] = hashlib.sha256(text.encode("utf-8")).hexdigest()
                entry.update(score(reference_text, text))
                summary["variants"][name] = entry
            elif name == "precise":
                if args.facade_all:
                    result, elapsed = standard_engine.transcribe_precise(pcm, args.local_left, args.local_right)
                    text = "".join(result["tokens"]).strip()
                    entry = {"load_s": standard_engine.load_s, "load_cpu_s": standard_engine.load_cpu_s,
                             "new_inference_s": float(elapsed),
                             "new_inference_cpu_s": _cpu_seconds(elapsed), "new_calls": 1,
                             "windows": 1, "calls": 1, "total_calls": 1,
                             "local_attention": [args.local_left, args.local_right],
                             "transcript": text, "transcript_sha256": hashlib.sha256(text.encode("utf-8")).hexdigest()}
                    entry.update(score(reference_text, text))
                    summary["variants"][name] = entry
                else:
                    precise_engine = Engine(args.dll, args.model, args.threads, (args.local_left, args.local_right))
                    try:
                        result, elapsed = precise_engine.transcribe(pcm, 0, len(pcm))
                        text = "".join(result["tokens"]).strip()
                        entry = {"load_s": precise_engine.load_s, "load_cpu_s": precise_engine.load_cpu_s,
                                 "new_inference_s": float(elapsed),
                                 "new_inference_cpu_s": _cpu_seconds(elapsed), "new_calls": 1,
                                 "windows": 1, "calls": 1, "total_calls": 1,
                                 "local_attention": [args.local_left, args.local_right],
                                 "transcript": text, "transcript_sha256": hashlib.sha256(text.encode("utf-8")).hexdigest()}
                        entry.update(score(reference_text, text))
                        summary["variants"][name] = entry
                    finally:
                        precise_engine.close()
            elif name == "fix4_stream" or name in PROBE_VARIANTS:
                if args.facade_dll is None:
                    parser.error(f"{name} requires --facade-dll")
                chunk_seconds, overlap_seconds = PROBE_VARIANTS.get(name, (6, 2))
                facade_engine = FacadeEngine(args.facade_dll, args.model, args.threads)
                try:
                    update, push_s = facade_engine.transcribe_stream(
                        pcm, chunk_seconds=chunk_seconds, overlap_seconds=overlap_seconds)
                    text = update.pop("transcript")
                    entry = {"load_s": facade_engine.load_s, "load_cpu_s": facade_engine.load_cpu_s,
                             "new_inference_s": float(push_s),
                             "new_inference_cpu_s": _cpu_seconds(push_s),
                             "new_calls": update["pushes"], "calls": update["pushes"],
                             "total_calls": update["pushes"],
                             "stream_config": {"chunk_seconds": chunk_seconds,
                                               "overlap_seconds": overlap_seconds},
                             "stream_update": update, "transcript": text,
                             "transcript_sha256": hashlib.sha256(text.encode("utf-8")).hexdigest()}
                    if name in PROBE_VARIANTS:
                        windows = stream_probe_windows(len(pcm), chunk_seconds, overlap_seconds)
                        entry["probe_plan"] = {
                            "encoded_windows": len(windows),
                            "encoded_audio_seconds": sum(w.encode_end - w.encode_start for w in windows) / SAMPLE_RATE,
                            "owned_audio_seconds": sum(w.owned_end - w.owned_start for w in windows) / SAMPLE_RATE,
                        }
                    entry.update(score(reference_text, text))
                    summary["variants"][name] = entry
                finally:
                    facade_engine.close()
            else:
                print(f"unknown variant: {name}", file=sys.stderr)
                return 2
    finally:
        standard_engine.close()

    for name, entry in summary["variants"].items():
        if "transcript" not in entry:
            continue
        (args.output_dir / f"{name}.transcript.txt").write_text(entry["transcript"] + "\n", encoding="utf-8")

    summary_path = args.output_dir / "summary.json"
    summary_path.write_text(json.dumps(summary, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")

    print(f"audio {audio_meta['seconds']:.2f}s, {audio_meta['samples']} samples, model {model_hash[:12]}")
    print(f"{'variant':16} {'edits':>5} {'wer%':>8} {'sub/del/ins':>12} {'repeats':>8} {'new/total':>11} {'new_cpu_s':>9} {'new_wall_s':>10} {'load_cpu_s':>10}")
    for name in variants_requested:
        entry = summary["variants"].get(name, {})
        if "transcript" not in entry:
            continue
        print(f"{name:16} {entry['word_edits']:5d} {entry['wer_percent']:8.3f} "
              f"{entry['substitutions']:3d}/{entry['deletions']:3d}/{entry['insertions']:3d} "
              f"{entry['adjacent_repeat_count']:8d} "
              f"{entry.get('new_calls', 0):5d}/{entry.get('total_calls', entry.get('calls', 0)):<5d} "
              f"{entry.get('new_inference_cpu_s', 0.0):9.2f} "
              f"{entry.get('new_inference_s', 0.0):10.2f} "
              f"{entry.get('load_cpu_s', summary.get('engine_load_cpu_s', 0.0)):10.2f}")
    print(f"summary: {summary_path}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

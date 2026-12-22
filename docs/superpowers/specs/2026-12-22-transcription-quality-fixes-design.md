# Transcription quality fixes design

## Intent

Address the confirmed Utterlane issue #4 boundary-ownership defect and the other three quality levers agreed for evaluation: center and adapt pause cuts, add an opt-in saved-audio Precise retry with local attention, and add a native continuous/local-attention live stream. Every evaluation is currently limited to the `search-2026` blog post and its narration so fixes can be compared on one controlled fixture before broadening the corpus. Arbitrary proper-name spelling is an explicit non-goal documented in `README.md`.

## Goals and non-goals

- Keep live text append-only: no seam fix may retract already delivered text.
- Keep capture, saved audio, original transcripts and recovery intact when the opt-in or experimental paths fail or are cancelled.
- Preserve the offline, on-device contract and bounded IPC: no whole-recording PCM array is sent in one Binder transaction.
- Do not add vocabulary special cases for unique project names; users retain Word Corrections and model choice.
- Keep speaker labels on the Standard path unless a later validated design extends Precise.
- Do not change defaults beyond the fixes that the search-2026 benchmark supports.

## Approaches

### Fix 1 — shared seam reconciliation

`SeamReconciler` keeps the complete candidate word list of the previous window and the current window. For each current word near the cut it matches the same case-folded, punctuation-insensitive identity within 320 ms and a one-second uniqueness region, pairs repeated occurrences by order so spoken repetitions survive, and flips only the later window's ownership decision when the two timestamp estimates straddle the cut and the baseline decision is identical. Keeping changes on the later window means no delayed live tail and no retraction. The reconciler is shared by the plain `TranscriptionSession` path and `DiarizedWindowProcessor`.

### Fix 2 — pause-aware adaptive cuts

Quiet cuts are placed at the midpoint of the completed quiet run when the configured minimum owned length permits it; otherwise the end-of-run fallback preserves the minimum. A rolling one-second window of 20 ms peak blocks raises the quiet threshold only when recent audio contains both loud speech and a clearly quieter background (at least a 2x range), so constant loud speech still uses the configured absolute threshold.

### Fix 3 — opt-in saved-audio Precise retry

The native facade gains `utterlane_parakeet_transcribe_local`, which sets local attention (256 frames on each side by default), runs separated encode and decode stages with monotonic progress units, and restores the default attention mode in all exit paths. The worker protocol carries bounded PCM chunks to one precise session and returns a complete plain-text result; the queue journal persists `RecognitionMode.PRECISE`; the existing Re-transcribe menu gains a one-off **With Precise** action for supported direct Parakeet models with no speaker-labeling request. The original transcript remains a separate result and no audio retention rule changes. The 20-minute sample cap and native memory guard fail safely without touching saved audio or the original transcript.

### Fix 4 - native streaming prototype

The live streaming prototype is evaluated separately on the same fixture. It keeps the existing bounded IPC ceiling and adds a native continuous decoder over incrementally encoded local-attention chunks, with a conservative stability holdback before emitted words become final. It is compared with the Standard live schedule for accuracy, repeated words, dropped words and time before committing it as a default. In the search-2026 host evaluation it measured 54.135% WER (201 deletions) and 220.85 s inference versus 10.025% WER and 55.23 s for the Standard schedule, so it remains disabled by default (`NATIVE_LIVE_STREAMING_ENABLED = false`).

## Verification

- JVM unit tests cover seam fixtures, pause/adaptive boundaries, precise session lifecycle, queue journal persistence, streaming session lifecycle and model capability.
- Python host tests compile the facade against fake upstream implementations, exercise the precise and incremental native paths, and verify the versioned API 1.2 contract.
- The search-2026 benchmark script drives the pinned host engine through the same app-owned facade build (`--facade-all`) for baseline, fix 1, fix 2, fixes 1+2, Precise and streaming, and records transcript hashes, WER, repeat counts, call counts, inference time and engine/model digests under the ignored QA artifact directory. Results are recorded in `docs/qa/transcription-quality-2026-12-22.md`.
- Android debug assembly verifies the JNI and Compose integration; emulator or physical-device checks remain the release gate for performance claims.

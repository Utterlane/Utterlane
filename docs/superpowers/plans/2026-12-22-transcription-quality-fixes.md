# Transcription quality fixes implementation plan

> **For agentic workers:** Use TDD and keep each fix's tests and benchmark evidence with its commit. The canonical root remains on `main`; all work stays in `.worktrees/transcription-quality` on `feat/transcription-quality`.

**Goal:** Implement fixes 1–4 for Utterlane issue #4 and benchmark each on `search-2026` only.

**Architecture:** Shared seam reconciliation in the Kotlin ASR session, centered adaptive pause cuts in the Kotlin segmenter, an opt-in whole-recording local-attention Precise path through the app-owned native facade and worker protocol, and a native streaming prototype for live dictation. The benchmark mirrors the Kotlin state machines against the pinned host engine.

**Spec:** `docs/superpowers/specs/2026-12-22-transcription-quality-fixes-design.md`

## Global Constraints

- Canonical root `C:\git\TranSlander` stays on `main`; never edit it.
- No vocabulary special cases for unique proper names; document the non-goal only in root Markdown.
- Keep IPC bounded at 192,000 samples per call; never send a whole recording in one transaction.
- Preserve original transcript and saved audio on any Precise or streaming failure/cancellation.
- Current benchmark scope: `benchmarks/port19_blog/posts/search-2026/audio.mp3` and `transcript.txt` only.
- Commit tests with each implementation milestone; report speed changes and evidence limits.

## Tasks

### Task 1 — seam reconciliation

- [x] Add `SeamReconcilerTest` cases for double-kept, double-dropped, exact cut, repeats, far repetition, ambiguity, punctuation/case, Unicode, gaps and single-window ownership.
- [x] Add `WindowText.candidateWords`, `SeamReconciler`, plain session and diarized integration.
- [x] Add `TranscriptionSessionSeamTest`; run related tests; commit `c9bd1dd5`.

### Task 2 — adaptive centered pause cuts

- [x] Add `AudioSegmenterPauseTest` for centered cuts, minimum fallback, adaptive noise floor, constant speech and partition independence.
- [x] Implement centered cuts and rolling block threshold; update existing option expectations; commit `25c971c6`.

### Task 3 — saved-audio Precise retry

- [x] Extend facade API 1.1 with local-attention whole-recording decode and progress callbacks; update fake upstream, host compatibility and static boundary tests.
- [x] Add JNI callback/precise decode, worker protocol, queue mode persistence, dialog model/UI action, Precise session lifecycle and model capability tests.
- [x] Assemble APK, run full unit suite and native facade tests; commit with `WITH PRECISE` UI and docs (`70e01f07`).

### Task 4 - native streaming prototype

- [x] Add incremental native stream API with chunked encode and continuous decode plus holdback, with facade fake tests and API 1.2 version bump.
- [x] Wire live session adapter and worker protocol with bounded PCM buffering and safe fallback when unsupported.
- [x] Add unit tests for streaming update/commit/finish lifecycle and cancellation.
- [x] Benchmark on search-2026; keep the prototype disabled by default (`NATIVE_LIVE_STREAMING_ENABLED = false`) because of severe omissions and slower inference.

### Task 5 - search-2026 benchmark and handoff

- [x] Run `benchmarks/transcription_quality/benchmark_search_2026.py` for baseline, fix 1, fix 2, fixes 1+2, Precise and streaming on the pinned Ultra Q8 model with `--facade-all`.
- [x] Record per-variant WER, edits, repeats, windows, inference time and transcript hashes in `docs/qa/transcription-quality-2026-12-22.md`; document measured results, speed regressions and unverified Android/phone limits.
- [x] Update `docs/performance.md` / `docs/development.md` and the QA report; document the arbitrary proper-name spelling non-goal in `README.md`.

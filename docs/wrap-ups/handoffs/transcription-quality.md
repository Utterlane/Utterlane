# Transcription quality fixes feature handoff

**Verdict:** Fixes 1–4 for Utterlane issue #4 are implemented, benchmarked on `search-2026` and locally verified on branch `feat/transcription-quality`; the candidate is ready for review and authorized local integration. Fixes 1–2 improve the default windowed live path, fix 3 adds an opt-in saved-audio Precise retry, and fix 4 remains a disabled experimental streaming prototype. No merge into `main`, push, tag, release or app version bump was performed.

## Candidate and commits

Base: `f1a20629` (`main`, Utterlane 2.10.0 / 247).

- `c9bd1dd5` — `feat(asr): reconcile word ownership across adjacent windows`
- `25c971c6` — `feat(asr): center pause cuts with an adaptive noise floor`
- `70e01f07` — `feat(asr): add opt-in local-attention Precise retry`
- `3c801d66` — `feat(asr): add experimental native streaming for live dictation`
- `17287b50` — `docs(asr): record search-2026 transcription quality benchmark`
- The documentation handoff commit follows these five feature commits and is reported as the final branch tip in the parent handoff message.

## Delivered behavior

- **Fix 1 — shared seam reconciliation (default live path):** `SeamReconciler` reconciles word ownership across adjacent windows by matching candidate words near the cut in occurrence order, flipping only the later window's ownership decision, preserving genuine repetitions, and never retracting already delivered text. It adds no inference and reuses existing window decodes.
- **Fix 2 — centered adaptive pause cuts (default live path):** `AudioSegmenter` centers quiet cuts in the completed pause when the minimum window length permits and raises the quiet threshold adaptively only when the recent block peak range shows at least a 2× separation between speech and background. Hard limits and bounded IPC remain unchanged.
- **Fix 3 — opt-in saved-audio Precise retry:** facade API 1.1 added `utterlane_parakeet_transcribe_local` with local attention `(256, 256)`, separated encode/decode progress, attention restoration on every exit, a 20-minute worker cap, queue-mode persistence and a one-off **With Precise** saved-audio action. It preserves the original transcript and audio, does not support speaker labeling, and leaves the Standard live path unchanged. Facade API is now 1.2 after the streaming additions.
- **Fix 4 — native live streaming prototype (disabled by default):** API 1.2 adds an incremental Parakeet stream using overlapping 6-second encoded chunks, concatenated encoder frames, a 2-second commit holdback and a buffered live adapter with worker protocol and cancellation tests. It remains behind `NATIVE_LIVE_STREAMING_ENABLED = false`; Standard remains the live path.
- **Proper-name non-goal:** arbitrary proper-name spelling is documented as a deliberate non-goal in root `README.md`, with **Word Corrections** and model choice as supported alternatives; no vocabulary special cases were added.

## Benchmark evidence

The controlled evaluation is recorded in [docs/qa/transcription-quality-2026-12-22.md](../../qa/transcription-quality-2026-12-22.md), with the harness in [benchmarks/transcription_quality/](../../../benchmarks/transcription_quality/README.md). All six variants ran on `search-2026` only through one Windows x86-64 host build of the app-owned facade (`--facade-all`, four threads, AVX2 host tier) with Parakeet Ultra Q8_0, SHA-256 `ebf1186c3dc7e77f71877a5380a73e39d5c0aaf5cb55e65e56b077b1b2aacef1`.

| Variant | Edits | WER | Sub/Del/Ins | Repeats | Lowercase after stop | New/total calls | New inference |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| baseline | 40 | 10.025% | 9/22/9 | 6 | 4 | 49/49 | 55.23 s |
| fix1_seam | 33 | 8.271% | 9/21/3 | 0 | 5 | 0/49 | 0.00 s |
| fix2_pause | 27 | 6.767% | 11/11/5 | 3 | 8 | 53/53 | 57.65 s |
| fix1_2 | 22 | 5.514% | 11/8/3 | 1 | 6 | 0/53 | 0.00 s |
| precise | 11 | 2.757% | 6/3/2 | 0 | 0 | 1/1 | 31.79 s |
| fix4_stream | 216 | 54.135% | 13/201/2 | 0 | 5 | 263 pushes | 220.85 s |

The combined default live fixes reduced errors from 40 to 22 (10.025% to 5.514% WER, a 45.0% relative reduction) with no new inference beyond the pause schedule's 53 windows; the pause schedule's inference increased from 55.23 s to 57.65 s (+4.4%). Opt-in Precise reached 11 errors (2.757% WER) with one whole-recording decode on this host. The streaming prototype produced 216 errors (54.135% WER, 201 deletions) and 220.85 s inference (4.0× baseline); isolated short chunks decoded to zero tokens. All timings are host measurements, not Android phone latency, memory or thermal claims.

## Verification evidence

- Fresh Android run after the outage: `.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug --console=plain --offline` exited 0 with `BUILD SUCCESSFUL in 17s` (72 actionable tasks: 5 executed, 67 up-to-date) against the unchanged source tree. The existing test reports for that tree cover 187 suites and **1405 tests, 0 failures, 0 errors, 0 skipped**, including `SeamReconcilerTest` (12), `AudioSegmenterPauseTest` (5), `PreciseRecognitionTest` (2), `ContinuousRecognitionTest` (3), `TranscriptionSessionSeamTest` (2) and `TranscriptionModeTest` (4).
- Fresh Python run: `python -X utf8 -B tools/run_python_tests.py` ran **77 tests** in 10.348 s, exit 0, including facade host compatibility, fake-upstream Precise/stream coverage, C11 public-header smoke and API 1.2 contract checks.
- `git diff --check` exited 0. `qa-artifacts/transcription-quality/search-2026/summary.json` parsed successfully with all six variants and transcript hashes recorded in the QA report.
- Debug APK: `C:\git\TranSlander\.worktrees\transcription-quality\app\build\outputs\apk\debug\app-debug.apk`, 108,425,176 bytes, SHA-256 `405D9F9889587B0ED14A54B2DAF45F587C820B0B05253E58B7A32D00080C1377`.
- Not verified: Android phone/emulator latency, peak memory/PSS, thermal throttling, battery impact, cancellation under Android memory pressure and end-to-end microphone streaming for Precise or the disabled stream prototype.

## Journey and failure matrix

| ID / label / scope | Start → action | Expected outcome and invariants | Observed state | Evidence | Status and limits |
| --- | --- | --- | --- | --- | --- |
| Standard live seam handling (required for fixes 1–2) | Adjacent decoded windows → reconcile ownership at shared cut | One copy of each boundary word, genuine repetitions preserved, append-only output, no retraction | Unit and session seam tests pass; search-2026 errors drop 40→33 with 0 repeats | `SeamReconcilerTest`, `TranscriptionSessionSeamTest`, QA report | Pass on search-2026; broader recordings untested |
| Standard live pause cutting (required for fix 2) | Bounded audio → center cuts in quiet pauses with adaptive threshold | Cuts stay within minimum window and IPC ceiling; quiet-speech cuts reduced | Pause/adaptive tests pass; search-2026 deletions drop 22→11; combined WER 5.514%; inference +4.4% | `AudioSegmenterPauseTest`, QA report | Pass on search-2026; phone timing untested |
| Saved-audio Precise retry (required for fix 3) | Saved recording → **With Precise** action | Separate local-attention decode with progress, 20-minute cap, restored attention, original transcript/audio preserved | Lifecycle, persistence, queue and facade tests pass; host search-2026 11 errors (2.757% WER) | `PreciseRecognitionTest`, `TranscriptionModeTest`, Python facade tests, QA report | Pass on host tests/benchmark; phone memory/thermal/cancellation untested |
| Live streaming prototype (feature evaluation) | Live audio → incremental native stream | Useful early committed text without omissions or unacceptable cost | 216 errors (54.135% WER), 201 deletions, 220.85 s (4.0× baseline); short chunks empty | `ContinuousRecognitionTest`, Python facade tests, QA report | Fail as a default candidate; disabled by default |

## Known defects

- **Residual windowed quality errors (medium priority):** combined fixes 1+2 still leave 22 errors on `search-2026` (11 substitutions, 8 deletions, 3 insertions, 1 adjacent repeat, 6 lowercase words after terminal punctuation). User effect is manual editing on long narrations; containment is the default seam/pause improvements and opt-in Precise (11 errors on the same audio). Revisit trigger: broader corpus or device testing shows worse residual error rate; cost: additional recordings and benchmark runs.
- **Native stream prototype unusable as a live default (high priority if enabled):** it omits large spans (201 deletions) and runs 4.0× slower on `search-2026`, with blank short-chunk decodes. Containment: `NATIVE_LIVE_STREAMING_ENABLED = false`; Standard remains the live path. Revisit trigger: engine-level incremental decoder state or a new design that avoids blank short chunks and quadratic re-decoding; cost: engine work plus phone benchmark.

## Untested paths

- **Android device/emulator performance and resource behavior:** latency, peak memory, heat, battery and cancellation under memory pressure were not measured on Android; host timings are not phone claims. User effect is unknown on target phones; containment is opt-in Precise and unchanged Standard live path. Revisit trigger: assigned phone or emulator with pinned Ultra Q8 model; cost: one device QA session with memory/thermal capture.
- **Broader accuracy corpus:** only `search-2026` was evaluated, so speakers, languages, noise, accents and intentional repetitions may shift seam/pause thresholds. User effect is unknown generalization; containment is seam tests and opt-in Precise. Revisit trigger: additional reference recordings; cost: reference preparation plus host/device benchmark runs.
- **Release/F-Droid packaging:** only debug APK assembly and host/JVM tests ran; release signing, F-Droid and store builds were not exercised. Revisit trigger: release preparation; cost: full release build and signing checks.

## Notes

- Generated build state remains under ignored `app/build`, `app/.cxx` and `.native-cache`; raw benchmark outputs remain under ignored `qa-artifacts/transcription-quality/`. Temporary host-build and probe files remain under `C:\Users\33632\AppData\Local\Temp\opencode\tq-bench\` and `C:\Users\33632\AppData\Local\Temp\opencode\issue4-benchkit\` for manual retention or cleanup.
- Canonical root `C:\git\TranSlander` remains on `main` at `f1a20629`; its untracked `test_material/streaming_diarization_accuracy/test-2-speakers-french-3-turns*` files were not modified. No push, merge, tag, release or version bump was performed on the feature branch.

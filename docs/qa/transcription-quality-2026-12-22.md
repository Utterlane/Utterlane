# Transcription quality fixes on search-2026

Date: 2026-12-22. Worktree: `.worktrees/transcription-quality`, branch `feat/transcription-quality`, base `f1a20629`.

## Scope and fixture

This evaluation covers fixes 1-4 for issue #4 on the single `search-2026` post only: `benchmarks/port19_blog/posts/search-2026/audio.mp3` (262.4 s, 4,198,400 samples at 16 kHz mono, decoded with FFmpeg `n9.0.1-11-ge47273f4d9-20260831`) and its author-written reference transcript. Other posts were excluded until the fixes and thresholds are chosen. Arbitrary proper-name spelling is documented as a deliberate non-goal in the root `README.md`; no vocabulary special cases were added.

Model: Parakeet Ultra Q8_0, `qa-artifacts/parakeet-ultra-q8_0.gguf`, SHA-256 `ebf1186c3dc7e77f71877a5380a73e39d5c0aaf5cb55e65e56b077b1b2aacef1`. The engine source is pinned CrispASR `c6f65f1146d8f15b048b9ad1db02d5889ce4f7f9`; audio SHA-256 `c3ae10390336f9fa5f1c40c64b83fd2cdb6049a23777d209d45e883513ba7424`, reference SHA-256 `5af67f7e8642b1b21c22c2eb6a6dab5fae1a1a67bda6382f5922ac6a5b711fbc`.

All six variants were measured through one Windows x86-64 host build of `app/src/main/cpp/utterlane_engine.cpp` (`--facade-all`, four threads, AVX2 host ISA tier; facade DLL SHA-256 `6d8a02f68cfd86f15c8f732caca6dc7edba4688291f9f9cf6bb3749c5c61b6d5`). Using one binary for baseline, fixes 1-2, Precise and streaming keeps their relative timings comparable. These are Windows host measurements, not Android phone latency, memory or thermal measurements. An earlier baseline-tier prebuilt `crispasr.dll` run produced the same edit counts for fixes 1-2 and Precise and small substitution/insertion differences on those variants; the baseline differed by two insertions (42 versus 40 edits). This report uses the clean same-binary run.

## Results

| Variant | Edits | WER | Sub/Del/Ins | Repeats | Lowercase after stop | New/total calls | New inference | Schedule inference | Assembly |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| baseline | 40 | 10.025% | 9/22/9 | 6 | 4 | 49/49 | 55.23 s | 55.23 s | 1.34 ms |
| fix1_seam | 33 | 8.271% | 9/21/3 | 0 | 5 | 0/49 | 0.00 s | 55.23 s | 1.81 ms |
| fix2_pause | 27 | 6.767% | 11/11/5 | 3 | 8 | 53/53 | 57.65 s | 57.65 s | 1.49 ms |
| fix1_2 | 22 | 5.514% | 11/8/3 | 1 | 6 | 0/53 | 0.00 s | 57.65 s | 1.98 ms |
| precise | 11 | 2.757% | 6/3/2 | 0 | 0 | 1/1 | 31.79 s | - | - |
| fix4_stream | 216 | 54.135% | 13/201/2 | 0 | 5 | 263/263 | 220.85 s | - | - |

The reference has 399 normalized tokens. `fix1_seam` reuses the 49 baseline window decodes and `fix1_2` reuses the 53 pause-schedule decodes, so their incremental inference cost is zero; their tiny reported differences are seam assembly time. Python mirror segmentation took 1.41 s for the baseline schedule and 2.07 s for the pause schedule and is excluded from inference seconds. Model load was about 0.047 s. `fix4_stream` used 1-second pushes (263 pushes) of a 6-second-chunk/2-second-overlap native stream; its first non-empty update arrived after 6.0 s of audio and 1.07 s of wall time, with `stable_samples` at 4.0 s.

**Timing metric note (2026-12-22):** The inference, segmentation and assembly seconds in this record are host wall-clock measurements taken with `time.perf_counter()` before core value 11 required interference-resistant speed metrics. They remain the original observation, but close wall-clock differences, such as the +4.4% pause-schedule inference change, can be inflated or inverted by other workloads sharing the host and are not established computational speed differences. Accuracy results are unaffected. Future reruns with the updated harness report process CPU time as the primary speed metric, hardware CPU cycles where available, and wall-clock latency separately.

Transcript SHA-256 values:

- baseline: `f91e1bfc264adf12ae09fe88710bc3e5817cbb750b345554ef7f1112fcd797dc`
- fix1_seam: `0ca4141dac54741556a3fd0c9acda8d2fe938fcd26e89402175c49bc265d8e59`
- fix2_pause: `6b8f833e08c81ce1fbbc2fb5de72a647ebef492853b814311951fbd0a2d49916`
- fix1_2: `d8d26fe58e1ba11efbb904b2b46f3e6d6149c32747c4480588e62c79821d7ad3`
- precise: `7536ee00dae5e23f261e130418f53e35223852f50e4430ab32294e6bd3f66725`
- fix4_stream: `d1db506c68d9562aa4b1cc0c6a8a0b538247e6298ab0f5c924c4848c3e77e117`

Raw `summary.json`, transcripts and the cross-check baseline-tier artifacts are under the ignored `qa-artifacts/transcription-quality/` tree.

## Findings by fix

1. **Shared seam reconciliation (fix 1, default).** Word ownership reconciliation cut errors from 40 to 33 and WER from 10.025% to 8.271% with no new inference. Adjacent repeats fell from 6 to 0, insertions from 9 to 3 and deletions from 22 to 21; the residual transcript still has five lowercase words after terminal punctuation. Seam assembly adds about 0.5 ms over 49 windows. The change never retracts already delivered text.
2. **Centered adaptive pause cuts (fix 2, default).** Alone, pause-aware cutting reduced errors from 40 to 27 (6.767% WER), mostly by lowering deletions from 22 to 11, but increased substitutions from 9 to 11, repeats from 6 to 3 and lowercase-after-stop words from 4 to 8. It scheduled 53 windows instead of 49 and changed same-host wall-clock inference from 55.23 s to 57.65 s (+4.4%, not an established speed difference under the timing metric note above), with 0.66 s extra mirror segmentation. Combined with fix 1 (`fix1_2`), it produced the best windowed result: 22 errors (5.514% WER), a 45.0% relative WER reduction from baseline, deletions 8, insertions 3, one adjacent repeat (`for`) and six lowercase-after-stop words. The combined schedule keeps the same 53-window count and host wall-clock inference observation, whose +4.4% difference is not an established computational speed cost under the timing metric note above.
3. **Opt-in saved-audio Precise retry (fix 3, opt-in).** One whole-recording local-attention `(256, 256)` decode produced 11 errors (2.757% WER, 6/3/2), zero adjacent repeats and zero lowercase-after-stop words in 31.79 s of inference on this host, versus 55.23 s for the standard schedule; this host timing is not a phone claim. Precise remains a one-off saved-audio action with a 20-minute cap, no speaker labeling, separated encode/decode progress, attention restoration on every exit and preservation of the original transcript and audio. Android memory, heat and cancellation behavior remain unverified on a phone and the Standard live path is unchanged.
4. **Native live streaming prototype (fix 4, disabled by default).** The chunked-encode/re-decoded prototype produced 216 errors (54.135% WER, 13/201/2): large spans were omitted while adjacent repeats stayed at zero. It also took 220.85 s of inference (4.0 times the baseline schedule, +299.8%) for 263 pushes. Isolated checks showed multiple short chunks decoding to zero tokens, so this prototype is not safe to enable for live dictation. The API, worker protocol, live adapter and tests remain behind `NATIVE_LIVE_STREAMING_ENABLED = false` for future engine-level streaming work; live dictation keeps the Standard bounded-window path.

## Verification

- Facade host compatibility, fake-upstream stream/precise coverage and C11 public-header smoke checks: `python -m tools.tests.test_crisp_engine_facade` passed (6 tests).
- Android JVM suite: `:app:testDebugUnitTest` passed, including `ContinuousRecognitionTest`, `PreciseRecognitionTest`, `SeamReconcilerTest`, `AudioSegmenterPauseTest` and `TranscriptionSessionSeamTest`.
- Android debug assembly: `:app:assembleDebug` passed with the API 1.2 JNI and Compose changes.
- `git diff --check` passed; the canonical root checkout remained on `main` and its untracked fixture files were not modified.
- Not verified: Android phone/emulator latency, peak memory, thermal throttling, battery impact and end-to-end microphone streaming. No emulator or host timing here is presented as phone performance.

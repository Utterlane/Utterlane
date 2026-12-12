# Whistle CPU local handoff

The opt-in backend is implemented on `feat/whistle-cpu` at product candidate `c06195eeaebc1d1a0272c051db33a73c3d35f1fb` from `16910cbf31dd69000f83b87bf24e4f1058ce1c24`. The scoped local Android file and recovery check passed on API 34 with ARM64 translation. See the [design](../../superpowers/specs/2026-12-12-whistle-cpu-design.md) and [implementation plan](../../superpowers/plans/2026-12-12-whistle-cpu.md).

## Evidence for the original Android candidate

| Requirement | Observation on the product candidate | Status |
| --- | --- | --- |
| Source-only, opt-in and verified weights | Pinned C99 compiled for ARM64, separate JNI and Apache notices in the APK, no `.cact` bundled. Catalog and checksum tests preserve the current default and reject same-size wrong content. | Pass — source, app package and JVM |
| Ordinary speech, accented speech and final words | Pinned model processed the real nine-second Alice clip and synthetic English and French. The Android worker processed 682,704 samples in six windows, including accented text and the final “next to the window.” The guest had no default network. | Pass — host C99 and Android worker |
| Incomplete input cannot publish a partial window | Host context-cap, repeated-speech loop and detokenizer-limit checks passed; injected allocation failures return an error and free decoder state. JVM tests verify both retry halves must complete before they are returned, with the original PCM partition intact. | Pass — covered failure contracts |
| Saved job, source recovery and model ownership | JVM test covers release of the inference turn during capture's wait. Android instrumentation withholds the exact weights, checks failure plus an identical recoverable audio file, restores the weights, and verifies completed retry, unchanged global model, and plain output with the unsupported speaker warning. | Pass — saved-model file path and JVM scheduling contract |
| Packaging | 1,346 JVM tests and 16 Python tests passed; the app and instrumentation APKs assembled. The seven ARM64 libraries passed ELF 16 KB alignment; SDK ZIP alignment passed. | Pass — debug artifacts |
| F-Droid | Source-only layout and prep tests passed. Current renderer still targets 2.0.0 / 11, and the Windows environment lacks `fdroidserver`. | Blocked for a complete rehearsal |

The exact app APK is 80,535,289 bytes, SHA-256 `58cd8242f379f0576ba8c322ef077fb13c40eb1f77a88ba1d339c0964ae507ec`. The instrumentation APK is 1,412,713 bytes, SHA-256 `570dcce7184df0f80e6ae88ba172ed9fccdcab846deec338c17fb700c8caf88e`. Private evidence (including `android-test.txt`, `android-logcat.txt` and `avd-cleanup.json`) and digest-named APK copies are under `qa-artifacts/whistle-cpu/` in the assigned worktree. The owned guest was stopped and its disposable storage retired after export.

## Initial review candidate

Product `73d040d4416f02672a9dec2961ee30cbf8f4f679` reuses the saved-file checkpoint when an incompatible live model needs the worker, redispatches waiting work on live ownership release even without a capture row, and records the model before a queued attempt can fail to load. Reopening offers “With the same model” only when model provenance exists. The existing model-selection and Auto-load preferences are unchanged.

All three findings reproduced on `aefa1b2172c996638f488525c8975ed1a247729f` before the fixes. On the new candidate, the four host regressions cover mid-file handoff and resume with the complete 704,000-sample input, compatible jobs and explicit Stop while a conflicting row waits, same/current and legacy retry provenance, and ownership during cancellation of an outstanding native load. They use the app queue and recognizer with synthetic native replies. All 1,350 JVM tests passed, including the independent capture-before-preparation check. The app and instrumentation APKs assembled, instrumentation Kotlin compiled, and both APKs passed signature and 16 KB ZIP alignment verification. Exact commands and the initial failed history readbacks are recorded in the local `qa-artifacts/whistle-cpu/review-follow-up.md` receipt.

The review app APK is 80,535,289 bytes, SHA-256 `e002cc7948d7a076540d3eb90e81904b0845b62b8edf3cb83329e5d66e2d6078`, retained at `qa-artifacts/whistle-cpu/builds/sha256/e002cc7948d7a076540d3eb90e81904b0845b62b8edf3cb83329e5d66e2d6078.apk`. The compiled instrumentation APK has the same digest as the original instrumentation APK above. No device run used the review candidate. The original Android file/recovery result applies only to `c06195eeaebc1d1a0272c051db33a73c3d35f1fb` and its retained APK.

## Service cancellation close-out

Product `75ced669cf582935487a31e5a641141ca5598171` preserves a synced transcript prefix and its resume offset if the queue service is canceled before the dispatcher reads the checkpoint. The finalizer joins the producer, parks the sealed job for explicit Continue, and honors Stop and Quit. The pre-fix host test reopened the row as `FAILED` despite seeing the producer's sealed checkpoint. On the fixed candidate, the real queue journal reopens `PAUSED` with the exact offset, source and model; explicit Continue preserves the committed text, decodes all 704,000 samples in total, and does not repeat the committed prefix. The test cancels the real runner's service scope from a synthetic backend callback; it does not invoke Android's system timeout or use a microphone. See the `Service cancellation close-out` section of `qa-artifacts/whistle-cpu/review-follow-up.md` for exact runs and artifacts.

All 1,351 JVM tests passed, with no failures or skips. The debug app and instrumentation build tasks passed, including instrumentation Kotlin compilation. The app APK is 79,229,939 bytes, SHA-256 `7695324f029b86021c88b1d7742d760d9e2012a6f34de4b87f0ce083f652dd40`, retained at `qa-artifacts/whistle-cpu/builds/sha256/7695324f029b86021c88b1d7742d760d9e2012a6f34de4b87f0ce083f652dd40.apk`. Its signature and 16 KB ZIP alignment were verified; all seven native libraries are byte-identical to the initial review APK. The instrumentation APK retains the previous digest. No device run used this candidate.

## Confirmed defects

- On the pinned runtime and candidate, very low stationary noise produced a plausible but false “Thank you.” The same-RMS quiet-speech control still contained recognizable words. The source is not filtered by a new amplitude threshold. Before accepting normal microphone use, check real room tone and quiet speech on the same isolated Android input; only consider a conservative silence rule if it can distinguish the two without discarding meaningful input.

## Open checks

- Verify Whistle selection and import through the actual Settings folder picker. The API 28 LDPlayer attempt stopped before launch: the allocator marked the exact guest released but still listed a consumer. It requires confirmed exclusive ownership, a restorable baseline, and live ABI and app-state checks before install.
- Verify ordinary microphone dictation, overlapping live/file recognition, idle unload, and recovery on the latest candidate. The earlier API 34 guest was retired; there is no currently verified, exclusively claimable target with private synthetic microphone input. The original file test staged verified weights inside the isolated app and did not exercise the picker or microphone.
- Use a matching current F-Droid recipe and a prepared isolated scanner environment for the full source check. This branch is a local debug candidate and does not change the app release version.

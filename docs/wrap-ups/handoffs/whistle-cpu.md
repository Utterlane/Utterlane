# Whistle CPU local handoff

The opt-in backend is implemented on `feat/whistle-cpu` at product candidate `c06195eeaebc1d1a0272c051db33a73c3d35f1fb` from `16910cbf31dd69000f83b87bf24e4f1058ce1c24`. The scoped local Android file and recovery check passed on API 34 with ARM64 translation. See the [design](../../superpowers/specs/2026-12-12-whistle-cpu-design.md) and [implementation plan](../../superpowers/plans/2026-12-12-whistle-cpu.md).

## Evidence

| Requirement | Observation on the product candidate | Status |
| --- | --- | --- |
| Source-only, opt-in and verified weights | Pinned C99 compiled for ARM64, separate JNI and Apache notices in the APK, no `.cact` bundled. Catalog and checksum tests preserve the current default and reject same-size wrong content. | Pass — source, app package and JVM |
| Ordinary speech, accented speech and final words | Pinned model processed the real nine-second Alice clip and synthetic English and French. The Android worker processed 682,704 samples in six windows, including accented text and the final “next to the window.” The guest had no default network. | Pass — host C99 and Android worker |
| Incomplete input cannot publish a partial window | Host context-cap, repeated-speech loop and detokenizer-limit checks passed; injected allocation failures return an error and free decoder state. JVM tests verify both retry halves must complete before they are returned, with the original PCM partition intact. | Pass — covered failure contracts |
| Saved job, source recovery and model ownership | JVM test covers release of the inference turn during capture's wait. Android instrumentation withholds the exact weights, checks failure plus an identical recoverable audio file, restores the weights, and verifies completed retry, unchanged global model, and plain output with the unsupported speaker warning. | Pass — saved-model file path and JVM scheduling contract |
| Packaging | 1,346 JVM tests and 16 Python tests passed; the app and instrumentation APKs assembled. The seven ARM64 libraries passed ELF 16 KB alignment; SDK ZIP alignment passed. | Pass — debug artifacts |
| F-Droid | Source-only layout and prep tests passed. Current renderer still targets 2.0.0 / 11, and the Windows environment lacks `fdroidserver`. | Blocked for a complete rehearsal |

The exact app APK is 80,535,289 bytes, SHA-256 `58cd8242f379f0576ba8c322ef077fb13c40eb1f77a88ba1d339c0964ae507ec`. The instrumentation APK is 1,412,713 bytes, SHA-256 `570dcce7184df0f80e6ae88ba172ed9fccdcab846deec338c17fb700c8caf88e`. Private evidence (including `android-test.txt`, `android-logcat.txt` and `avd-cleanup.json`) and digest-named APK copies are under `qa-artifacts/whistle-cpu/` in the assigned worktree. The owned guest was stopped and its disposable storage retired after export.

## Confirmed defects

- On the pinned runtime and candidate, very low stationary noise produced a plausible but false “Thank you.” The same-RMS quiet-speech control still contained recognizable words. The source is not filtered by a new amplitude threshold. Before accepting normal microphone use, check real room tone and quiet speech on the same isolated Android input; only consider a conservative silence rule if it can distinguish the two without discarding meaningful input.

## Open checks

- Validate the ordinary dictation UI, real model picker/import, idle unload, and an overlapping recorded and queued session on an eligible Android target. The completed test stages verified weights in the isolated app and runs through the file-dialog owner and shared worker; it is not evidence of those separate UI, setup and concurrency paths.
- Use a matching current F-Droid recipe and a prepared isolated scanner environment for the full source check. This branch is a local debug candidate and does not change the app release version.

# Whistle CPU Implementation Plan

> **For agentic workers:** Use `executing-plans` in the assigned worktree. Track these steps with `- [ ]` checkboxes.

**Goal:** Deliver opt-in CPU-only Whistle dictation and file transcription with the pinned original model and recoverable failure.

**Architecture:** Add one catalog model and one text-only backend in the existing worker. Compile pinned portable C99 sources into a separate NDK library, and use existing setup, recording, transcript and queue paths.

**Tech stack:** Kotlin, Android JNI, C99, CMake, Android NDK r28, Gradle and the existing F-Droid build recipe.

**Spec:** [Approved Whistle CPU design](../specs/2026-12-12-whistle-cpu-design.md).

## Global constraints

- Work only in `.worktrees/whistle-cpu` from `16910cbf31dd69000f83b87bf24e4f1058ce1c24`. Local commits only. No binary, model or recording in Git.
- Only the exact source and weights in the design may be newly acquired. Use installed tools, no physical device or new emulator image.
- Keep user audio and committed text separate from failed or retried recognition. Defaults and existing dictation presentation are unchanged.

## Tasks and review focus

- [x] **Native boundary.** First regress ordinary EOS, cap, looping and tokenizer output limits. Import the C99 runtime's required source files with license and provenance under `app/src/main/cpp/whistle/`. Keep a status-bearing decode, bounded audio input, and native ownership in `whistle_jni.cpp` and the small native adapter. Compile `utterlane_whistle` separately. Verify with a standalone native fixture and the real pinned weights before considering the runtime qualified.
- [x] **Model and session implementation.** First exercise exact catalog routing and checksum checks, disjoint owned PCM for untimed output, bounded retry that never exposes one failed half, and persisted selection for a saved job. Update `asr/ModelCatalog.kt`, `RecognitionWorkerService.kt`, `RecognitionBackend.kt` and `RecognizerManager.kt`, plus the existing Settings and queued-file call sites as needed. Verify targeted regressions. Runtime confirmation of source retention, model lifecycle and plain output with automatic speaker preferences belongs to the delivery check.
- [x] **Local delivery.** Run the relevant unit and instrumented compilation tasks, `assembleDebug`, F-Droid recipe/packaging checks, and one representative available isolated Android batch. Check final tails, source retention, previous-model retry and worker loading; collect hashes and local receipts. Review the whole candidate and commit verified implementation milestones. Remaining validation limits are recorded in the [handoff](../../wrap-ups/handoffs/whistle-cpu.md).

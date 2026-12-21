# CrispASR engine decoupling feature handoff

**Verdict:** Build-time engine decoupling, versioned facade compatibility tests, README correction and developer/distribution documentation are complete and locally verified on `feat/crisp-engine-decoupling`; the candidate is ready for lead review and local integration. The CrispASR runtime remains bundled in the APK from the unchanged pinned sources, and no runtime engine downloading or swapping was introduced. No merge, push, release, tag or version bump was performed.

## Candidate and commits

Base: `2fd7f92cb5f69ee62c0a1dd0adf0c87648796fa4` (`main`, version 2.9.1 / 246).

- `09990725` — `feat(native): isolate CrispASR behind a versioned engine facade`
- The documentation and handoff commit follows this file and is reported as the final branch tip in the parent handoff message.

## Delivered architecture

- Added the app-owned public C ABI header `app/src/main/cpp/utterlane_engine.h` with API version 1.0 (`UTTERLANE_ENGINE_API_VERSION_MAJOR` 1, minor 0), runtime API version, identity and capability queries, compatibility checking, thread-local error reporting and opaque Parakeet, generic session, result, streaming-diarization and chunk handles.
- Required capability bits cover direct Parakeet, generic CrispASR session/backend selection and streaming Nemotron diarization. `crisp_jni_common.h` checks the API version and all required capabilities before every model open, and each facade open repeats the guard before calling upstream; mismatch fails with a clear error and never substitutes a model or backend.
- Added the adapter `app/src/main/cpp/utterlane_engine.cpp` as the only file that includes `parakeet.h`, `crispasr_session.h` or `nemotron3_diar.h`, calls upstream symbols (including `utterlane_n3d_*`), or defines the pinned `crispasr_open_params_v1` layout.
- Added the static `utterlane_engine` CMake target with private CrispASR include directories and a private dependency on `crispasr-lib`; `utterlane_crisp` links `utterlane_engine` and `log` and exposes only `app/src/main/cpp` includes to `crisp_jni.cpp` and `crisp_session_jni.cpp`.
- Preserved CPU-only open semantics, explicit backend selection such as `cohere_v2`, codec companion setup, progress callbacks, token/segment/word timestamps in centiseconds, bounded PCM inputs, result ownership, error messages and cleanup order for all three engine surfaces.
- Added `tools/tests/test_crisp_engine_facade.py` plus the fixture upstream under `tools/tests/crisp_engine_fake/`: C11 public-header smoke test, C++17 adapter compatibility suite against a fixture upstream implementation, compile check against prepared pinned headers, and static checks for CMake target isolation, JNI header/symbol isolation, facade-only `crispasr_open_params_v1` ownership and version/capability guards before opens.

## Documentation changes

- `README.md` line 52 now states that the CrispASR engine is bundled with the app and updated through app releases, while compatible models can be selected, downloaded, or imported separately when supported. It replaces the inaccurate claim that the engine can be independently updated without an app update.
- `docs/development.md` documents the build-time facade boundary, public contract, bundled pinning, compatibility checks, all three engine surfaces and the `python tools/run_python_tests.py` command.
- `docs/distribution/README.md` documents that the pinned engine stays bundled behind the facade, that engine updates ship with app releases and that host compatibility/static boundary tests run in the Python test command without a device or model.
- Checked README and docs for other independent-engine-update claims; none remain.

## Verification evidence

- `python tools/prepare_native.py` — exit 0; prepared CrispASR `c6f65f1146d8`, ggml `b2c04a757044`, c2pa-audio `e40329b83f16` and transcribe.cpp `ba949120d60f` in this worktree only.
- `python tools/build_sherpa.py --jobs 4` — exit 0; prepared `app/libs/sherpa-onnx-1.12.23.aar` from pinned sources.
- `python tools/run_python_tests.py` — exit 0; **77 tests passed**, including 6 new facade/static tests; pinned-header compile check ran because the source cache was prepared.
- `.\gradlew.bat --console=plain testDebugUnitTest assembleDebug` (with `ANDROID_HOME=C:\Users\33632\AppData\Local\Android\Sdk`) — final incremental run exit 0, **BUILD SUCCESSFUL**; **1377 unit tests, 0 failures, 0 errors, 0 skipped** from the XML test reports.
- First full test attempt failed 5 unrelated Windows history-temp deletion assertions and the second failed 2; those classes passed in isolation (47 tasks, BUILD SUCCESSFUL) and the third full run passed 1377/1377. The failing assertions left empty temporary directories and did not touch the native facade; no unrelated production code was changed.
- Debug APK: `C:\git\TranSlander\.worktrees\crisp-engine-decoupling\app\build\outputs\apk\debug\app-debug.apk`, 79,816,214 bytes, SHA-256 `f2bf1a7310dde7c3dbe56b3d61fc7f8d39528f88b28491ba9b2e22f12b515095`; `aapt dump badging` reports package `io.github.lrq3000.utterlane`, versionCode `246`, versionName `2.9.1`, sdk 26, target 36. The APK contains `lib/arm64-v8a/libutterlane_crisp.so`.
- Compile database `app/.cxx/.../compile_commands.json` confirms `crisp_jni.cpp` and `crisp_session_jni.cpp` compile with only `-I app/src/main/cpp`, while `utterlane_engine.cpp` alone has the CrispASR `src`, `include` and `ggml/src` include paths.
- Built `libutterlane_crisp.so` exports all six JNI entry points and packages the bundled runtime in the APK.
- `git diff --check` — exit 0 on the final tree.

## Journey, limits and open unknowns

- **Pass:** host C11/C++17 compatibility contract (version/capability checks, null/error handling, CPU-only params, explicit backend and codec path, progress callbacks, centisecond timestamps, speaker row ownership, close order and exception containment), pinned-header adapter compilation, static target and JNI isolation, Python regression suite, Android JVM unit suite and debug APK assembly.
- **Untested path:** on-device Android runtime model loading/transcription/diarization after the refactor was not run because emulator runtime QA belongs to a parallel worktree and no device was touched. Return trigger: an assigned device/emulator with supported GGUF fixtures for direct Parakeet, explicit `cohere_v2` session and Nemotron speaker streams.
- **Untested path:** release, bundle and F-Droid builds were not run on this branch per scope; only debug APK assembly and host/pinned-header checks were executed.
- **Known environment limit:** Windows full-suite history deletion tests were intermittently flaky on empty temporary directories before passing on rerun; no source outside the approved engine facade scope was modified.

## Notes

- The worktree keeps generated outputs under ignored `app/build`, `app/.cxx`, `.native-cache`, `transcribe-native/.cxx`, `transcribe-native/build`, `tools/sherpa-android/build` and the ignored sherpa AAR; the debug APK path and digest are recorded above for evidence preservation before any cleanup.
- No merge into `main`, push, tag, release, version bump or change to other worktrees or shared caches was performed.

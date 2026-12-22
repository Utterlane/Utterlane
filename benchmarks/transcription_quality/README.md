# Search-2026 transcription quality benchmark

`benchmark_search_2026.py` compares the transcription-quality fixes on the single `search-2026` post (`benchmarks/port19_blog/posts/search-2026/audio.mp3` and its reference transcript) as requested for the current evaluation round. Other posts in the corpus are intentionally excluded until the fixes and thresholds are chosen.

The script decodes the MP3 to 16 kHz mono signed 16-bit PCM with a caller-supplied FFmpeg, verifies the issue #4 Parakeet Ultra Q8_0 model SHA-256, loads the pinned CrispASR host DLL once, and mirrors the Kotlin `AudioSegmenter`, `WindowText` and `SeamReconciler` state machines. The JVM unit tests cover those state machines, and `tools/tests/test_transcription_quality_probe.py` checks the Python seam/segmenter mirror, scoring and diagnostic probe plan against the same synthetic contract without a model. By default the `precise` variant calls the direct Parakeet C API with env-selected local attention `(256, 256)` for one whole-file decode; with `--facade-all` it calls the app-owned `utterlane_engine` host facade instead so every variant shares one binary. `fix4_stream` always calls the app-owned facade host DLL with the incremental stream API. The diagnostic variants `stream_probe20` and `stream_probe30` use 20- and 30-second chunks with exactly 2 seconds of overlap; pass them through `--variants stream_probe20,stream_probe30` with `--facade-dll` (the default variant list is unchanged). The fake-upstream host test in `tools/tests/test_crisp_engine_facade.py` checks that the facade actually encodes those chunk lengths and shifts by the overlap without loading weights.

Run from the repository root with local paths:

```bash
python benchmarks/transcription_quality/benchmark_search_2026.py \
  --model qa-artifacts/parakeet-ultra-q8_0.gguf \
  --dll C:/UtterlaneScratch/engine-pin-c6f65f1/engine-bundle/crispasr.dll \
  --facade-dll C:/Users/33632/AppData/Local/Temp/opencode/tq-bench/host-build/build/Release/utterlane_host.dll \
  --facade-all \
  --ffmpeg C:/Users/33632/AppData/Local/hermes/tools/ffmpeg-9.0.1-win32-x64/bin/ffmpeg.exe \
  --output-dir qa-artifacts/transcription-quality/search-2026
```

`--facade-all` drives baseline, fix1, fix2, Precise and streaming through the same host facade DLL, so their inference timings are directly comparable even when that host build uses a different CPU instruction-set tier than the pinned prebuilt `crispasr.dll`. Build the host facade with `benchmarks/transcription_quality/host/CMakeLists.txt` against the prepared `.native-cache/crispasr` source:

```bash
cmake -S benchmarks/transcription_quality/host -B C:/Users/33632/AppData/Local/Temp/opencode/tq-bench/host-build/build \
  -A x64 -DCMAKE_BUILD_TYPE=Release
cmake --build C:/Users/33632/AppData/Local/Temp/opencode/tq-bench/host-build/build \
  --config Release --target utterlane_host -j 6
```

Reported metrics are normalized token WER and substitution/deletion/insertion counts, adjacent repeated tokens, lowercase words after terminal punctuation, transcript SHA-256, number of inference calls/windows or stream pushes, process CPU time for new/scheduled inference, model load, segmentation and assembly (`new_inference_cpu_s`, `schedule_inference_cpu_s`, `load_cpu_s`, `segmentation_cpu_s`, `variant_assembly_cpu_s`), wall-clock seconds for the same stages (`new_inference_s`, `schedule_inference_s`, `load_s`, `segmentation_s`, `variant_assembly_s`), and stream stable-sample, first-text wall and cumulative first-text CPU timestamps. The primary speed comparison is process CPU time measured with Python's `time.process_time()`, which sums user and system CPU time across this process's threads and excludes time spent waiting for host CPU while other applications, agents or virtual-machine guests run. Hardware CPU cycles are not collected by this Python harness; when a reliable external counter is available (for example `perf stat -e task-clock,cycles:u` around the same command on Linux, or an OS thread-cycle counter), record its exact command, scope and whether kernel time is included. The `summary.json` `timing_metric` field records the clock and limitation; `time.perf_counter()` wall values are kept as separately labelled latency observations and must not be used alone for computational speed rankings on a shared host. Repeat runs and report median and spread before treating a small difference as real. When `fix1_seam` follows `baseline`, or `fix1_2` follows `fix2_pause`, the second variant reuses the already decoded window schedule (`reused_decoded_schedule: true`, `new_inference_s: 0.0`, `new_inference_cpu_s: 0.0`, `new_calls: 0`) and only its seam/assembly cost is added.

Limits: this is a Windows x86-64 host measurement with four threads, not an Android phone latency or memory measurement. The pinned prebuilt `crispasr.dll` is the generic baseline CPU tier; the host facade build follows ggml's host-default ISA selection (AVX2 on the evaluation machine), so comparisons of CPU-time or wall-clock values must stay within one `--facade-all` run or explicitly record the engine tier and counter scope. Wall-clock fields include host scheduling delay and can be inflated by other jobs on the host; use process CPU time for speed comparisons and wall-clock time, real-time factor, first-text and stop-to-final latency for user-visible latency. A single run does not establish a small speed difference; repeated runs with median and spread are required. The Python segmenter mirror adds host CPU overhead to the segmentation column but is excluded from per-window inference time. The reference transcript is the author's corrected blog text, so punctuation and naming choices are editorial. The benchmark keeps raw outputs under the ignored `qa-artifacts/` tree; only scripts and the dated QA report belong in Git.

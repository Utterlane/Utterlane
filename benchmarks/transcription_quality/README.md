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

Reported metrics are normalized token WER and substitution/deletion/insertion counts, adjacent repeated tokens, lowercase words after terminal punctuation, transcript SHA-256, number of inference calls/windows or stream pushes, per-variant incremental `new_inference_s` and total `schedule_inference_s`, model load seconds, and stream stable-sample/first-text timestamps. When `fix1_seam` follows `baseline`, or `fix1_2` follows `fix2_pause`, the second variant reuses the already decoded window schedule (`reused_decoded_schedule: true`, `new_inference_s: 0.0`, `new_calls: 0`) and only its seam/assembly cost is added.

Limits: this is a Windows x86-64 host measurement with four threads, not an Android phone latency or memory measurement. The pinned prebuilt `crispasr.dll` is the generic baseline CPU tier; the host facade build follows ggml's host-default ISA selection (AVX2 on the evaluation machine), so absolute inference seconds must only be compared within one `--facade-all` run or explicitly labeled by engine tier. The Python segmenter mirror adds host overhead to the segmentation column but is excluded from per-window inference time. The reference transcript is the author's corrected blog text, so punctuation and naming choices are editorial. The benchmark keeps raw outputs under the ignored `qa-artifacts/` tree; only scripts and the dated QA report belong in Git.

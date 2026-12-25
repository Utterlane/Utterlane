# Standard transcription and speaker-labeling benchmark record

Every change to the transcription pipeline or the speaker-labeling pipeline must be benchmarked against the established previous path for **both accuracy and speed** before it is merged or enabled. Deterministic unit, JVM and Python tests protect ownership, bounds, cancellation, fallback and lifecycle, but they do not establish model accuracy or user-visible speed. Present the completed benchmark table and trade-off decision to the user for validation before merge or enablement.

Every transcription accuracy test and benchmark record must report the required transcription metrics in section 3 for the baseline and each candidate: **Edits / total tokens, Sub / Del / Ins, WER, Repeats, Case accuracy, Punctuation F1, Audio length, Calls count, Total CPU time, First-text audio time, and First-text CPU time**. Include **Peak RSS** when memory use is relevant or measured. Use total process or worker CPU time and audio-position time for all timing metrics; do not use host wall-clock elapsed time in accuracy tests or to rank candidates, because other applications, agents or virtual-machine guests sharing the host can distort wall-clock time without changing the work performed. If a live path needs a separate user-visible wall-clock latency observation, report it outside the accuracy metrics and label it explicitly as wall-clock latency.

This template is the standard structure for every new pipeline benchmark and QA record. Copy it into the dated QA report for the change, keep the same columns and units, and do not omit a metric because it is inconvenient. Report missing measurements as `not measured` with the reason and return trigger.

## 1. Candidate and decision

| Field | Value |
| --- | --- |
| Date and author | |
| Change summary / hypothesis | |
| Candidate branch and full commit SHA | |
| Base branch and full commit SHA | |
| Files or feature areas affected | |
| Decision question | Does this change improve accuracy or reliability enough to justify its total CPU time, memory or complexity cost? |
| Pre-agreed trade-off threshold or expected gain | For example: accept up to a 5% CPU-time cost for a 50% reduction in errors; reject a 1% CPU-time cost with no measurable accuracy gain |
| Required user validation | Pending / accepted / rejected / deferred, with date and rationale |

## 2. Reproducible setup

| Field | Value |
| --- | --- |
| Platform and host/device | OS, architecture, CPU/GPU, ABI, physical device or emulator, power/thermal state |
| Measurement conditions | Host/device load, plugged/battery, screen state, thermal state, run repetition count, and shared-host activity from other applications, agents or virtual-machine guests; host wall-clock time is not an accuracy-test timing metric |
| Speed measurement method | Process/worker CPU-time clock and scope for total CPU time and first-text CPU time (for example `GetProcessTimes`, `clock_gettime(CLOCK_PROCESS_CPUTIME_ID)`, Python `time.process_time()`, or Android process/thread CPU time), including whether helper processes and model load are included; audio-position clock for first-text audio time (sample index divided by sample rate); hardware CPU-counter command and scope (`cycles`, `task-clock`, retired instructions, kernel included or not) when available, otherwise `not measured` with reason |
| Model(s) | Catalog id, file name, file size, SHA-256, quantization, backend/runtime revision |
| Engine and decoding settings | Engine commit, CPU kernels/tier, thread count, local-attention span, chunk and overlap, beam/greedy, hotword settings |
| Audio corpus | File name, SHA-256, duration, sample rate, channels, language, speaker/noise/style notes |
| Reference data | Transcript SHA-256 and provenance; speaker reference/intervals SHA-256 and provenance; edit policy |
| Command(s) | Exact reproducible command or script path |
| Raw outputs | Directory and transcript/result hashes; keep private audio out of Git |

## 3. Transcription accuracy and speed results

Use one row per variant measured on the same audio, model and conditions. Include the previous path and each candidate. Every transcription accuracy test must use these columns and report every required metric; state `not measured` with the reason and return trigger where a value is unavailable. For streaming or live features include first-text audio time, first-text CPU time and stable-frontier evidence.

| Variant | Change description | Edits / total tokens | Sub / Del / Ins | WER % | Repeats | Case accuracy % | Punctuation F1 % | Audio length s | Calls count | Total CPU time s | First-text audio time s | First-text CPU time s | CPU cycles / instructions | Peak RSS | Verdict |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | --- |
| baseline | Previous path | | | | | | | | | | | | | | |
| candidate | New path | | | | | | | | | | | | | | |

**Required transcription metric definitions:**

- **Edits / total tokens:** report `edits / N`, where `edits = Sub + Del + Ins` and `N` is the total number of normalized reference tokens; report both raw integers, for example `31 / 967`. `WER % = edits / N * 100`.
- **Sub / Del / Ins:** substitution, deletion and insertion counts from the documented alignment of normalized reference and hypothesis tokens.
- **WER %:** word error rate, `(Sub + Del + Ins) / N * 100`.
- **Repeats:** count of adjacent repeated normalized token pairs in the hypothesis, with the repeated tokens or examples in raw outputs; report zero explicitly.
- **Case accuracy %:** percentage of scored tokens whose capitalization matches the reference under the documented scorer (`case-correct tokens / case-total tokens * 100`); record the scorer definition and counts.
- **Punctuation F1 %:** F1 over matched punctuation marks, with precision and recall computed against the reference punctuation and reported as a percentage; record the scorer counts (matched, reference and hypothesis marks).
- **Audio length s:** duration of the input audio in seconds, derived from decoded samples and sample rate or recorded container metadata with the source stated.
- **Calls count:** number of model or inference calls made for the variant; when a variant reuses previously decoded calls, report `new / total` and note the reuse.
- **Total CPU time s:** process or worker CPU time (user plus system time, summed across all participating threads and helper processes) for the complete measured run; record the clock, scope, included stages and whether model load is included. This is the primary speed metric.
- **First-text audio time s:** audio position in seconds from the start of the input at which the first non-empty text is emitted; for a batch path that emits only after consuming the whole input, report the audio length and state that the path is batch-only. For streaming paths also state whether the text is preview or committed.
- **First-text CPU time s:** cumulative process or worker CPU time from the start of the measured run until that first non-empty text is emitted, using the same clock and scope as total CPU time.
- **CPU cycles / instructions:** optional when a reliable hardware counter is available; record the counter tool, scope and whether kernel time is included, otherwise `not measured` with reason.
- **Peak RSS:** peak resident set size (or PSS on Android) in MiB during the measured run; include when memory use is relevant or measurable, otherwise `not measured` with reason.

**Metric and wall-clock rules:** Total CPU time is the primary speed metric. Repeat each variant, report median and spread (min-max or p95) for total CPU time, first-text CPU time and hardware cycle counts when available, and treat differences within run-to-run variance or shared-host interference as no demonstrated speed difference. Do not use host wall-clock elapsed time in accuracy-test tables, trade-off verdicts or speed comparisons; it includes scheduling and other applications, agents or virtual-machine guests on the shared host. If a live path also needs a user-visible wall-clock latency observation (time to first visible text, stop-to-final latency or real-time factor), report it in a separate, clearly labelled latency note outside the accuracy table and never use it to replace or override the required metrics.

**Derived trade-off:** report `delta_WER_percent = candidate - baseline`, relative error change, `speed_delta_percent = (candidate_total_cpu_s - baseline_total_cpu_s) / baseline_total_cpu_s * 100` using total CPU time (or the recorded hardware-cycle counter), and whether the accuracy gain justifies the cost. Report one-off host measurements as host measurements, never as phone latency or memory claims.

**Streaming-specific fields when applicable:** first non-empty update audio position (sample and seconds) and cumulative CPU time, first committed text audio position and cumulative CPU time, stable frontier at each update, number of pushes/windows, chunk seconds and overlap, held-back overlap, final tail behavior, maximum encoder frame history or bounded state, and any observed omissions, repeats or casing regressions. State explicitly that streaming still cannot eliminate every duplicate, missing or mis-capitalized boundary word.

## 4. Speaker-labeling accuracy and speed results

Use one row per variant measured on the same multi-speaker audio, model and conditions. Keep plain-text results available in the same record so label failures cannot hide transcription changes. Report the common timing and resource fields with the same CPU-time and audio-position rules as section 3.

| Variant | Change description | Matched words | Speaker-attribution accuracy % | Different-speaker words (rate %) | Unknown/unlabeled words (rate %) | Speaker error rate or DER % | DER miss / false alarm / confusion % | Boundary offset median / p95 ms | Speaker turns | Overlap attribution % | Audio length s | Calls count | Total CPU time s | First-label audio time s | First-label CPU time s | Labels-on tail CPU time s | Inference CPU cycles | Peak RSS | Verdict |
| --- | --- | ---: | ---: | ---: | ---: | ---: | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | --- |
| baseline | Previous path | | | | | | | | | | | | | | | | | | |
| candidate | New path | | | | | | | | | | | | | | | | | | |

**Speaker-labeling error definitions:**

- **Speaker-attribution accuracy:** matched reference words assigned the expected speaker divided by all matched reference words.
- **Different-speaker words / rate (speaker substitution):** matched words assigned to a different known speaker rather than the expected speaker; report the raw word count and percentage of matched words. This is the speaker-labeling analogue of a transcription substitution.
- **Unknown/unlabeled words / rate:** matched words with an unresolved `Unknown` label or withheld label; report the raw count and percentage. A label system that refuses to guess is safer than a wrong label, but a high rate still reduces usefulness.
- **Speaker error rate (SER) or diarization error rate (DER):** for reference speaker intervals, `(missed speech + false-alarm speech + speaker-confusion time) / total reference speech time`, with the three components reported separately when intervals are available. Do not substitute word-level accuracy for DER when reference intervals exist.
- **Boundary offset:** absolute difference between predicted and reference speaker-change times in milliseconds, reported as median and p95; also report speaker-turn count so over-segmentation is visible.
- **Overlap attribution:** percentage of reference overlapped-speech words or frames assigned to the correct speaker, or `withheld` when the product intentionally leaves overlapped speech unlabeled; report the corresponding unknown rate.
- **First-label and labels-on timing:** report first-label audio time (audio position in seconds at the first definite speaker label) and first-label CPU time (cumulative process or worker CPU time at that label) for live paths; report labels-on tail CPU time as additional process or worker CPU time from plain-text completion to final labels after Stop. Report label coverage of committed words as well as playback position. Keep any separate user-visible wall-clock latency observation outside the accuracy table and label it as wall-clock latency.
- **Speed and resources:** total process or worker CPU time and hardware CPU cycles when available are the speed comparison, with the counter tool, scope and whether helper processes and model load are included recorded. Report calls count, audio length, peak RSS/PSS and thermal/battery observations on a physical device when available. Label scheduling that yields to transcription must not be reported as label speed unless text latency is also unchanged.

## 5. Trade-off and validation

| Question | Answer |
| --- | --- |
| Accuracy verdict | Improved / unchanged / degraded / mixed, with exact numbers |
| Required metrics complete | Yes / no, with every missing metric, reason and return trigger |
| Speed metric and spread | Total CPU time and first-text or first-label CPU time where applicable, with median and spread; hardware CPU cycles when available; wall-clock latency kept outside the accuracy verdict |
| Speed and resource verdict | Faster / within threshold / slower / mixed, with exact numbers and the primary interference-resistant metric |
| Are all error-type changes within the agreed threshold? | |
| Is the change worth shipping? | Yes / no / defer, with the explicit accuracy-versus-speed rationale |
| User validation outcome | Accepted / rejected / deferred by the user, with date |
| Remaining limits and untested paths | Unavailable model/device/fixture, synthetic-only coverage, broader corpus gaps, thermal or memory gaps, and return triggers |
| Follow-up action | Keep, enable, keep opt-in/disabled, tune, revert or remeasure |

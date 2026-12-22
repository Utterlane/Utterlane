# Known issues

This file records Utterlane's verified user-visible limitations and the current mitigation direction. Agents must read it in full before starting work and update it when a known issue is fixed, reclassified, superseded, or newly verified. Keep entries concise and evidence-backed; link authoritative QA reports, tests, and commits instead of duplicating their details.

## Streaming seam errors and transcription methods

Streaming transcription must decide where one audio chunk ends and the next begins, and it cannot go back to revise text already emitted. Duplicated, missing, or mis-owned words at those seams are therefore unavoidable consequences of the current streaming architecture and cannot be eliminated completely by tuning alone. Non-streaming models such as Whisper and Cohere Transcribe 2 transcribe a whole recording at once and can review earlier audio and words while decoding, so they do not share this specific seam-ownership limitation.

Utterlane will provide two transcription methods:

1. **Standard streaming:** remains live and combines shared seam reconciliation with centered adaptive pause cuts. On `search-2026`, these fixes roughly halve word errors for about a 4.4% inference-time cost. They reduce seam errors substantially but do not eliminate them.
2. **Precise mode:** an opt-in, non-streamed path based on Utterlane Desktop's selective, adaptive second pass. The goal is to detect unsafe joins and reprocess only the affected audio spans, reusing the rest of the first pass. In the worst case, Precise can fall back to a full second pass over the whole recording. Desktop already performs receipt-backed local seam repair; the current Mobile candidate still runs an opt-in whole-recording local-attention retry, and selective span reuse remains the target refinement.

Cohere Transcribe 2 is implemented and will ship in the next release together with these transcription-quality fixes. See [docs/qa/transcription-quality-2026-12-22.md](docs/qa/transcription-quality-2026-12-22.md) for the `search-2026` benchmark and documented limits.

## Platform limitations

- Vanadium browser does not handle voice input results (browser bug, not fixable on our side).
- AOSP keyboard has no voice input support (use HeliBoard instead).

# Port19 narrated blog benchmark corpus

This directory contains four narrated blog posts and their reference transcripts from [Port19's website](https://port19.xyz), plus the original failing phone transcript reported in [Utterlane issue #4](https://github.com/Utterlane/Utterlane/issues/4). The corpus provides English long-form, single-speaker audio with author-written text for recognition accuracy, seam, capitalization, and long-recording regression benchmarks. It contains no models, app binaries, or derived PCM.

## License and attribution

The audio and written posts are by **Port19** and are licensed under [Creative Commons Attribution-ShareAlike 4.0 International (CC BY-SA 4.0)](https://creativecommons.org/licenses/by-sa/4.0/). Port19 offered the blog's audio and transcription pairs for Utterlane regression tests in a comment on 2026-12-19; the source repository is [port19x/port19.xyz](https://github.com/port19x/port19.xyz) at pinned commit `ea0f06abd868696dd5500551f93a962bc31ad1df`, whose `LICENSE` file is included byte for byte as [`LICENSE-CC-BY-SA-4.0.txt`](LICENSE-CC-BY-SA-4.0.txt). The offer is recorded in [issue #4 comment 7872306657](https://github.com/Utterlane/Utterlane/issues/4#issuecomment-7872306657).

This directory is a separate CC BY-SA 4.0 dataset and is not relicensed under Utterlane's root Apache-2.0 license. The audio files are unmodified copies of `content/tech/<post>/narrated.mp3` from the pinned source commit. The reference transcripts are adapted from the pinned post Markdown as described below; the share-alike license applies to those adaptations. The failing phone transcript is reproduced verbatim from Utterlane issue #4 and is not part of Port19's blog.

Attribution should credit Port19, link to the source post or [port19.xyz](https://port19.xyz), link to [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/), and indicate changes if reused.

## Contents

There are four posts totaling **25:24.17** of audio and **10,282,698 bytes** of MP3 data.

| Post ID | Published | Audio | Reference transcript | Additional transcript |
| --- | --- | --- | --- | --- |
| [`8bitdo-pro3`](https://port19.xyz/tech/8bitdo-pro3/) | 2026-08-22 | [`audio.mp3`](posts/8bitdo-pro3/audio.mp3), 2:35.42, 466,784 bytes | [`transcript.txt`](posts/8bitdo-pro3/transcript.txt) | — |
| [`defender-dominance-ani-cli-2027`](https://port19.xyz/tech/defender-dominance-ani-cli-2027/) | 2026-12-12 | [`audio.mp3`](posts/defender-dominance-ani-cli-2027/audio.mp3), 11:09.12, 5,353,518 bytes | [`transcript.txt`](posts/defender-dominance-ani-cli-2027/transcript.txt) | [`buggy-phone-transcript.txt`](posts/defender-dominance-ani-cli-2027/buggy-phone-transcript.txt), original Utterlane v2.5.2 phone output |
| [`search-2026`](https://port19.xyz/tech/search-2026/) | 2026-09-11 | [`audio.mp3`](posts/search-2026/audio.mp3), 4:22.40, 3,150,188 bytes | [`transcript.txt`](posts/search-2026/transcript.txt) | — |
| [`voice-ai`](https://port19.xyz/tech/voice-ai/) | 2026-11-10 | [`audio.mp3`](posts/voice-ai/audio.mp3), 7:17.23, 1,312,208 bytes | [`transcript.txt`](posts/voice-ai/transcript.txt) | — |

## Layout

```text
benchmarks/port19_blog/
├── .gitattributes
├── LICENSE-CC-BY-SA-4.0.txt
├── README.md
├── manifest.json
├── validate.py
└── posts/
    ├── 8bitdo-pro3/
    │   ├── audio.mp3
    │   └── transcript.txt
    ├── defender-dominance-ani-cli-2027/
    │   ├── audio.mp3
    │   ├── buggy-phone-transcript.txt
    │   └── transcript.txt
    ├── search-2026/
    │   ├── audio.mp3
    │   └── transcript.txt
    └── voice-ai/
        ├── audio.mp3
        └── transcript.txt
```

`manifest.json` is the machine-readable index. For each post it records the title, publication date, page URL, pinned source Markdown path and SHA-256, source audio path and URL, local audio byte count/SHA-256/duration/sample rate/channel count, reference transcript byte count/SHA-256/notes, and any additional transcripts. It also records the author, source repository and commit, license offer, retrieval date, and a description of the changes made to the source material. Additional transcripts have an explicit `kind`; the original phone output uses `"kind": "failing-output"` so tooling cannot mistake it for a reference.

## Transcript provenance and normalization

Each `transcript.txt` is a plain UTF-8 text reference with LF line endings, one physical line per heading or paragraph, and a final newline. Body text is converted from the pinned Markdown source: front matter and HTML are removed, `<audio>` and `<figure>` blocks are removed, image Markdown is removed, Markdown links are replaced by their link text, Markdown headings become standalone lines ending in a period, and each Markdown paragraph is reflowed onto one line. Image captions, fenced code blocks, and opening italic editorial notes are omitted because the recordings do not narrate them.

The written posts omit the spoken title and publication credits that appear at the start of some recordings. Those audible header lines are included in `transcript.txt` and listed in `manifest.json` under `transcript.narration_header`:

| Post ID | Spoken title and header in the reference |
| --- | --- |
| `8bitdo-pro3` | `8BitDo Pro 3 Controller Review.` / `First published 2026, August 22nd. Written and narrated by Port19.` |
| `defender-dominance-ani-cli-2027` | `Defender Dominance and ani-cli in 2027.` / `First published December 12, 2026. Written and narrated by Port19.` |
| `search-2026` | `Review of Current Search.` / `Recorded on September 11th, 2026. Written and narrated by Port19.` |
| `voice-ai` | `The Tragedy of Voice Mode.` |

The `voice-ai` recording starts with the spoken title and continues directly into the article; it has no date or narrator credit line. The `search-2026` recording omits the opening italic editorial note, both figure captions, and the fenced prompt block. The `8bitdo-pro3` recording omits both figure captions.

Spoken header lines and the list of non-narrated source elements were checked against the recordings with the local CrispASR `0.8.55` CLI using the existing Parakeet Ultra Q8_0 model. The body text remains the author-written reference rather than an independent verbatim transcription, so punctuation, capitalization, and minor wording reflect the published post. The `defender-dominance-ani-cli-2027` reference matches the normalized token sequence of the issue #4 benchkit reference (`974` tokens) and keeps the clearer one-paragraph-per-line formatting.

The file [`posts/defender-dominance-ani-cli-2027/buggy-phone-transcript.txt`](posts/defender-dominance-ani-cli-2027/buggy-phone-transcript.txt) is copied verbatim from the initial transcript code block in Utterlane issue #4. It is the uncorrected output reported by the phone user on Moondream Parakeet Ultra Q8_0, Utterlane v2.5.2, and a Motorola Edge 50 Pro with 12 GB RAM. It is a failing baseline for issue #4, not a reference transcript.

## Using the corpus

The source audio files are original MP3 copies. For recognition benchmarks, decode each `audio.mp3` to 16 kHz mono PCM with the same decoder and settings across compared systems; MP3 decoding and resampling can move seam positions and change durations slightly. The manifest's `duration_seconds` values come from Chromium `decodeAudioData` and are metadata, not a replacement for decoding the file with the target pipeline.

Use `transcript.txt` as the reference for each post and preserve repeated words, punctuation, and casing in candidate output when measuring accuracy. Use `buggy-phone-transcript.txt` only as the historical failing output for the issue #4 reproduction. The audio files are never modified by the validator, and the suite does not include model weights or Android dependencies.

To validate the complete corpus from the repository root:

```console
python benchmarks/port19_blog/validate.py
```

The validator checks the manifest schema, CC BY-SA 4.0 license and attribution fields, source URLs and commit pins, MP3 file signatures, byte counts and SHA-256 digests, UTF-8 and LF transcript formatting, narration headers, paragraph breaks, separation of the failing transcript from reference transcripts, and that no unlisted files or symlinks exist under `posts/`. It requires only Python's standard library and does not use the network.

The same checks run in CI through [`tools/tests/test_port19_benchmark.py`](../../tools/tests/test_port19_benchmark.py), which is discovered by `python tools/run_python_tests.py`.

## Limits

This is a four-post, one-speaker, English corpus with about 25 minutes of audio and no independent word-level forced alignment. The references are the author's written posts adapted for spoken headers as documented above; they are useful regression inputs, not a controlled multi-speaker or multilingual evaluation. The audio contains natural recording variation, and the `search-2026` and `voice-ai` MP3s are encoded at a 16 kHz sample rate while `defender-dominance-ani-cli-2027` is 48 kHz and `8bitdo-pro3` is 16 kHz, so a shared decode path should be explicit when comparing results.

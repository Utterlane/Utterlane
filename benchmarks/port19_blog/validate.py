#!/usr/bin/env python3
"""Validate the Port19 narrated-blog benchmark corpus without network or Android tools."""
from __future__ import annotations

import argparse
import datetime as dt
import hashlib
import json
import math
import re
import sys
from pathlib import Path
from typing import Any

ROOT = Path(__file__).resolve().parent
HEX64 = re.compile(r"^[0-9a-f]{64}$")
HEX40 = re.compile(r"^[0-9a-f]{40}$")
SLUG = re.compile(r"^[a-z0-9]+(?:-[a-z0-9]+)*$")


class ValidationError(ValueError):
    """Raised when the corpus manifest or an artifact fails validation."""


def fail(message: str) -> None:
    raise ValidationError(message)


def expect(condition: bool, message: str) -> None:
    if not condition:
        fail(message)


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def _require_dict(value: Any, label: str) -> dict[str, Any]:
    expect(isinstance(value, dict), f"{label} must be an object")
    return value


def _require_str(value: Any, label: str) -> str:
    expect(isinstance(value, str) and bool(value.strip()), f"{label} must be a non-empty string")
    return value


def _relative(root: Path, value: Any, label: str) -> Path:
    rel = _require_str(value, label)
    expect("\\" not in rel, f"{label} must use forward slashes")
    candidate = Path(rel)
    expect(not candidate.is_absolute(), f"{label} must be relative")
    expect(candidate.as_posix() == rel, f"{label} must be a canonical relative path")
    expect(".." not in candidate.parts, f"{label} must stay inside the corpus")
    resolved = (root / candidate).resolve()
    try:
        resolved.relative_to(root)
    except ValueError:
        fail(f"{label} escapes the corpus root")
    expect(not resolved.is_symlink(), f"{label} must not be a symlink")
    return resolved


def _file(root: Path, rel: Any, label: str, expected_bytes: Any = None,
          expected_sha256: Any = None) -> tuple[Path, int, str]:
    path = _relative(root, rel, label)
    expect(path.is_file(), f"{label} does not exist: {rel}")
    size = path.stat().st_size
    digest = sha256(path)
    if expected_bytes is not None:
        expect(isinstance(expected_bytes, int) and not isinstance(expected_bytes, bool),
               f"{label}.bytes must be an integer")
        expect(size == expected_bytes, f"{label} size mismatch: expected {expected_bytes}, found {size}")
    if expected_sha256 is not None:
        _require_str(expected_sha256, f"{label}.sha256")
        expect(HEX64.fullmatch(expected_sha256) is not None,
               f"{label}.sha256 must be 64 lowercase hex characters")
        expect(digest == expected_sha256,
               f"{label} SHA-256 mismatch: expected {expected_sha256}, found {digest}")
    return path, size, digest


def _read_text(path: Path, label: str) -> str:
    expect(path.suffix == ".txt", f"{label} must be a .txt file: {path.name}")
    try:
        data = path.read_bytes()
    except OSError as error:
        fail(f"{label} cannot be read: {error}")
    try:
        text = data.decode("utf-8")
    except UnicodeDecodeError as error:
        fail(f"{label} is not valid UTF-8: {error}")
    expect(text.strip() != "", f"{label} must not be empty")
    expect("\x00" not in text, f"{label} must not contain NUL bytes")
    expect("\r" not in text, f"{label} must use LF line endings")
    expect(text.endswith("\n"), f"{label} must end with a newline")
    expect(not any(line.endswith((" ", "\t")) for line in text.splitlines()),
           f"{label} must not have trailing spaces")
    lowered = text.lower()
    expect("<audio" not in lowered and "<figure" not in lowered,
           f"{label} must not contain raw HTML media or figure markup")
    expect("```" not in text, f"{label} must not contain Markdown fences")
    expect("](" not in text, f"{label} must not contain Markdown links")
    expect(not any(line.lstrip().startswith("#") for line in text.splitlines()),
           f"{label} must not contain Markdown headings")
    expect("\\" not in text, f"{label} must not contain Markdown hard-break backslashes")
    return text


def load_manifest(root: Path = ROOT) -> dict[str, Any]:
    path = root / "manifest.json"
    expect(path.is_file(), f"manifest.json is missing at {path}")
    try:
        manifest = json.loads(path.read_text(encoding="utf-8"))
    except json.JSONDecodeError as error:
        fail(f"manifest.json is not valid JSON: {error}")
    return _require_dict(manifest, "manifest")


def validate(root: Path | str = ROOT, manifest: dict[str, Any] | None = None) -> dict[str, Any]:
    root = Path(root).resolve()
    data = _require_dict(manifest, "manifest") if manifest is not None else load_manifest(root)
    expect(data.get("schema") == 1, "manifest.schema must be 1")
    name = _require_str(data.get("name"), "manifest.name")
    _require_str(data.get("description"), "manifest.description")

    license_info = _require_dict(data.get("license"), "manifest.license")
    expect(license_info.get("spdx") == "CC-BY-SA-4.0",
           "manifest.license.spdx must be CC-BY-SA-4.0")
    expect(_require_str(license_info.get("url"), "manifest.license.url")
           == "https://creativecommons.org/licenses/by-sa/4.0/",
           "manifest.license.url is unexpected")
    license_path, _, _ = _file(root, license_info.get("file"), "manifest.license",
                               expected_sha256=license_info.get("sha256"))
    expect(license_path.read_text(encoding="utf-8").startswith("Attribution-ShareAlike 4.0 International"),
           "license file does not contain the CC BY-SA 4.0 legal code")

    attribution = _require_dict(data.get("attribution"), "manifest.attribution")
    for key in ("author", "site", "source_repository", "source_commit", "license_offer",
                "offered_on", "retrieved_on", "changes"):
        _require_str(attribution.get(key), f"manifest.attribution.{key}")
    expect(HEX40.fullmatch(attribution["source_commit"]) is not None,
           "attribution.source_commit must be a full 40-character commit hash")
    expect(attribution["author"] == "Port19", "attribution.author must credit Port19")
    expect(attribution["license_offer"].startswith("https://github.com/Utterlane/Utterlane/issues/4#"),
           "attribution.license_offer must link the issue #4 offer")
    for key in ("offered_on", "retrieved_on"):
        try:
            dt.date.fromisoformat(attribution[key])
        except ValueError:
            fail(f"attribution.{key} must be an ISO date")

    posts = data.get("posts")
    expect(isinstance(posts, list) and bool(posts), "manifest.posts must be a non-empty list")
    seen_ids: set[str] = set()
    listed_post_files: set[str] = set()
    total_audio_bytes = 0
    total_duration = 0.0
    transcript_count = 0
    additional_count = 0
    ids: list[str] = []

    for index, raw in enumerate(posts):
        label = f"posts[{index}]"
        post = _require_dict(raw, label)
        slug = _require_str(post.get("id"), f"{label}.id")
        expect(SLUG.fullmatch(slug) is not None, f"{label}.id must be a lowercase slug")
        expect(slug not in seen_ids, f"duplicate post id: {slug}")
        seen_ids.add(slug)
        ids.append(slug)
        _require_str(post.get("title"), f"{slug}.title")
        try:
            dt.date.fromisoformat(_require_str(post.get("published"), f"{slug}.published"))
        except ValueError:
            fail(f"{slug}.published must be an ISO date")
        expect(_require_str(post.get("url"), f"{slug}.url").startswith("https://port19.xyz/"),
               f"{slug}.url must point to port19.xyz")
        _require_str(post.get("language"), f"{slug}.language")

        source = _require_dict(post.get("source"), f"{slug}.source")
        for key in ("markdown_path", "markdown_url", "markdown_sha256", "audio_path", "audio_url"):
            _require_str(source.get(key), f"{slug}.source.{key}")
        expect(HEX64.fullmatch(source["markdown_sha256"]) is not None,
               f"{slug}.source.markdown_sha256 must be 64 lowercase hex characters")
        expect(source["markdown_path"].startswith("content/")
               and source["markdown_path"].endswith("/index.md"),
               f"{slug}.source.markdown_path is unexpected")
        expect(source["audio_path"].startswith("content/")
               and source["audio_path"].endswith("/narrated.mp3"),
               f"{slug}.source.audio_path is unexpected")
        expect(attribution["source_commit"] in source["markdown_url"]
               and source["markdown_path"] in source["markdown_url"],
               f"{slug}.source.markdown_url must pin source_commit and markdown_path")
        expect(attribution["source_commit"] in source["audio_url"]
               and source["audio_path"] in source["audio_url"],
               f"{slug}.source.audio_url must pin source_commit and audio_path")

        audio = _require_dict(post.get("audio"), f"{slug}.audio")
        expect(audio.get("format") == "mp3", f"{slug}.audio.format must be mp3")
        expect(isinstance(audio.get("bytes"), int) and not isinstance(audio.get("bytes"), bool)
               and audio["bytes"] > 0, f"{slug}.audio.bytes must be a positive integer")
        expect(isinstance(audio.get("sample_rate_hz"), int) and audio["sample_rate_hz"] > 0,
               f"{slug}.audio.sample_rate_hz must be a positive integer")
        expect(isinstance(audio.get("channels"), int) and audio["channels"] > 0,
               f"{slug}.audio.channels must be a positive integer")
        duration = audio.get("duration_seconds")
        expect(isinstance(duration, (int, float)) and not isinstance(duration, bool)
               and math.isfinite(duration) and duration > 0,
               f"{slug}.audio.duration_seconds must be positive")
        expect(str(audio.get("path")).startswith(f"posts/{slug}/"),
               f"{slug}.audio.path must live under posts/{slug}/")
        audio_path, audio_size, _ = _file(root, audio.get("path"), f"{slug}.audio",
                                          expected_bytes=audio["bytes"],
                                          expected_sha256=audio.get("sha256"))
        head = audio_path.read_bytes()[:3]
        expect(head == b"ID3" or (len(head) >= 2 and head[0] == 0xFF and (head[1] & 0xE0) == 0xE0),
               f"{slug}.audio is not an MP3 file")
        listed_post_files.add(str(audio["path"]))

        transcript = _require_dict(post.get("transcript"), f"{slug}.transcript")
        expect(transcript.get("kind") == "reference", f"{slug}.transcript.kind must be reference")
        expect(_require_str(transcript.get("language"), f"{slug}.transcript.language") == post["language"],
               f"{slug}.transcript.language must match the post language")
        _require_str(transcript.get("notes"), f"{slug}.transcript.notes")
        narration_header = transcript.get("narration_header")
        expect(isinstance(narration_header, list) and bool(narration_header)
               and all(isinstance(line, str) and line.strip() for line in narration_header),
               f"{slug}.transcript.narration_header must be a non-empty list of strings")
        expect(str(transcript.get("path")).startswith(f"posts/{slug}/"),
               f"{slug}.transcript.path must live under posts/{slug}/")
        transcript_path, _, _ = _file(root, transcript.get("path"), f"{slug}.transcript",
                                      expected_bytes=transcript.get("bytes"),
                                      expected_sha256=transcript.get("sha256"))
        text = _read_text(transcript_path, f"{slug}.transcript")
        expect(text.startswith("\n".join(narration_header) + "\n"),
               f"{slug}.transcript must start with its spoken narration header")
        expect(text.count("\n\n") >= 2, f"{slug}.transcript must preserve paragraph breaks")
        listed_post_files.add(str(transcript["path"]))
        transcript_count += 1

        extras = post.get("additional_transcripts", [])
        expect(isinstance(extras, list), f"{slug}.additional_transcripts must be a list")
        seen_extra: set[str] = set()
        for extra_index, raw_extra in enumerate(extras):
            extra_label = f"{slug}.additional_transcripts[{extra_index}]"
            extra = _require_dict(raw_extra, extra_label)
            extra_id = _require_str(extra.get("id"), f"{extra_label}.id")
            expect(SLUG.fullmatch(extra_id) is not None and extra_id not in seen_extra,
                   f"{extra_label}.id must be unique and slug-shaped")
            seen_extra.add(extra_id)
            expect(extra.get("kind") == "failing-output", f"{extra_label}.kind must be failing-output")
            expect(extra.get("path") != transcript.get("path"),
                   f"{extra_label} must not replace the reference transcript")
            for key in ("source", "description", "model", "app_version", "device"):
                _require_str(extra.get(key), f"{extra_label}.{key}")
            expect(str(extra.get("path")).startswith(f"posts/{slug}/"),
                   f"{extra_label}.path must live under posts/{slug}/")
            extra_path, _, _ = _file(root, extra.get("path"), extra_label,
                                     expected_bytes=extra.get("bytes"),
                                     expected_sha256=extra.get("sha256"))
            _read_text(extra_path, extra_label)
            listed_post_files.add(str(extra["path"]))
            additional_count += 1

        total_audio_bytes += audio_size
        total_duration += float(duration)

    posts_root = (root / "posts").resolve()
    expect(posts_root.is_dir(), "posts directory is missing")
    actual_post_dirs = {path.name for path in posts_root.iterdir() if path.is_dir()}
    expect(actual_post_dirs == seen_ids,
           f"posts directories do not match manifest IDs: found {sorted(actual_post_dirs)}, expected {sorted(seen_ids)}")
    actual_post_files = {path.relative_to(root).as_posix()
                         for path in posts_root.rglob("*") if path.is_file()}
    expect(actual_post_files == listed_post_files,
           "unlisted or missing files under posts/: "
           f"unlisted={sorted(actual_post_files - listed_post_files)}, "
           f"missing={sorted(listed_post_files - actual_post_files)}")
    for path in root.rglob("*"):
        expect(not path.is_symlink(), f"symlinks are not allowed in the corpus: {path}")

    return {
        "name": name,
        "posts": len(posts),
        "transcripts": transcript_count,
        "additional_transcripts": additional_count,
        "audio_files": len(posts),
        "audio_bytes": total_audio_bytes,
        "duration_seconds": round(total_duration, 2),
        "ids": sorted(ids),
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("root", nargs="?", type=Path, default=ROOT,
                        help="benchmark corpus root containing manifest.json")
    args = parser.parse_args(argv)
    try:
        report = validate(args.root)
    except ValidationError as error:
        print(f"invalid Port19 benchmark corpus: {error}", file=sys.stderr)
        return 1
    print(
        f"Port19 narrated blog benchmark: {report['posts']} posts, "
        f"{report['transcripts']} reference transcripts, "
        f"{report['additional_transcripts']} failing transcript, "
        f"{report['duration_seconds']:.2f} s audio, {report['audio_bytes']} bytes; "
        "all checksums and metadata valid"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

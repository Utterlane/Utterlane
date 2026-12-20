"""Stage pinned offline speech inputs through an already claimed, disposable prototype guest transport."""

import hashlib
import re
from pathlib import Path


PACKAGE = "io.github.lrq3000.utterlane.assistantpoc"
FIXTURES = (
    ("assistant-call-fixture.wav", "cache/assistant-call-fixture.wav", 61966, "c00b5f04463b719f0c95d32801090e85c7a8d28f4ade08188120c20323ec6e27"),
    ("assistant-transcribe-fixture.wav", "cache/assistant-transcribe-fixture.wav", 96206, "0cfa553b951bf1a1872c7c2f8d22c3348f123018cbac99e2f2c9a0b8a7b0c903"),
    ("parakeet-ultra-q8_0.gguf", "files/models/parakeet-ultra-q8_0/model.gguf", 674342400, "ebf1186c3dc7e77f71877a5380a73e39d5c0aaf5cb55e65e56b077b1b2aacef1"),
)


def stage_fixtures(wav_dir: Path, model_dir: Path, remote: str, *, push, shell, record):
    """The owner supplies serial-scoped push/shell and a durable receipt writer. The remote directory must be fresh and shell-private."""
    if not re.fullmatch(r"/data/local/tmp/[A-Za-z0-9_-]+", remote):
        raise ValueError("Invalid guest staging directory")
    for filename, destination, length, digest in FIXTURES:
        source = (wav_dir if filename.endswith(".wav") else model_dir) / filename
        expected = {"bytes": length, "sha256": digest}

        def verify(stage, size, checksum):
            observed = {"bytes": size, "sha256": checksum}
            record(filename, stage, expected, observed)
            if observed != expected:
                raise ValueError(f"{filename} {stage}: expected {expected}, observed {observed}")

        def readback(stage, path, prefix=""):
            size = shell(f"{prefix}stat -c %s {path}").strip()
            checksum = shell(f"{prefix}sha256sum {path}").split()
            verify(stage, int(size) if size.isdecimal() else size, checksum[0] if checksum else "")

        with source.open("rb") as stream:
            verify("host", source.stat().st_size, hashlib.file_digest(stream, "sha256").hexdigest())
        staged = f"{remote}/{filename}"
        private = f"run-as {PACKAGE} "
        partial = destination + ".part"
        shell(f"test ! -e {staged} && {private}mkdir -p {destination.rsplit('/', 1)[0]}")
        shell(f"{private}sh -c 'test ! -e {destination} && test ! -e {partial}'")
        # ADB sync transports binary data; only the guest shell opens the staging file. No model bytes pass through host shell stdin.
        push(source, staged)
        readback("sync", staged)
        shell(f"cat {staged} | {private}sh -c 'umask 077; cat > {partial}'")
        readback("private", partial, private)
        shell(f"{private}mv {partial} {destination}")
        readback("installed", destination, private)

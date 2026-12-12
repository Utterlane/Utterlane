"""Generate the speech input for the Whistle smoke and Android instrumentation tests."""

import argparse
import array
import subprocess
import sys
import wave
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
RATE = 16000


def pcm_from_wav(path):
    with wave.open(str(path), "rb") as source:
        if source.getnchannels() != 1 or source.getsampwidth() != 2:
            raise ValueError(f"{path} must be 16-bit mono PCM")
        rate = source.getframerate()
        samples = array.array("h", source.readframes(source.getnframes()))
    if sys.byteorder == "big":
        samples.byteswap()
    if rate != RATE:
        resampled = array.array("h")
        for i in range(len(samples) * RATE // rate):
            left, fraction = divmod(i * rate, RATE)
            right = min(left + 1, len(samples) - 1)
            resampled.append((samples[left] * (RATE - fraction) + samples[right] * fraction) // RATE)
        samples = resampled
    if sys.byteorder == "big":
        samples.byteswap()
    return samples.tobytes()


def synthesize(output, espeak, stem, voice, speed, text):
    wav = output / f"{stem}.wav"
    subprocess.run([espeak, "-v", voice, "-s", str(speed), "-w", str(wav), text], check=True)
    return pcm_from_wav(wav)


def main(output, espeak):
    output.mkdir(parents=True, exist_ok=False)
    alice = pcm_from_wav(ROOT / "app/src/main/assets/onboarding/alice_wonderland_excerpt.wav")
    short = synthesize(output, espeak, "short", "en-us", 135, "The small blue bicycle is next to the window.")
    french = synthesize(output, espeak, "fr2", "fr-fr", 150, "Bonjour. Nous sommes à Paris. Le café est fermé.")
    dense = synthesize(output, espeak, "dense", "en-us", 171,
                       "The farmer went to the market early in the morning. She bought apples, fresh bread and a basket of pears. The last thing she carried home was a bright green umbrella.")
    repeated = synthesize(output, espeak, "repeated-words", "en-us", 150,
                          "Blue, blue, blue, blue, blue, blue, blue, blue.")
    for stem, pcm in [("alice", alice), ("short", short), ("fr2", french), ("dense", dense), ("repeated-words", repeated)]:
        (output / f"{stem}.pcm").write_bytes(pcm)
    # One-second gaps allow the normal segmenter to keep the separate languages apart.
    silence = bytes(RATE * 2)
    with wave.open(str(output / "multilingual.wav"), "wb") as result:
        result.setparams((1, 2, RATE, 0, "NONE", "not compressed"))
        result.writeframes(silence.join([short, alice, alice, alice, french, short]))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, required=True, help="Fresh fixture directory")
    parser.add_argument("--espeak", default="espeak-ng", help="Path to installed eSpeak NG")
    args = parser.parse_args()
    main(args.out, args.espeak)

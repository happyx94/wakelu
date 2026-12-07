#!/usr/bin/env python3
"""Build the three Wakelu tones: synthesize -> art/tones/<name>_master.wav (16-bit) -> OGG Vorbis q5 into
app/src/main/res/raw/tone_<name>.ogg. Then run art/tools/measure_tones.py. Nothing is ever played.

Run from the repo root:  python3 art/tools/build_tones.py   (needs numpy, scipy and ffmpeg)
"""
import pathlib, subprocess, sys, wave
import numpy as np
sys.path.insert(0, str(pathlib.Path(__file__).parent))
from tone_lib import SR
import tones

ROOT = pathlib.Path(__file__).resolve().parents[2]
RAW = ROOT / "app/src/main/res/raw"
OUT = ROOT / "art/tones"
TITLES = {"wakelu": "Wakelu", "chime": "Chime", "pulse": "Pulse"}


def write_wav16(path, x):
    pcm = np.clip(np.round(x * 32767), -32768, 32767).astype("<i2")
    with wave.open(str(path), "wb") as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(SR)
        w.writeframes(pcm.tobytes())


def encode(master, ogg, title):
    cmd = ["ffmpeg", "-hide_banner", "-loglevel", "error", "-y", "-i", str(master), "-map_metadata", "-1",
           "-c:a", "libvorbis", "-q:a", "5", "-ar", str(SR), "-ac", "1",
           "-metadata", f"title={title}", "-metadata", "artist=Lu Labs",
           "-metadata", "copyright=Lu Labs - original synthesis", "-fflags", "+bitexact", str(ogg)]
    subprocess.run(cmd, check=True)


def decoded_peak_dbfs(ogg):
    raw = subprocess.run(["ffmpeg", "-v", "error", "-i", str(ogg), "-f", "f32le", "-ac", "1", "-"],
                         capture_output=True, check=True).stdout
    return float(20 * np.log10(np.max(np.abs(np.frombuffer(raw, "<f4")))))


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    built = {"wakelu": tones.wakelu(), "chime": tones.chime(), "pulse": tones.pulse()}
    for name, x in built.items():
        assert x.ndim == 1 and np.all(np.isfinite(x)), name
        master = OUT / f"{name}_master.wav"
        # exactly one file per base name in res/raw
        for old in RAW.glob(f"tone_{name}.*"):
            old.unlink()
        ogg = RAW / f"tone_{name}.ogg"
        # Vorbis overshoots a little; calibrate so the DECODED peak lands at -1.0 dBFS (+-0.1)
        for _ in range(4):
            write_wav16(master, x)
            encode(master, ogg, TITLES[name])
            pk = decoded_peak_dbfs(ogg)
            if abs(pk + 1.0) <= 0.1:
                break
            x = x * 10 ** ((-1.0 - pk) / 20)
        print(f"  decoded peak {pk:.2f} dBFS, master peak {20 * np.log10(np.max(np.abs(x))):.2f} dBFS")
        print(f"{name}: {len(x)} samples ({len(x) / SR:.3f} s) -> {RAW / f'tone_{name}.ogg'}")


if __name__ == "__main__":
    main()

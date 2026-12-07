#!/usr/bin/env python3
"""Measure the shipped Wakelu tones (the OGG files in res/raw, decoded back with ffmpeg) and their 16-bit masters.
Writes art/tones/measurements.json, art/tones/<name>_spectrogram.png and prints a Markdown table.

Seam metrics (loop = the file played twice back to back, as MediaPlayer.setLooping does):
  seam_delta      |x[last] - x[first]|, next to the loop's median and 99.9th-percentile |x[n+1]-x[n]|
  click_ratio     max |2nd difference| within +-2 ms of the seam / 99.9th pct of |2nd difference| over the loop
  hf_ratio        RMS above 6 kHz in a 10 ms window on the seam / median of the same over all windows
  codec_seam      decoded-OGG error vs master in the +-5 ms window across the seam, vs the codec's p99.9 error
Values near or below 1 (ratios) / very low (dB) mean the seam is indistinguishable from any other point.
"""
import json, pathlib, subprocess, wave
import numpy as np
from scipy import signal
import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt

ROOT = pathlib.Path(__file__).resolve().parents[2]
RAW = ROOT / "app/src/main/res/raw"
OUT = ROOT / "art/tones"
SR = 48000


def db(v):
    return float(20 * np.log10(max(v, 1e-12)))


def decode(path):
    probe = subprocess.run(["ffprobe", "-v", "error", "-show_entries", "stream=codec_name,sample_rate,channels",
                            "-of", "json", str(path)], capture_output=True, text=True, check=True)
    st = json.loads(probe.stdout)["streams"][0]
    raw = subprocess.run(["ffmpeg", "-v", "error", "-i", str(path), "-f", "f32le", "-ac", "1", "-"],
                         capture_output=True, check=True).stdout
    return np.frombuffer(raw, "<f4").astype(np.float64), st


def read_wav(path):
    with wave.open(str(path)) as w:
        return np.frombuffer(w.readframes(w.getnframes()), "<i2").astype(np.float64) / 32768.0


def seam(x):
    d1 = np.abs(np.diff(np.concatenate([x, x[:1]])))
    lp = np.concatenate([x, x])                      # two passes; seam at index n
    n = len(x)
    d2 = np.abs(np.diff(lp, 2))
    w2 = int(0.002 * SR)
    click = float(np.max(d2[n - w2 - 1:n + w2 - 1]) / (np.percentile(d2[:n], 99.9) + 1e-12))
    sos = signal.butter(4, 6000, btype="high", fs=SR, output="sos")
    hf = signal.sosfilt(sos, np.tile(x, 3))[n:2 * n + n // 2]      # steady state, covers the 2nd seam at index n
    win = int(0.010 * SR)
    seam_rms = np.sqrt(np.mean(hf[n - win // 2:n + win // 2] ** 2))
    rms_w = [np.sqrt(np.mean(hf[i:i + win] ** 2)) for i in range(0, n - win, win)]
    hf_ratio = float(seam_rms / (np.median(rms_w) + 1e-12))
    return {"seam_delta": float(abs(x[-1] - x[0])), "delta_median": float(np.median(d1)),
            "delta_p999": float(np.percentile(d1, 99.9)), "click_ratio": round(click, 3),
            "hf_ratio": round(hf_ratio, 3),
            "first": float(x[0]), "last": float(x[-1])}


def codec_seam(mas, dec):
    """Short crossfade-window check of the encoded loop: error of the decoded OGG vs the circular master in the
    +-5 ms window that straddles the loop point, next to the codec's error everywhere else. Also the best
    alignment lag (must be 0, i.e. no encoder delay/padding shifting the loop)."""
    n = len(mas)
    c = signal.correlate(dec[:n], mas, mode="full", method="fft")
    lag = int(np.argmax(c) - (n - 1))
    err = dec[:n] - mas
    k = int(0.005 * SR)
    win = np.concatenate([err[-k:], err[:k]])
    return {"lag_samples": lag, "err_seam_peak_dbfs": round(db(np.max(np.abs(win))), 1),
            "err_p999_dbfs": round(db(np.percentile(np.abs(err), 99.9)), 1),
            "err_rms_dbfs": round(db(np.sqrt(np.mean(err ** 2))), 1)}


def band_fraction(x):
    f, p = signal.welch(x, SR, nperseg=4096)
    tot = np.trapz(p, f)
    frac = lambda lo, hi: float(np.trapz(p[(f >= lo) & (f < hi)], f[(f >= lo) & (f < hi)]) / tot)
    centroid = float(np.sum(f * p) / np.sum(p))
    return {"frac_500_4k": round(frac(500, 4000), 4), "frac_below_300": round(frac(0, 300), 5),
            "frac_above_8k": round(frac(8000, SR / 2), 4), "centroid_hz": round(centroid)}


def plot(name, x, path):
    lp = np.concatenate([x, x])
    t = np.arange(len(lp)) / SR
    fig, (a1, a2) = plt.subplots(2, 1, figsize=(10, 6), dpi=110, sharex=True,
                                 gridspec_kw={"height_ratios": [1, 2.2]})
    a1.plot(t, lp, lw=0.4, color="#1E2A4D")
    a1.axvline(len(x) / SR, color="#FFAA3C", lw=1.2)
    a1.set_ylim(-1, 1); a1.set_ylabel("amplitude")
    a1.set_title(f"tone_{name}.ogg (decoded) - two loops, seam at the amber line")
    f, tt, s = signal.spectrogram(lp, SR, nperseg=2048, noverlap=1536)
    a2.pcolormesh(tt, f, 10 * np.log10(s + 1e-14), shading="auto", vmin=-130, vmax=-30, cmap="magma")
    a2.axvline(len(x) / SR, color="#FFAA3C", lw=1.0)
    for y in (500, 4000):
        a2.axhline(y, color="#7FB0FF", lw=0.6, ls="--")
    a2.set_ylim(0, 10000); a2.set_ylabel("Hz (dashed: 500 Hz / 4 kHz)"); a2.set_xlabel("s")
    fig.tight_layout(); fig.savefig(path); plt.close(fig)


def main():
    res = {}
    for name in ("wakelu", "chime", "pulse"):
        ogg = RAW / f"tone_{name}.ogg"
        files = sorted(p.name for p in RAW.glob(f"tone_{name}.*"))
        dec, st = decode(ogg)
        mas = read_wav(OUT / f"{name}_master.wav")
        r = {"files_in_raw": files, "codec": st["codec_name"], "sample_rate": int(st["sample_rate"]),
             "channels": st["channels"], "bytes": ogg.stat().st_size,
             "samples_master": len(mas), "samples_decoded": len(dec), "duration_s": round(len(dec) / SR, 4),
             "peak_dbfs_master": round(db(np.max(np.abs(mas))), 2), "peak_dbfs_ogg": round(db(np.max(np.abs(dec))), 2),
             "rms_dbfs_ogg": round(db(np.sqrt(np.mean(dec ** 2))), 2), "dc_offset_ogg": float(np.mean(dec)),
             "seam_master": seam(mas), "seam_ogg": seam(dec), "codec_seam": codec_seam(mas, dec), "spectrum_ogg": band_fraction(dec)}
        plot(name, dec, OUT / f"{name}_spectrogram.png")
        res[name] = r
    (OUT / "measurements.json").write_text(json.dumps(res, indent=1, ensure_ascii=False))
    print("| tone | dur s | sr | bytes | peak dBFS ogg (master) | RMS dBFS | DC | seam |d| ogg (median / p99.9 of |d|) | click | hf | codec err at seam / p99.9 dBFS, lag | 0.5-4 kHz |")
    print("|---|---|---|---|---|---|---|---|---|---|---|---|")
    for n, r in res.items():
        s = r["seam_ogg"]
        print(f"| {n} | {r['duration_s']} | {r['sample_rate']} | {r['bytes']} | {r['peak_dbfs_ogg']} "
              f"(master {r['peak_dbfs_master']}) | {r['rms_dbfs_ogg']} | {r['dc_offset_ogg']:.1e} | "
              f"{s['seam_delta']:.5f} ({s['delta_median']:.5f}/{s['delta_p999']:.4f}) | {s['click_ratio']} | "
              f"{s['hf_ratio']} | {r['codec_seam']['err_seam_peak_dbfs']} / {r['codec_seam']['err_p999_dbfs']}, "
              f"{r['codec_seam']['lag_samples']} | {r['spectrum_ogg']['frac_500_4k']} |")


if __name__ == "__main__":
    main()

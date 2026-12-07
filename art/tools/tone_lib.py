"""Wakelu tone synthesis primitives (Lu Labs). Pure numpy/scipy; no samples, nothing recorded or downloaded.

Loops are built CIRCULARLY: every note's tail that runs past the loop end wraps to the start, and every
filter/reverb runs on the tiled loop and keeps a steady-state period. So sample N-1 flows into sample 0 exactly as
any other pair of neighbours does — MediaPlayer.setLooping() has no seam to click on.
"""
import numpy as np
from scipy import signal

SR = 48000


def t_axis(n):
    return np.arange(n) / SR


def add_wrapped(buf, start_s, sig):
    """Mix sig into the circular buffer starting at start_s seconds (wrapping past the end)."""
    n = len(buf)
    i0 = int(round(start_s * SR)) % n
    idx = (i0 + np.arange(len(sig))) % n
    np.add.at(buf, idx, sig)


def onset(n, ms=1.5):
    """Raised-cosine fade-in over ms (kills the start click of each note)."""
    k = max(1, int(SR * ms / 1000))
    e = np.ones(n)
    e[:k] = 0.5 - 0.5 * np.cos(np.pi * np.arange(k) / k)
    return e


def fade_tail(sig, ms=30):
    k = min(len(sig), int(SR * ms / 1000))
    sig = sig.copy()
    sig[-k:] *= 0.5 + 0.5 * np.cos(np.pi * np.arange(k) / k)
    return sig


def partials(f0, spec, length_s, rng=None, phase_rand=True):
    """Additive voice. spec = [(ratio, amp, tau_s), ...]; partials above 14 kHz are dropped."""
    n = int(length_s * SR)
    t = t_axis(n)
    out = np.zeros(n)
    for ratio, amp, tau in spec:
        f = f0 * ratio
        if f > 14000:
            continue
        ph = rng.uniform(0, 2 * np.pi) if (rng is not None and phase_rand) else 0.0
        out += amp * np.exp(-t / tau) * np.sin(2 * np.pi * f * t + ph)
    return out


def noise_tick(length_ms, lo, hi, tau_ms, rng):
    """Short band-limited noise burst (mallet / striker contact), synthesized white noise."""
    n = int(SR * length_ms / 1000)
    x = rng.standard_normal(n)
    sos = signal.butter(2, [lo, hi], btype="band", fs=SR, output="sos")
    x = signal.sosfilt(sos, x)
    x /= np.max(np.abs(x)) + 1e-12
    return x * np.exp(-np.arange(n) / (SR * tau_ms / 1000))


def circular(fn, x, reps=3):
    """Run a stateful filter fn on the loop tiled reps times; return the last (steady-state) period."""
    n = len(x)
    y = fn(np.tile(x, reps))
    return y[-n:].copy()


def highpass(x, fc=110.0):
    sos = signal.butter(2, fc, btype="high", fs=SR, output="sos")
    return circular(lambda v: signal.sosfilt(sos, v), x)


def lowpass(x, fc):
    sos = signal.butter(2, fc, btype="low", fs=SR, output="sos")
    return circular(lambda v: signal.sosfilt(sos, v), x)


def _comb(x, d, g, damp=0.25):
    """Feedback comb with one-pole damping in the loop, processed in blocks of d samples (fast, exact)."""
    y = np.zeros_like(x)
    lp_prev = 0.0
    fb = np.zeros(d)
    for s in range(0, len(x), d):
        blk = x[s:s + d]
        m = len(blk)
        out = blk + g * fb[:m]
        y[s:s + m] = out
        # damping filter on the feedback path (one-pole lowpass, run per block)
        lp = signal.lfilter([1 - damp], [1, -damp], out, zi=[lp_prev * damp])[0]
        lp_prev = lp[-1]
        fb = np.zeros(d)
        fb[:m] = lp
    return y


def _allpass(x, d, g=0.5):
    y = np.zeros_like(x)
    xb = np.zeros(d)
    yb = np.zeros(d)
    for s in range(0, len(x), d):
        blk = x[s:s + d]
        m = len(blk)
        out = -g * blk + xb[:m] + g * yb[:m]
        y[s:s + m] = out
        xb = np.zeros(d); yb = np.zeros(d)
        xb[:m] = blk; yb[:m] = out
    return y


def room(x, rt60=0.9, wet=0.16):
    """Small Schroeder room (4 damped combs + 2 allpasses), circular so the tail wraps across the seam."""
    def rev(v):
        acc = np.zeros_like(v)
        for ms in (29.7, 37.1, 41.1, 43.7):
            d = int(SR * ms / 1000)
            g = 10 ** (-3 * (d / SR) / rt60)
            acc += _comb(v, d, g)
        acc /= 4
        for ms in (5.0, 1.7):
            acc = _allpass(acc, int(SR * ms / 1000))
        return acc
    w = circular(rev, x)
    return (1 - wet) * x + wet * w / (np.max(np.abs(w)) + 1e-12) * np.max(np.abs(x))


def soft_limit(x, knee=0.72, drive_to=1.25):
    """Scale so peaks reach drive_to, then a tanh knee above `knee` (memoryless, so loop-safe)."""
    x = x / (np.max(np.abs(x)) + 1e-12) * drive_to
    a = np.abs(x)
    over = a > knee
    y = x.copy()
    y[over] = np.sign(x[over]) * (knee + (1 - knee) * np.tanh((a[over] - knee) / (1 - knee)))
    return y


def finish(x, peak_dbfs=-1.0, drive_to=1.12):
    """Soft limiting, then DC/rumble removal (circular high-pass AFTER the limiter, so the limiter can't leave
    an offset), then exact peak normalisation. Near-zero residue is snapped to digital zero."""
    x = soft_limit(x, drive_to=drive_to)
    x = highpass(x, 110.0)
    x = x / np.max(np.abs(x)) * 10 ** (peak_dbfs / 20)
    x[np.abs(x) < 2e-6] = 0.0
    return x

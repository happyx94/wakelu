"""The three Wakelu tones (Lu Labs originals). Each returns a float64 mono loop at tone_lib.SR, peak -1 dBFS."""
import numpy as np
from tone_lib import SR, add_wrapped, onset, fade_tail, partials, noise_tick, room, finish

NOTE = {"D5": 587.33, "E5": 659.26, "F#5": 739.99, "G5": 783.99, "A5": 880.00, "B5": 987.77, "C#6": 1108.73,
        "D6": 1174.66, "E6": 1318.51, "F#6": 1479.98, "G6": 1567.98, "A6": 1760.00, "C7": 2093.00}


# ---------------------------------------------------------------- wakelu (default + never-silent fallback)
def marimba(f0, vel, rng):
    tau = 0.55 * (600.0 / f0) ** 0.8                     # low bars ring longer, like real rosewood
    spec = [(1.0, 1.0, tau), (2.0, 0.05, tau * 0.5), (3.98, 0.30, tau * 0.28), (9.1, 0.07, tau * 0.1)]
    length = min(2.4, 5 * tau + 0.05)
    x = partials(f0, spec, length, rng)
    x[:len(x)] *= onset(len(x), 1.2)
    tick = noise_tick(10, 1800, 4200, 2.5, rng) * 0.10
    x[:len(tick)] += tick
    return fade_tail(x) * vel


def kalimba(f0, vel, rng):
    spec = [(1.0, 1.0, 0.42), (5.95, 0.16, 0.05), (2.0, 0.08, 0.2)]
    x = partials(f0, spec, 1.8, rng) * onset(int(1.8 * SR), 0.8)
    return fade_tail(x) * vel


def wakelu(seed=7):
    """6.0 s = three 4/4 bars at 120 bpm: I (D) -> IV (G) -> V (A) with a marimba roll that grows into the loop
    point, so the dominant resolves onto the opening D each time round. Quietest bar ~ -6 dB under the last."""
    rng = np.random.default_rng(seed)
    n = int(6.0 * SR)
    buf = np.zeros(n)
    e = 0.25                                             # eighth note
    bars = [
        (0.0, 0.52, [(0, "D5"), (1, "F#5"), (2, "A5"), (3, "D6"), (4, "B5"), (5, "A5"), (7, "F#5")]),
        (2.0, 0.70, [(0, "G5"), (1, "B5"), (2, "D6"), (3, "G6"), (4, "E6"), (5, "D6"), (7, "B5")]),
        (4.0, 0.88, [(0, "A5"), (1, "C#6"), (2, "E6"), (3, "A6")]),
    ]
    for t0, vel, notes in bars:
        for k, name in notes:
            t = t0 + k * e + (rng.uniform(-0.004, 0.004) if (t0, k) != (0.0, 0) else 0.0)  # loop starts ON the D
            v = vel * rng.uniform(0.94, 1.0) * (1.08 if k == 0 else 1.0)
            add_wrapped(buf, t, marimba(NOTE[name], v, rng))
            if t0 >= 4.0:
                add_wrapped(buf, t, kalimba(NOTE[name] * 2 if NOTE[name] < 1000 else NOTE[name], v * 0.32, rng))
    # the roll: alternating C#6/E6/A6 sixteenths from 5.0 s, crescendo, last stroke at 5.75 s
    roll = ["E6", "A6", "C#6", "A6", "E6", "A6", "C#6", "E6", "A6", "E6", "C#6", "A6", "E6"]
    for i, name in enumerate(roll):
        t = 5.0 + i * (0.75 / (len(roll) - 1)) + rng.uniform(-0.003, 0.003)
        v = 0.55 + 0.45 * (i / (len(roll) - 1)) ** 1.3
        add_wrapped(buf, t, marimba(NOTE[name], v, rng))
    add_wrapped(buf, 5.0, kalimba(NOTE["A6"], 0.30, rng))
    return finish(room(buf, rt60=0.8, wet=0.14))


# ---------------------------------------------------------------- chime (bell-like, additive)
def bell(f0, vel, rng, tau=1.35):
    """Struck chime: free-bar partials 1 / 2.76 / 5.40 / 8.93 plus a soft octave nominal; each partial has a
    detuned twin (+0.6..1.1 Hz) so it shimmers like real metal instead of beeping."""
    base = [(1.0, 1.0, tau), (2.0, 0.22, tau * 0.6), (2.76, 0.42, tau * 0.45), (5.40, 0.16, tau * 0.2),
            (8.93, 0.06, tau * 0.09)]
    spec = []
    for r, a, tt in base:
        spec.append((r, a * 0.75, tt))
        spec.append((r * (1 + rng.uniform(0.6, 1.1) / (f0 * r)), a * 0.25, tt * 0.9))
    x = partials(f0, spec, min(5.5, 5 * tau), rng) * onset(int(min(5.5, 5 * tau) * SR), 0.6)
    tick = noise_tick(4, 3000, 7000, 0.8, rng) * 0.12
    x[:len(tick)] += tick
    return fade_tail(x, 60) * vel


def chime(seed=11):
    """6.0 s: a falling call (E6 B5 C#6 A5), a pause, then the answer that climbs (E6 B5 F#6) and lands on an
    A5+E6 dyad whose ring carries over the loop point into the next call."""
    rng = np.random.default_rng(seed)
    n = int(6.0 * SR)
    buf = np.zeros(n)
    hits = [(0.00, "E6", 0.90), (0.45, "B5", 0.74), (0.90, "C#6", 0.80), (1.35, "A5", 0.88),
            (3.00, "E6", 0.90), (3.45, "B5", 0.76), (3.90, "F#6", 0.84), (4.35, "A5", 0.92), (4.36, "E6", 0.70)]
    for i, (t, name, v) in enumerate(hits):
        add_wrapped(buf, t + (rng.uniform(-0.003, 0.003) if i else 0.0), bell(NOTE[name], v, rng))
    return finish(room(buf, rt60=1.4, wet=0.18))


# ---------------------------------------------------------------- pulse (urgent, clean)
def beep(f0, dur=0.085):
    n = int(dur * SR)
    t = np.arange(n) / SR
    x = np.sin(2 * np.pi * f0 * t) + 0.22 * np.sin(2 * np.pi * 2 * f0 * t) + 0.10 * np.sin(2 * np.pi * 3 * f0 * t)
    a, r = int(0.004 * SR), int(0.016 * SR)
    env = np.ones(n)
    env[:a] = 0.5 - 0.5 * np.cos(np.pi * np.arange(a) / a)
    env[-r:] = 0.5 + 0.5 * np.cos(np.pi * np.arange(r) / r)
    return x * env


def pulse():
    """4.0 s = four 1-second cycles of 'beep beep BEEP' (G6 G6 C7: a rising fourth on the third beep), then
    silence. The loop point sits in that silence, so the seam is exact digital zero. The limiter is driven only
    up to its knee here (drive_to=0.7), i.e. transparent: steady beeps stay clean sine+2nd+3rd, no clip harmonics."""
    n = int(4.0 * SR)
    buf = np.zeros(n)
    for c in range(4):
        for k, (f, v) in enumerate([(NOTE["G6"], 0.86), (NOTE["G6"], 0.86), (NOTE["C7"], 1.0)]):
            add_wrapped(buf, c * 1.0 + 0.02 + k * 0.14, beep(f) * v)
    return finish(buf, drive_to=0.7)

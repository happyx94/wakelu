"""Wakelu icon geometry (Lu Labs). Hand-placed shapes in the 108x108 adaptive-icon viewport.

Everything is plain path data (M/L/H/V/A/Z) so the same strings are valid in SVG and in Android
VectorDrawable pathData. Coordinates are y-down. No gradients, no strokes, no masks.
"""
import math


def f(v):
    s = f"{v:.2f}".rstrip("0").rstrip(".")
    return "0" if s in ("-0", "") else s


def P(x, y):
    return f"{f(x)},{f(y)}"


def capsule(p0, p1, w):
    """Filled capsule (stadium) from p0 to p1 (centres of the end caps), width w."""
    (x0, y0), (x1, y1) = p0, p1
    dx, dy = x1 - x0, y1 - y0
    ln = math.hypot(dx, dy)
    ux, uy = dx / ln, dy / ln
    nx, ny = -uy, ux  # normal
    r = w / 2
    a = (x0 + nx * r, y0 + ny * r)
    b = (x1 + nx * r, y1 + ny * r)
    c = (x1 - nx * r, y1 - ny * r)
    d = (x0 - nx * r, y0 - ny * r)
    return (f"M{P(*a)}L{P(*b)}A{f(r)},{f(r)} 0,0 0 {P(*c)}L{P(*d)}A{f(r)},{f(r)} 0,0 0 {P(*a)}Z")


def dome_with_hand(cx, cy, R, theta_deg, w, L):
    """Half-disc sun sitting on y=cy, with a clock hand cut out of it.

    The cut starts at the flat edge (the pivot is on the horizon) and leans theta_deg clockwise from
    vertical; w = hand width, L = distance from pivot to the centre of the rounded tip.
    Built as ONE outline (no even-odd holes) so it masks/tints cleanly as a themed icon.
    """
    t = math.radians(theta_deg)
    dx, dy = math.sin(t), -math.cos(t)   # hand direction
    nx, ny = math.cos(t), math.sin(t)    # right-hand normal
    r = w / 2
    A = (cx - R, cy)
    B = (cx + R, cy)
    Br = (cx + r / math.cos(t), cy)
    Bl = (cx - r / math.cos(t), cy)
    Pr = (cx + r * nx + L * dx, cy + r * ny + L * dy)
    Pl = (cx - r * nx + L * dx, cy - r * ny + L * dy)
    return (f"M{P(*A)}A{f(R)},{f(R)} 0,0 1 {P(*B)}L{P(*Br)}L{P(*Pr)}"
            f"A{f(r)},{f(r)} 0,0 0 {P(*Pl)}L{P(*Bl)}Z")


def ring(cx, cy, ro, ri):
    """Annulus as one even-odd path (two full circles)."""
    def circ(r):
        return (f"M{P(cx - r, cy)}A{f(r)},{f(r)} 0,1 1 {P(cx + r, cy)}"
                f"A{f(r)},{f(r)} 0,1 1 {P(cx - r, cy)}Z")
    return circ(ro) + circ(ri)


def circle(cx, cy, r):
    return (f"M{P(cx - r, cy)}A{f(r)},{f(r)} 0,1 1 {P(cx + r, cy)}"
            f"A{f(r)},{f(r)} 0,1 1 {P(cx - r, cy)}Z")


def rect(x0, y0, x1, y1):
    return f"M{P(x0, y0)}H{f(x1)}V{f(y1)}H{f(x0)}Z"


def disc_above(cx, cy, R, h):
    """The part of a disc (centre cx,cy radius R) above the horizontal line y=h (h > cy)."""
    k = math.sqrt(R * R - (h - cy) ** 2)
    return f"M{P(cx - k, h)}A{f(R)},{f(R)} 0,1 1 {P(cx + k, h)}Z"


def two_hands(ox, oy, a1_deg, l1, a2_deg, l2, w):
    """Union outline of two clock hands of equal width w pivoting at (ox,oy), angles clockwise from 12.

    a1 must be the counter-clockwise-most hand (e.g. minute at 0, hour at 60). One closed outline:
    round tips, round pivot back, sharp-free inner corner. Returned as a single subpath.
    """
    r = w / 2
    def d(a):
        t = math.radians(a)
        return math.sin(t), -math.cos(t)
    def nrm(a):          # right-hand normal (clockwise side)
        t = math.radians(a)
        return math.cos(t), math.sin(t)
    d1, d2 = d(a1_deg), d(a2_deg)
    n1, n2 = nrm(a1_deg), nrm(a2_deg)
    # hand 1 left edge (ccw side) and hand 2 right edge (cw side) are the outer edges
    L1a = (ox - r * n1[0], oy - r * n1[1]); L1b = (L1a[0] + l1 * d1[0], L1a[1] + l1 * d1[1])
    R1b = (ox + r * n1[0] + l1 * d1[0], oy + r * n1[1] + l1 * d1[1])
    R2a = (ox + r * n2[0], oy + r * n2[1]); R2b = (R2a[0] + l2 * d2[0], R2a[1] + l2 * d2[1])
    L2b = (ox - r * n2[0] + l2 * d2[0], oy - r * n2[1] + l2 * d2[1])
    # inner corner: intersection of hand-1 right edge and hand-2 left edge
    p1 = (ox + r * n1[0], oy + r * n1[1]); p2 = (ox - r * n2[0], oy - r * n2[1])
    # solve p1 + s d1 = p2 + u d2
    det = d1[0] * (-d2[1]) - d1[1] * (-d2[0])
    bx, by = p2[0] - p1[0], p2[1] - p1[1]
    s = (bx * (-d2[1]) - by * (-d2[0])) / det
    X = (p1[0] + s * d1[0], p1[1] + s * d1[1])
    # outline (screen-counter-clockwise): pivot back arc L1a -> R2a (behind the pivot, <180 deg when a2-a1<180),
    # hour outer edge up, hour tip, hour inner edge in to X, minute inner edge out, minute tip, back down.
    return (f"M{P(*L1a)}A{f(r)},{f(r)} 0,0 0 {P(*R2a)}L{P(*R2b)}A{f(r)},{f(r)} 0,0 0 {P(*L2b)}"
            f"L{P(*X)}L{P(*R1b)}A{f(r)},{f(r)} 0,0 0 {P(*L1b)}Z")


def cubic_pt(c, t):
    (x0, y0), (x1, y1), (x2, y2), (x3, y3) = c
    m = 1 - t
    return (m**3 * x0 + 3 * m * m * t * x1 + 3 * m * t * t * x2 + t**3 * x3,
            m**3 * y0 + 3 * m * m * t * y1 + 3 * m * t * t * y2 + t**3 * y3)


def cubic_split(c, t0, t1):
    """Exact sub-curve of cubic c between parameters t0 < t1 (de Casteljau)."""
    def split(c, t):
        p0, p1, p2, p3 = c
        lerp = lambda a, b: (a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t)
        a, b, cc = lerp(p0, p1), lerp(p1, p2), lerp(p2, p3)
        d, e = lerp(a, b), lerp(b, cc)
        m = lerp(d, e)
        return (p0, a, d, m), (m, e, cc, p3)
    _, right = split(c, t0)
    t1n = (t1 - t0) / (1 - t0)
    left, _ = split(right, t1n)
    return left


def circle_cubic_hits(cx, cy, R, c, n=4000):
    """Parameters where cubic c crosses the circle (bisection refined)."""
    g = lambda t: math.hypot(*(a - b for a, b in zip(cubic_pt(c, t), (cx, cy)))) - R
    hits = []
    prev_t, prev_v = 0.0, g(0.0)
    for i in range(1, n + 1):
        t = i / n
        v = g(t)
        if (prev_v < 0) != (v < 0):
            lo, hi = prev_t, t
            for _ in range(60):
                mid = (lo + hi) / 2
                if (g(lo) < 0) == (g(mid) < 0):
                    lo = mid
                else:
                    hi = mid
            hits.append((lo + hi) / 2)
        prev_t, prev_v = t, v
    return hits


def disc_above_curve(cx, cy, R, c):
    """Disc minus everything below the cubic horizon c (c runs left->right, crosses the disc twice)."""
    t0, t1 = circle_cubic_hits(cx, cy, R, c)[:2]
    seg = cubic_split(c, t0, t1)
    a, b = seg[0], seg[3]
    # arc from left hit over the top to right hit (large arc: the centre sits above the horizon)
    large = 1 if cubic_pt(c, (t0 + t1) / 2)[1] > cy else 0
    # back along the horizon from right to left: reversed sub-curve
    return (f"M{P(*a)}A{f(R)},{f(R)} 0,{large} 1 {P(*b)}"
            f"C{P(*seg[2])} {P(*seg[1])} {P(*seg[0])}Z")


def ground_below_curve(c, bottom=108, x_left=0, x_right=108):
    (p0, p1, p2, p3) = c
    return (f"M{P(*p0)}C{P(*p1)} {P(*p2)} {P(*p3)}V{f(bottom)}H{f(x_left)}Z")


def arc_band(cx, cy, ri, ro, a0_deg, a1_deg):
    """Thick arc (ring segment) between radii ri..ro from angle a0 to a1 (clockwise from 12), round ends."""
    def pt(r, a):
        t = math.radians(a)
        return (cx + r * math.sin(t), cy - r * math.cos(t))
    rc = (ro - ri) / 2
    large = 1 if (a1_deg - a0_deg) > 180 else 0
    o0, o1, i1, i0 = pt(ro, a0_deg), pt(ro, a1_deg), pt(ri, a1_deg), pt(ri, a0_deg)
    return (f"M{P(*o0)}A{f(ro)},{f(ro)} 0,{large} 1 {P(*o1)}A{f(rc)},{f(rc)} 0,0 1 {P(*i1)}"
            f"A{f(ri)},{f(ri)} 0,{large} 0 {P(*i0)}A{f(rc)},{f(rc)} 0,0 1 {P(*o0)}Z")


def cubic_x_param(c, x):
    """Parameter t where a left-to-right cubic reaches abscissa x (bisection)."""
    lo, hi = 0.0, 1.0
    for _ in range(60):
        mid = (lo + hi) / 2
        if cubic_pt(c, mid)[0] < x:
            lo = mid
        else:
            hi = mid
    return (lo + hi) / 2


def cubic_d(c):
    p0, p1, p2, p3 = c
    return f"M{P(*p0)}C{P(*p1)} {P(*p2)} {P(*p3)}"


def shift(c, dx=0.0, dy=0.0):
    return tuple((x + dx, y + dy) for x, y in c)

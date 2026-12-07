"""Launcher mask shapes (in the 108-dp layer space; the visible viewport is the centre 72x72 at 18..90)."""
import math


def squircle_path(n=4.6, steps=180):
    """One UI-like superellipse over the 72-dp viewport."""
    cx = cy = 54.0
    a = 36.0
    pts = []
    for i in range(steps):
        t = 2 * math.pi * i / steps
        c, s = math.cos(t), math.sin(t)
        x = cx + a * math.copysign(abs(c) ** (2 / n), c)
        y = cy + a * math.copysign(abs(s) ** (2 / n), s)
        pts.append(f"{x:.3f},{y:.3f}")
    return "M" + "L".join(pts) + "Z"


def rounded_square_path(rfrac=0.235):
    """HyperOS-like rounded square over the 72-dp viewport."""
    x0 = y0 = 18.0
    s = 72.0
    r = s * rfrac
    x1 = y1 = x0 + s
    return (f"M{x0 + r},{y0}H{x1 - r}A{r},{r} 0 0 1 {x1},{y0 + r}V{y1 - r}A{r},{r} 0 0 1 {x1 - r},{y1}"
            f"H{x0 + r}A{r},{r} 0 0 1 {x0},{y1 - r}V{y0 + r}A{r},{r} 0 0 1 {x0 + r},{y0}Z")


def circle_path():
    return "M18,54A36,36 0 1 1 90,54A36,36 0 1 1 18,54Z"


MASKS = {"circle": circle_path(), "squircle": squircle_path(), "roundsq": rounded_square_path()}

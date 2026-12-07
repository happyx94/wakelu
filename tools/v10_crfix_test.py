#!/usr/bin/env python3
"""Wakelu 1.1 code-review fixes (CODE_REVIEW_1.1.md): CR-M1, CR-S1, CR-N1, CR-N4.

CR-M1: the Next 1x1 draws its text on the container
circle (the card is clear at 1x1), so its see-through black / white ink must be picked against the CONTAINER colour.

Python mirror of WidgetPalette.seeTextFor / worstRatio / the alpha blend (the same maths contrast_11.py mirrors),
run over every grey wallpaper 0..255 (a "known" wallpaper) and the MID / mixed extremes, transparency 11..100
(above T_SEE = 10). For each colour mode:
  * card-picked (1.1 RC1 code, Surface.CARD): how many cases fell below 4.5:1 although the other ink passes;
  * container-picked (the CR-M1 fix, Surface.CONTAINER): must be 0 such cases.
Also checks the Kotlin wiring in the tree (WidgetNext.build gives size 1 a CONTAINER Ink; one() / empty() no longer
switch to the card's TEXT roles). Exit 0 = OK. Pure python, no device, no kotlinc.
"""
import os, re, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
B, W = 0x000000, 0xFFFFFF


def ch(v):
    s = v / 255.0
    return s / 12.92 if s <= 0.04045 else ((s + 0.055) / 1.055) ** 2.4


def lum(c):
    return 0.2126 * ch((c >> 16) & 255) + 0.7152 * ch((c >> 8) & 255) + 0.0722 * ch(c & 255)


def blend(top, bot, a):
    def mix(s):
        return int(round(a * ((top >> s) & 255) + (1 - a) * ((bot >> s) & 255)))
    return (mix(16) << 16) | (mix(8) << 8) | mix(0)


def ratio(t, bg_y):
    ty = lum(t)
    return (max(ty, bg_y) + 0.05) / (min(ty, bg_y) + 0.05)


def worst(ink, surf, walls, t):
    a = 1 - t / 100
    return min(ratio(ink, lum(blend(surf, w, a))) for w in walls)


def see_text_for(surface, walls, known, t):
    if known:
        pick = B if worst(B, surface, walls, t) >= worst(W, surface, walls, t) else W
        return W if pick == B and worst(B, surface, walls, t) < 4.5 else pick
    a = 1 - t / 100
    ob = lum(blend(surface, B, a)); ow = lum(blend(surface, W, a))
    return B if ratio(B, ob) >= 4.5 and ratio(B, ow) >= 4.5 else W


def tone(T):
    Y = ((T + 16) / 116) ** 3 if T > 8 else T / 903.3
    s = 12.92 * Y if Y <= 0.0031308 else 1.055 * Y ** (1 / 2.4) - 0.055
    v = int(round(s * 255))
    return (v << 16) | (v << 8) | v


# (card, container) per mode state: colors_widget*.xml w_day_card / w_day_container, w_night_*; Wallpaper nominal tones
MODES = {
    "Wakelu day / Light": (0xFBF8F3, 0xFCE7CC),
    "Wakelu night / Dark": (0x1A2136, 0x26315A),
    "Wallpaper day (nominal A2-95 / A1-90)": (tone(95), tone(90)),
    "Wallpaper night (nominal A2-20 / A1-30)": (tone(20), tone(30)),
}

fails = []


def check(name, ok, detail=""):
    print(("PASS " if ok else "FAIL ") + name + ("" if ok else "  :: " + detail))
    if not ok:
        fails.append(name)


for name, (card, cont) in MODES.items():
    old_bad, new_bad, new_min, cases = 0, 0, 99.0, 0
    for known in (True, False):
        wallsets = [[(g << 16) | (g << 8) | g] for g in range(256)] if known else [[B, W]]
        for walls in wallsets:
            for t in range(11, 101):
                cases += 1
                best = max(worst(B, cont, walls, t), worst(W, cont, walls, t))
                old = worst(see_text_for(card, walls, known, t), cont, walls, t)
                new = worst(see_text_for(cont, walls, known, t), cont, walls, t)
                if old < 4.5 <= best: old_bad += 1
                if new < 4.5 <= best: new_bad += 1
                if best >= 4.5: new_min = min(new_min, new)
    print("  %-42s cases %5d | card-picked avoidable fails %4d | container-picked %d (min %.2f where passable)"
          % (name, cases, old_bad, new_bad, new_min))
    check("CR-M1 %s: container-picked ink never fails where the other ink passes" % name, new_bad == 0, str(new_bad))

for label, card, cont, wall, t in [("Wakelu night", 0x1A2136, 0x26315A, 0xF4F4F4, 40),
                                   ("Wallpaper night nominal", tone(20), tone(30), 0xFCFCFC, 34),
                                   ("Wakelu day", 0xFBF8F3, 0xFCE7CC, 0x0F0F0F, 56)]:
    o = see_text_for(card, [wall], True, t); n = see_text_for(cont, [wall], True, t)
    print("  example %-24s t=%d wall #%06X: card pick %s %.2f -> container pick %s %.2f"
          % (label, t, wall, "W" if o == W else "B", worst(o, cont, [wall], t), "W" if n == W else "B",
             worst(n, cont, [wall], t)))
    check("CR-M1 example %s t=%d: >= 4.5 after the fix" % (label, t), worst(n, cont, [wall], t) >= 4.5)

# ---- the Kotlin wiring ------------------------------------------------------------------------------------------
W_DIR = os.path.join(ROOT, "app/src/main/java/com/lulabs/wakelu/widget")
nx = open(os.path.join(W_DIR, "WidgetNext.kt"), encoding="utf-8").read()
ink = open(os.path.join(W_DIR, "Ink.kt"), encoding="utf-8").read()


def body_of(src, fn):
    i = src.index("fun %s(" % fn)
    j = src.find("\n    fun ", i + 10); k = src.find("\n    private fun ", i + 10)
    ends = [e for e in (j, k) if e > 0]
    return src[i:min(ends)] if ends else src[i:]


build = body_of(nx, "build")
check("CR-M1 WidgetNext.build: size 1 takes cardInk.on(Ink.Surface.CONTAINER) before the layout choice",
      "val ink = if (size == 1) cardInk.on(Ink.Surface.CONTAINER) else cardInk" in build and
      build.index("cardInk.on(Ink.Surface.CONTAINER)") < build.index("ink.layout(R.layout.widget_next_1"))
one = body_of(nx, "one"); emp = body_of(nx, "empty").split("return rv")[0]
check("CR-M1 one(): ON_CONTAINER / CONTAINER2, no switch to the card's TEXT roles",
      "val r1 = Ink.Role.ON_CONTAINER" in one and "val r2 = Ink.Role.CONTAINER2" in one and
      not re.search(r"ink\.see\)\s*Ink\.Role\.TEXT", one))
check("CR-M1 empty() 1x1: CONTAINER2, no switch to TEXT2",
      "val r2 = Ink.Role.CONTAINER2" in emp and not re.search(r"ink\.see\)\s*Ink\.Role\.TEXT2", emp))
check("CR-M1 Ink.on(s): rebuilds with the same opts / forcedNight / wallOverride / textChoice",
      "fun on(s: Surface): Ink = if (s == surface) this else Ink(ctx, opts, forcedNight, wallOverride, textChoice, s)" in ink
      and "private val opts: WidgetOptions" in ink and "private val wallOverride" in ink and "private val textChoice" in ink)
check("CR-M1 Ink.seeThrough: ON_CONTAINER / CONTAINER2 see-through only on a CONTAINER surface (unchanged)",
      "Role.ON_CONTAINER, Role.CONTAINER2 -> surface == Surface.CONTAINER" in ink)

# ---- CR-S1: Clock + alarms tight panel ---------------------------------------------------------------------------
wc = open(os.path.join(W_DIR, "WidgetClock.kt"), encoding="utf-8").read()
wr = open(os.path.join(W_DIR, "WidgetRules.kt"), encoding="utf-8").read()
check("CR-S1 WidgetClock: PANEL_V 24 (8 + 2 x 8) and PANEL_V_TIGHT 12 (4 + 2 x 4) = WidgetRules.clockPanelPlan defaults",
      "private const val PANEL_INSET = 8" in wc and "private const val PANEL_PAD_V = 8" in wc and
      "private const val PANEL_INSET_TIGHT = 4" in wc and "private const val PANEL_PAD_V_TIGHT = 4" in wc and
      "maxRows: Int = 3, panelV: Int = 24," in wr and "tightV: Int = 12" in wr and "private const val MAX_ROWS = 3" in wc)
check("CR-S1 WidgetClock: n from clockPanelPlan2 (CR-S1b) with its own constants",
      "WidgetRules.clockPanelPlan2(room, minClock, minClockTight, miniH, list.size, MAX_ROWS,\n            PANEL_V, PANEL_V_TIGHT)" in wc)
check("CR-S1b WidgetClock: MIN_CLOCK_TIGHT_SP 32 measured like minClock, and the clock keeps the plan's floor",
      "private const val MIN_CLOCK_TIGHT_SP = 32f" in wc and
      "val minClockTight = Math.ceil(WidgetFit.line(ctx, MIN_CLOCK_TIGHT_SP, WidgetFit.REGULAR_NUM).toDouble()).toInt()" in wc and
      "val clockH = Math.max(clockFloor, room - (if (n > 0) panelV + n * miniH else PAD_BOTTOM))" in wc and
      "Math.max(minClock, room" not in wc)
check("CR-S1b WidgetRules.clockPanelPlan2 builds on clockPanelPlan (unchanged) and keeps the lower floor only for more lines",
      "fun clockPanelPlan2(room: Int, minClock: Int, minClockTight: Int, miniH: Int, alarms: Int, maxRows: Int = 3," in wr and
      "return if (low.first > base.first) Triple(low.first, low.second, minClockTight)" in wr)
check("CR-S1 WidgetClock: panel padding + bottom margin set in BOTH states (reapplied RemoteViews)",
      "rv.setViewPadding(R.id.w_c_panel, padH, padV, padH, padV)" in wc and
      "rv.setViewLayoutMargin(R.id.w_c_panel, RemoteViews.MARGIN_BOTTOM," in wc and
      "(if (tight) PANEL_INSET_TIGHT else PANEL_INSET).toFloat(), TypedValue.COMPLEX_UNIT_DIP)" in wc)


def plan(room, min_clock, mini_h, alarms, max_rows=3, pv=24, tv=12):   # mirror of WidgetRules.clockPanelPlan
    cap = min(alarms, max_rows)
    rows = lambda v: max(0, min(cap, (room - v - min_clock) // mini_h))
    full, tight = rows(pv), rows(tv)
    return (tight, True) if full < min(2, cap) and tight > full else (full, False)


for label, args, want in [("Pixel fs1.0 3 alarms", (107, 47, 24, 3), (2, True)), ("Pixel fs1.0 1 alarm", (107, 47, 24, 1), (1, False)),
                          ("HyperOS fs1.0", (119, 47, 24, 3), (2, False)), ("One UI fs1.0", (178, 47, 24, 5), (3, False)),
                          ("One UI fs2.0", (178, 94, 41, 3), (1, False)), ("none", (107, 47, 24, 0), (0, False))]:
    check("CR-S1 plan mirror %s -> %s" % (label, want), plan(*args) == want, str(plan(*args)))



def plan2(room, min_clock, min_tight, mini_h, alarms, max_rows=3, pv=24, tv=12):   # mirror of WidgetRules.clockPanelPlan2
    base = plan(room, min_clock, mini_h, alarms, max_rows, pv, tv)
    want = min(2, min(alarms, max_rows))
    if base[0] >= want or min_tight >= min_clock:
        return (base[0], base[1], min_clock)
    low = plan(room, min_tight, mini_h, alarms, max_rows, pv, tv)
    return (low[0], low[1], min_tight) if low[0] > base[0] else (base[0], base[1], min_clock)


# fs 1.0 budget (lane WA): dateH 18, miniH 24, minClock 47 (40 sp), minClockTight 38 (32 sp); emulator 4x2 room <= 106
for label, args, want in [("emulator 4x2 fs1.0 2 alarms", (105, 47, 38, 24, 2), (2, True, 38)),
                          ("emulator 4x2 fs1.0 1 alarm", (105, 47, 38, 24, 1), (1, False, 47)),
                          ("Pixel fs1.0 3 alarms (tight panel is enough)", (107, 47, 38, 24, 3), (2, True, 47)),
                          ("HyperOS fs1.0", (119, 47, 38, 24, 3), (2, False, 47)),
                          ("One UI fs1.0", (178, 47, 38, 24, 5), (3, False, 47)),
                          ("One UI fs2.0: lines win over the clock", (178, 94, 76, 41, 3), (2, True, 76)),
                          ("very short: no extra line -> the 40 sp floor", (95, 47, 38, 24, 3), (1, False, 47)),
                          ("none", (105, 47, 38, 24, 0), (0, False, 47))]:
    check("CR-S1b plan2 mirror %s -> %s" % (label, want), plan2(*args) == want, str(plan2(*args)))

# ---- CR-N1: pill click on the cell root --------------------------------------------------------------------------
pl = open(os.path.join(W_DIR, "WidgetPill.kt"), encoding="utf-8").read()
check("CR-N1 WidgetPill: both clicks + descriptions on android.R.id.background, none left on w11p_pill",
      pl.count("rv.setOnClickPendingIntent(android.R.id.background,") == 2 and
      pl.count("rv.setContentDescription(android.R.id.background,") == 2 and
      "setOnClickPendingIntent(R.id.w11p_pill" not in pl and "setContentDescription(R.id.w11p_pill" not in pl)
for lay in ("widget_pill", "widget_pill_sh"):
    x = open(os.path.join(ROOT, "app/src/main/res/layout/%s.xml" % lay), encoding="utf-8").read()
    root = x[x.index("<FrameLayout"):x.index(">", x.index("<FrameLayout"))]
    check("CR-N1 %s: the root is @android:id/background, match_parent both ways" % lay,
          'android:id="@android:id/background"' in root and root.count("match_parent") == 2, root)

# ---- CR-N4: tick at ring - 24 h ----------------------------------------------------------------------------------
tk = open(os.path.join(W_DIR, "WidgetTick.kt"), encoding="utf-8").read()
check("CR-N4 WidgetTick.nextAt: a boundary at the ring minus 24 h (when still ahead)",
      "val dayEdge = n - 24 * 60 * MIN" in tk and "if (dayEdge > now) t = minOf(t, dayEdge)" in tk)

# ---- S-QR1 (HyperOS QR11): Next 2x1 time keeps air before the switch slot -------------------------------------------
nx2 = open(os.path.join(W_DIR, "WidgetNext.kt"), encoding="utf-8").read()
check("S-QR1 WidgetNext 2x1: TIME_GAP2 = 6 dp, the time fitted to inner - TIME_GAP2 (switch case), sub line keeps inner",
      "private const val TIME_GAP2 = 6f" in nx2 and
      "WidgetRows.fitTimeMed(ctx, hm.digits, hm.marker, 28f, 16f, MARK2, 3f, inner - TIME_GAP2, maxH)" in nx2 and
      "putSub(ctx, rv, bottomSafe(ctx, sub(ctx, d, at, on, inner, label," in nx2)
check("S-QR1 widget_next_2.xml: 48 dp switch slot after a weight-1 text column (the room TIME_GAP2 is taken from)",
      'android:id="@+id/w_n_swbox" android:layout_width="48dp"' in
      open(os.path.join(ROOT, "app/src/main/res/layout/widget_next_2.xml"), encoding="utf-8").read())

# ---- UX-S2 (UX review): the 1x1 keeps its alarm glyph while the digits keep >= 17 sp ----------------------------------
check("UX-S2 WidgetNext.one: ONE_GLYPH_SP = 17 sp gates the glyph (height + width), not the full 20 sp",
      "private const val ONE_GLYPH_SP = 17f" in nx2 and
      "WidgetFit.line(ctx, if (far) ONE_MIN_SP else ONE_GLYPH_SP, WidgetFit.BOLD_NUM, hm.digits)" in nx2 and
      "(far || WidgetFit.width(ctx, hm.digits, ONE_GLYPH_SP, WidgetFit.BOLD_NUM) <= inner)" in nx2 and
      "WidgetFit.width(ctx, hm.digits, ONE_SP, WidgetFit.BOLD_NUM) <= inner" not in nx2)

# ---- UX-S3 (UX review + HyperOS N-QR3): one Wakelu accent family ------------------------------------------------------
cx = open(os.path.join(ROOT, "app/src/main/res/values/colors_widget_11.xml"), encoding="utf-8").read()
want = {"w_day_accent": "#FF6A4413", "w_day_disc": "#FF1E2A4D", "w_day_on_disc": "#FFFFB04A",
        "w_night_accent": "#FFF5C98B", "w_night_disc": "#FFFFB04A",
        "w_day_pill_disc": "#FF1E2A4D", "w_day_pill_icon": "#FFFFB04A", "w_night_pill_disc": "#FFFFB04A",
        "w_day_container2": "#FF6A4413", "w_night_container2": "#FFF5C98B"}
for k, v in want.items():
    check("UX-S3 %s = %s" % (k, v), '<color name="%s">%s</color>' % (k, v) in cx)
check("UX-S3 no blue Wakelu accent / disc left (#1A55BE, #2A63D6, #A8C1FF)",
      not any(h in cx.upper() for h in ("1A55BE", "2A63D6", "A8C1FF")))
cc = open(os.path.join(ROOT, "app/src/main/java/com/lulabs/wakelu/clocks/widget/ClocksWidgetContrast.kt"), encoding="utf-8").read()
check("UX-S3 ClocksWidgetContrast constants follow the tokens",
      all(s in cc for s in ("LIGHT_ACCENT = 0xFF6A4413", "LIGHT_DISC = 0xFF1E2A4D", "LIGHT_ON_DISC = 0xFFFFB04A",
                            "DARK_ACCENT = 0xFFF5C98B", "DARK_DISC = 0xFFFFB04A")))

# ---- F6 (QE11-R, MUST, since 1.0): in-app previews can never fire a real widget action ------------------------------
JAVA = os.path.join(ROOT, "app/src/main/java")
ip = open(os.path.join(W_DIR, "InertPreview.kt"), encoding="utf-8").read()
check("F6 InertPreview: no view state saved or restored (both dispatches are no-ops, save flags off)",
      "override fun dispatchSaveInstanceState(container: SparseArray<Parcelable>) {}" in ip and
      "override fun dispatchRestoreInstanceState(container: SparseArray<Parcelable>) {}" in ip and
      "isSaveFromParentEnabled = false" in ip and "isSaveEnabled = false" in ip)
check("F6 InertPreview: touches intercepted + consumed, focus blocked, children hidden from TalkBack",
      "override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = true" in ip and
      "override fun onTouchEvent(ev: MotionEvent): Boolean = true" in ip and
      "descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS" in ip and
      "IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS" in ip)
apply_sites = []
for dp_, _, fs in os.walk(JAVA):
    for f in fs:
        if f.endswith(".kt"):
            t = open(os.path.join(dp_, f), encoding="utf-8").read()
            for line in t.splitlines():
                if "rv.apply(" in line:
                    apply_sites.append((f, line.strip()))
check("F6 every in-app RemoteViews apply site is one of the 4 known previews",
      sorted(f for f, _ in apply_sites) == sorted(["ClocksGallery.kt", "ClocksWidgetConfigActivity.kt",
                                                   "GalleryPreview.kt", "WidgetConfigActivity.kt"]), str(apply_sites))
gp = open(os.path.join(JAVA, "com/lulabs/wakelu/ui/gallery/GalleryPreview.kt"), encoding="utf-8").read()
check("F6 GalleryPreview applies into an InertPreview host", "private val host: FrameLayout = InertPreview(ctx)" in gp
      and "val v = rv.apply(ctx, host)" in gp)
cg = open(os.path.join(JAVA, "com/lulabs/wakelu/clocks/widget/ClocksGallery.kt"), encoding="utf-8").read()
check("F6 ClocksGallery applies into GalleryPreview's host (frame child 0 = the InertPreview)",
      "val host = frame.getChildAt(0) as? FrameLayout ?: return" in cg and "rv.apply(ctx, host)" in cg and
      "frame.addView(host, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))" in gp and
      gp.index("frame.addView(host,") < gp.index("frame.addView(overlay,"))
for name, rel in (("WidgetConfigActivity", "com/lulabs/wakelu/widget/WidgetConfigActivity.kt"),
                  ("ClocksWidgetConfigActivity", "com/lulabs/wakelu/clocks/widget/ClocksWidgetConfigActivity.kt")):
    t = open(os.path.join(JAVA, rel), encoding="utf-8").read()
    check("F6 %s: previewHost is an InertPreview, built once, applied into" % name,
          t.count("previewHost = InertPreview(this).apply {") == 1 and "previewHost = FrameLayout(" not in t and
          "rv.apply(this, previewHost)" in t)

print("RESULT", "OK" if not fails else "FAIL %d" % len(fails))
sys.exit(0 if not fails else 1)

#!/usr/bin/env python3
"""Wakelu 1.1 lane WA (alarm-widget polish, WIDGET_DESIGN_1.1 e.0 / e.2 / e.3 / e.4 / g): source + resource witnesses
for the Alarms s/m/l, Next 1x1/2x1/2x2 and Clock + alarms widgets and their picker previews (no kotlinc; python on
tools/env.sh). Run by tools/v10_wa_test.sh from the tree root. Results: build-jvm/v10-wa/results/summary.txt.

  A1  every root: FrameLayout @android:id/background + clipToOutline (the card is drawn by the launcher's outline)
  A2  card padding (e.0 / b.4): Alarms m/l 16 start / 10 end (the switch column); Clock top block 16 start; the
      Kotlin budgets equal the layout numbers (M_PAD_H 26 = 16 + 10, M_PAD_V 12 = 6 + 6, L_PAD_V 10 = 6 + 4)
  A3  type: the widget layouts use only the 1.1 type tokens (W.T.Tk.*) or lane WA's chip style (W11A.Chip), never
      the 1.0 light / ad-hoc styles; tabular digits come from the Tk tokens (fontFeatureSettings tnum)
  A4  faces: no LIGHT_NUM in lane WA's Kotlin (the 400-weight digits are measured REGULAR_NUM); the 1x1 Next digits
      are measured and drawn BOLD_NUM (amendment C1)
  A5  tonal surfaces (only on_tonal on tonal): the Alarms header "+N" chip and "+" disc, the Next 2x2 Skip / Undo
      chip, the empty state's "Add alarm" chip, the Clock panel: tinted TONAL, their text / glyph ON_TONAL
  A6  the Next 2x2 Skip / Undo chip keeps the F18 width model: minWidth 48 + 5 + 5 dp padding = max(48, text + 10)
  A7  the Clock + alarms panel: inset 8 dp (sides + bottom), radius = system_app_widget_inner_radius, the 6 dp
      "next" dot (disc colour) on the first row only
  A8  the 1x1 Next: a container circle (w11a_circle, Surface CONTAINER roles), 1x1 empty = slashed glyph + "None"
  A9  previews (g): no _sh / w_auto / stock blue #3478F0, Wallpaper colors (@android:color/system_*), the wall switch
      drawables, the sample labels via @string (Work / Gym / Weekend), never a QA label
  A10 strings_11wa: EN = zh names, all w11a_*, no ellipsis in any Wakelu string
  A11 the *_sh copies are exactly gen_shadow.py's output of their sources (W.T.* -> W.TS.*, includes -> _sh)
  A12 no stock switch: every Switch in the widget layouts uses lane T's w_sw_thumb / w_sw_track (previews: _wall)
"""
import os, re, sys

ROOT = os.getcwd()
RES = os.path.join(ROOT, "app/src/main/res")
LAY = os.path.join(RES, "layout")
DRW = os.path.join(RES, "drawable")
KT = os.path.join(ROOT, "app/src/main/java/com/lulabs/wakelu/widget")
OUT = os.path.join(ROOT, "build-jvm/v10-wa/results")
os.makedirs(OUT, exist_ok=True)
cases, fails = 0, []


def check(name, cond, detail=""):
    global cases
    cases += 1
    if not cond:
        fails.append("%s%s" % (name, (" :: " + str(detail)) if detail != "" else ""))
        print("FAIL", name, detail)
    else:
        print("ok  ", name)


def rd(path):
    try:
        return open(path, encoding="utf-8").read()
    except OSError:
        return ""


def lay(n): return rd(os.path.join(LAY, n + ".xml"))
def drw(n): return rd(os.path.join(DRW, n + ".xml"))
def kt(n): return rd(os.path.join(KT, n + ".kt"))


def body_of(src, name):
    i = src.find("fun %s(" % name)
    if i < 0:
        return ""
    j = src.find("\n    fun ", i + 10)
    k = src.find("\n    private fun ", i + 10)
    ends = [x for x in (j, k) if x > 0]
    return src[i: min(ends) if ends else len(src)]


def elem(xml, view_id):
    """The opening tag of the element with android:id="@+id/<view_id>" (or "" if absent)."""
    m = re.search(r'<[A-Za-z.]+\s(?:[^<>]*?)android:id="@\+id/%s"[^<>]*>' % re.escape(view_id), xml, re.S)
    return m.group(0) if m else ""


MAIN = ["widget_alarms_s", "widget_alarms_m", "widget_alarms_l", "widget_next_1", "widget_next_2", "widget_next_4",
        "widget_clock", "widget_placeholder"]
PREVIEWS = ["widget_alarms_preview", "widget_next_preview", "widget_clock_preview"]
PARTS = ["widget_head", "widget_row", "widget_group_row", "widget_mini_row", "widget_badge"]
SOURCES = ['widget_alarms_s', 'widget_alarms_m', 'widget_alarms_l', 'widget_head', 'widget_row', 'widget_group_row',
           'widget_mini_row', 'widget_next_1', 'widget_next_2', 'widget_next_4', 'widget_clock']
KTS = ["WidgetAlarms", "WidgetAlarmsSL", "WidgetRows", "WidgetClock", "WidgetNext"]

# ---- A1 roots ---------------------------------------------------------------------------------------------------
for n in MAIN + PREVIEWS:
    x = lay(n)
    root = re.search(r"<(?!\?|!--)([A-Za-z.]+)\s[^>]*>", x, re.S)
    rt = root.group(0) if root else ""
    check("A1 %s: root FrameLayout @android:id/background + clipToOutline" % n,
          rt.startswith("<FrameLayout") and 'android:id="@android:id/background"' in rt and 'android:clipToOutline="true"' in rt,
          rt[:160])

# ---- A2 padding -------------------------------------------------------------------------------------------------
def pads(tag):
    g = lambda a: (re.search(r'android:%s="(\d+)dp"' % a, tag) or [None, None])[1]
    return tuple(g(a) for a in ("paddingStart", "paddingEnd", "paddingTop", "paddingBottom"))

m_body = elem(lay("widget_alarms_m"), "w_body"); l_body = elem(lay("widget_alarms_l"), "w_body")
check("A2 widget_alarms_m w_body padding 16 / 10 / 6 / 6", pads(m_body) == ("16", "10", "6", "6"), pads(m_body))
check("A2 widget_alarms_l w_body padding 16 / 10 / 6 / 4", pads(l_body) == ("16", "10", "6", "4"), pads(l_body))
wa = kt("WidgetAlarms")
check("A2 WidgetAlarms budgets = the layouts (M_PAD_H 26, M_PAD_V 12, L_PAD_V 10)",
      all(s in wa for s in ("const val M_PAD_H = 26", "const val M_PAD_V = 12", "const val L_PAD_V = 10")),
      [s for s in ("const val M_PAD_H = 26", "const val M_PAD_V = 12", "const val L_PAD_V = 10") if s not in wa])
c_top = elem(lay("widget_clock"), "w_c_head")
check("A2 widget_clock top block (w_c_head) paddingStart 16", 'android:paddingStart="16dp"' in c_top, c_top[:200])

# ---- A3 type tokens ---------------------------------------------------------------------------------------------
OLD = re.compile(r'@style/W\.T\.(?!Tk\.)(\w+)')
for n in MAIN + PREVIEWS + PARTS:
    bad = sorted(set(OLD.findall(lay(n))))
    check("A3 %s: only W.T.Tk.* / W11A.* text styles" % n, not bad, bad)
st = rd(os.path.join(RES, "values/styles_11wa.xml"))
check("A3 styles_11wa.xml: W11A.Chip = 13sp medium, tnum, parent W.T (no shadow copy: it sits on an opaque chip)",
      'name="W11A.Chip" parent="W.T"' in st and "13sp" in st and "sans-serif-medium" in st and "tnum" in st, st[:300])

# ---- A4 faces ---------------------------------------------------------------------------------------------------
for n in KTS:
    check("A4 %s.kt: no LIGHT_NUM (400 digits measured REGULAR_NUM)" % n, "LIGHT_NUM" not in kt(n))
nx = kt("WidgetNext")
one = body_of(nx, "one")
check("A4 WidgetNext.one: 1x1 digits measured BOLD_NUM (C1)", "WidgetFit.BOLD_NUM" in one, one[:120])
check("A4 widget_next_1 w_n_time = W.T.Tk.OneDigits (20sp bold tnum)", 'style="@style/W.T.Tk.OneDigits"' in elem(lay("widget_next_1"), "w_n_time"))
check("A4 rows / 2x2 / clock times: Tk.RowTime / Tk.DisplayTime / Tk.DisplayClock",
      'W.T.Tk.RowTime' in elem(lay("widget_row"), "w_row_time") and 'W.T.Tk.DisplayTime' in elem(lay("widget_next_4"), "w_n_time")
      and 'W.T.Tk.DisplayClock' in elem(lay("widget_clock"), "w_c_time"))

# ---- A5 tonal ---------------------------------------------------------------------------------------------------
rows = kt("WidgetRows")
hdr = body_of(wa, "header")
check("A5 header: +N chip ON_TONAL text on a TONAL chip", "R.id.w_more_n, Ink.Role.ON_TONAL" in hdr and "R.id.w_more_n, Ink.Role.TONAL" in hdr)
add = body_of(rows, "add")
check("A5 WidgetRows.add: the \"+\" glyph ON_TONAL on a TONAL disc", "Ink.Role.ON_TONAL" in add and "Ink.Role.TONAL" in add and "ACCENT" not in add, add[:300])
skip = body_of(wa, "skipAction")
check("A5 skipAction: chip = ON_TONAL on TONAL, else ACCENT text", "Ink.Role.ON_TONAL" in skip and "Ink.Role.TONAL" in skip and "Ink.Role.ACCENT" in skip)
emp = body_of(wa, "empty")
check("A5 Alarms empty: the \"Add alarm\" chip (w_add_desc) ON_TONAL on TONAL", "R.string.w_add_desc" in emp and "Ink.Role.ON_TONAL" in emp and "Ink.Role.TONAL" in emp, emp[:300])
head = lay("widget_head")
check("A5 widget_head: +N chip w11a_chip in a 48 dp hit box; \"+\" in the w11a_disc_add disc",
      '@drawable/w11a_chip' in elem(head, "w_more_n") and elem(head, "w11a_more_hit") != "" and '@drawable/w11a_disc_add' in elem(head, "w_add"))
for n in ("widget_alarms_m", "widget_alarms_s"):
    check("A5 %s: w_empty_hint is the tonal chip (w11a_chip, 40 dp)" % n,
          '@drawable/w11a_chip' in elem(lay(n), "w_empty_hint") and 'android:layout_height="40dp"' in elem(lay(n), "w_empty_hint"))
chip = drw("w11a_chip")
check("A5 w11a_chip: white rect, full radius (pill)", "#FFFFFFFF" in chip and re.search(r'android:radius="(\d+)dp"', chip) is not None
      and int(re.search(r'android:radius="(\d+)dp"', chip).group(1)) >= 100)

# ---- A6 Skip chip model ---------------------------------------------------------------------------------------------
sk = elem(lay("widget_next_4"), "w_n_skip")
check("A6 widget_next_4 w_n_skip: w11a_chip, 32 dp, minWidth 48, padding 5 + 5 (F18: max(48, text + 10))",
      all(s in sk for s in ('@drawable/w11a_chip', 'android:layout_height="32dp"', 'android:minWidth="48dp"',
                            'android:paddingStart="5dp"', 'android:paddingEnd="5dp"')), sk)
check("A6 WidgetNext: SKIP_PAD_END = 10 (5 + 5) kept", "private const val SKIP_PAD_END = 10f" in nx)

# ---- A7 clock panel ----------------------------------------------------------------------------------------------
ck = lay("widget_clock"); panel = elem(ck, "w_c_panel"); pd = drw("w11a_panel")
check("A7 widget_clock w_c_panel: w11a_panel, margins 8 dp start / end / bottom",
      all(s in panel for s in ('@drawable/w11a_panel', 'android:layout_marginStart="8dp"', 'android:layout_marginEnd="8dp"',
                               'android:layout_marginBottom="8dp"')), panel)
check("A7 w11a_panel radius = @android:dimen/system_app_widget_inner_radius", "@android:dimen/system_app_widget_inner_radius" in pd, pd[:200])
wc = kt("WidgetClock")
check("A7 WidgetClock: panel TONAL, rows ON_TONAL, the first row's dot DISC",
      "R.id.w_c_panel, Ink.Role.TONAL" in wc and "Ink.Role.ON_TONAL" in rows and "Ink.Role.DISC" in rows)
mr = lay("widget_mini_row")
check("A7 widget_mini_row: a 6 dp dot (w_mini_dot)", 'android:layout_width="6dp"' in elem(mr, "w_mini_dot"))

# ---- A8 1x1 -----------------------------------------------------------------------------------------------------------
n1 = lay("widget_next_1")
check("A8 widget_next_1: w_n_disc = w11a_circle", '@drawable/w11a_circle' in elem(n1, "w_n_disc"))
check("A8 one(): ON_CONTAINER / CONTAINER2 roles", "Ink.Role.ON_CONTAINER" in one and "Ink.Role.CONTAINER2" in one)
empN = body_of(nx, "empty").split("return rv")[0]
check("A8 1x1 empty: slashed glyph (w11a_alarm_off) + w11a_none", "R.drawable.w11a_alarm_off" in empN and "R.string.w11a_none" in empN, empN[:400])
for g in ("w11a_alarm", "w11a_alarm_off"):
    x = drw(g)
    check("A8 %s: lane A's ic_w11 vector (one evenOdd white path, autoMirrored false)" % g,
          x.count("<path") == 1 and 'android:fillType="evenOdd"' in x and 'android:autoMirrored="false"' in x)

# ---- A9 previews ------------------------------------------------------------------------------------------------
for n in PREVIEWS:
    x = lay(n)
    check("A9 %s: no _sh / w_auto / #3478F0 / QA label" % n, "_sh" not in x and "w_auto" not in x and "3478F0" not in x.upper()
          and not re.search(r'android:text="[^"@]*QA', x))
    check("A9 %s: Wallpaper colors via @android:color/system_*, wall switches, @string samples" % n,
          "@android:color/system_" in x and "@string/" in x and not re.search(r'android:text="(?!@)[^"]+"', x)
          and ("<Switch" not in x or ("@drawable/w_sw_thumb_wall" in x and "@drawable/w_sw_track_wall" in x)))
for n in ("w_preview_alarms", "w_preview_next", "w_preview_clock"):
    x = drw(n)
    check("A9 %s: no stock blue, Wallpaper colors" % n, "3478F0" not in x.upper() and "@android:color/system_" in x)
check("A9 previews say Work / Gym / Weekend (w_pv_l1..3)", all("@string/w_pv_l%d" % i in lay("widget_alarms_preview") for i in (1, 2, 3)))

# ---- A10 strings ------------------------------------------------------------------------------------------------
def names(d):
    return re.findall(r'<string name="([^"]+)"', rd(os.path.join(RES, d, "strings_11wa.xml")))
en, zh = names("values"), names("values-zh-rTW")
check("A10 strings_11wa: EN = zh names, all w11a_*", en == zh and en and all(n.startswith("w11a_") for n in en), (en, zh))
allx = rd(os.path.join(RES, "values/strings_11wa.xml")) + rd(os.path.join(RES, "values-zh-rTW/strings_11wa.xml"))
check("A10 strings_11wa: no ellipsis", "\u2026" not in allx and "..." not in allx)
check("A10 zh w11a_none = 「無」", '<string name="w11a_none">無</string>' in rd(os.path.join(RES, "values-zh-rTW/strings_11wa.xml")))

# ---- A11 shadow copies ------------------------------------------------------------------------------------------
HEADER = '<!-- GENERATED by gen_shadow.py from {src}.xml - do not edit; edit the source and re-run. -->\n'
def convert(name):
    s = lay(name)
    s = re.sub(r'@style/W\.T\.(?!Chip\b)(\w+)', r'@style/W.TS.\1', s)
    for inc in SOURCES:
        s = s.replace(f'@layout/{inc}"', f'@layout/{inc}_sh"')
    lines = s.split('\n', 1)
    return lines[0] + '\n' + HEADER.format(src=name) + lines[1]
for n in SOURCES:
    check("A11 %s_sh.xml = gen_shadow(%s.xml)" % (n, n), lay(n + "_sh") == convert(n))

# ---- A12 switches -----------------------------------------------------------------------------------------------
for n in MAIN + PARTS:
    x = lay(n)
    for sw in re.findall(r"<Switch\b[^>]*>", x, re.S):
        check("A12 %s: Switch uses lane T's w_sw_thumb / w_sw_track" % n,
              'android:thumb="@drawable/w_sw_thumb"' in sw and 'android:track="@drawable/w_sw_track"' in sw, sw[:200])
    check("A12 %s: no stock blue" % n, "3478F0" not in x.upper())

summary = "V10 WA cases=%d passed=%d failures=%d\n%s\nRESULT %s\n" % (
    cases, cases - len(fails), len(fails), "\n".join("FAIL " + f for f in fails), "OK" if not fails else "FAILED")
open(os.path.join(OUT, "summary.txt"), "w").write(summary)
print(summary)
sys.exit(0 if not fails else 1)

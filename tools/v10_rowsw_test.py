#!/usr/bin/env python3
"""Wakelu 1.1.1: per-row widget switch ids (BUILD_BRIEF_1.1.1.md; QE11-R F6 follow-up).

Through 1.1.0 every alarm row's switch in a widget was the same view id (w_row_sw; Groups-block rows w_grp_sw). A host
that saves and restores widget view state (an activity re-creation of the launcher, or of the in-app gallery: QE11-R
F6, stack CompoundButton.onRestoreInstanceState -> Switch.setChecked -> SetOnCheckedChangeResponse ->
RemoteResponse.handleViewInteraction) keeps the state in ONE SparseArray keyed by view id: the last row's checked state
overwrote the others, was written into EVERY row on restore, and each row whose state differed fired its real toggle.

Part A, layout witnesses (res/ as text): widget_sw.xml = the one switch (no id, saveEnabled=false, the 1.1.0 switch's
  attributes); the row layouts hold an empty slot (first in the switch box, under the outline / locked pictures) and
  no Switch; every widget Switch that has an id has saveEnabled=false; previews' switches have no id; the id pools are
  declared and = WidgetSwitchIds.kt.
Part B, code witnesses (Kotlin as text): row() / groupRow() take a slot, build widget_sw with that slot's id, put every
  switch action on it (Ink.switchSlot swRv) and add it last into the emptied slot; every static caller passes its own
  index, every list caller -1; the shared ids w_row_sw / w_grp_sw are referenced nowhere.
Part C, composition: for every static widget tree the app can build (Alarms M 1..5 rows, the 2x2's compact rows up to
  the tallest phone widget, the gallery's grouped look rows + groups, Next 2x2 / 4x2) the switch ids in one tree are
  pairwise distinct, from the parsed pools (Python mirror of WidgetSwitchIds; the per-caller argument is B16-B18). The
  large list is the documented exception: every item's switch is w_row_sw_l / w_grp_sw_l, safe because AdapterView
  freezes / thaws only itself (Part D7).
Part D, an AOSP save / restore model (View.dispatchSave/RestoreInstanceState: a view saves only with an id and
  saveEnabled, restores container.get(id); ViewGroup recurses in child order; AdapterView freezes only itself;
  AppWidgetHostView jails per widget; CompoundButton.setChecked fires the listener only on a change), over random
  ON/OFF vectors, including a STALE save (the state changed in the app between the save and the restore):
  1.1.1 model -> 0 restore-driven toggles in every case; 1.1.0 model -> > 0 (the bug, reproduced in the model);
  distinct ids WITHOUT saveEnabled=false -> > 0 in the stale case (why the attribute is part of the fix). The model
  host has NO inflation-id gate: AOSP's AppWidgetHostView restores only when the saved KEY_INFLATION_ID equals the last
  applied RemoteViews' id, so on AOSP a stale save (a new RemoteViews) is skipped anyway; the stale numbers are "a host
  without that gate" (OEM / custom launchers), where saveEnabled=false is the guard (review R-N1).
Part E (1.1.1 review R-M1 / R-S1), the TAP model: which RemoteViews carries each checked-change response, parsed from
  row() / groupRow(); the collection adapter flags only the list item (RemoteCollectionItemsAdapter.getView: item.
  addFlags(FLAG_WIDGET_IS_COLLECTION_CHILD)); API 31/32 never pass it to a nested RemoteViews (addFlags = mApplyFlags |
  flags only), API 33+ do (FLAG_MASK_TO_PROPAGATE). SetOnCheckedChangeResponse.apply: a fill-in response whose holder
  lacks the flag logs and attaches nothing; a pending-intent response whose holder HAS it refuses; an item action
  aimed at a view id finds it only if that view exists when the action applies (after the addView). Check: on API
  31..36 a tap on every list row's / group's switch fires exactly its own OP_TOGGLE / OP_GROUP, and every static row /
  group fires its own pending intent.
Exit 0 = OK. Pure python, no device, no kotlinc. ROOT = argv[1] or this tree (a base tree for the failing-first run).
"""
import os, random, re, sys

ROOT = sys.argv[1] if len(sys.argv) > 1 else os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, "app/src/main/res")
LAY = os.path.join(RES, "layout")
W_DIR = os.path.join(ROOT, "app/src/main/java/com/lulabs/wakelu/widget")

cases = 0
fails = []


def check(name, ok, info=""):
    global cases
    cases += 1
    if not ok:
        fails.append(name)
        print("FAIL %s %s" % (name, str(info)[:300]))


def rd(p):
    try:
        return open(p, encoding="utf-8").read()
    except OSError:
        return ""


def lay(n):
    return rd(os.path.join(LAY, n + ".xml"))


def kt(n):
    return rd(os.path.join(W_DIR, n + ".kt"))


def strip_comments(x):
    return re.sub(r"<!--.*?-->", "", x, flags=re.S)


def fun_body(src, sig):
    """The text of the Kotlin function starting at [sig] up to its closing brace (brace count)."""
    i = src.find(sig)
    if i < 0:
        return ""
    j = src.find("{", i)
    if j < 0:
        return ""
    depth = 0
    for k in range(j, len(src)):
        if src[k] == "{":
            depth += 1
        elif src[k] == "}":
            depth -= 1
            if depth == 0:
                return src[i:k + 1]
    return src[i:]


# ---- Part A: layouts ----------------------------------------------------------------------------------------------
sw = strip_comments(lay("widget_sw"))
root = re.search(r"<(?!\?)([A-Za-z.]+)\s[^>]*?/?>", sw, re.S)
rt = root.group(0) if root else ""
check("A1 widget_sw.xml exists, root = a Switch", rt.startswith("<Switch"), rt[:120])
check("A2 widget_sw: no android:id (RemoteViews(pkg, layout, viewId) gives the root its per-row id)", "android:id=" not in sw)
check("A3 widget_sw: android:saveEnabled=\"false\"", 'android:saveEnabled="false"' in rt)
OLD_ATTRS = ['android:layout_width="48dp"', 'android:layout_height="match_parent"', 'android:gravity="center_vertical"',
             'android:focusable="false"', 'android:padding="0dp"', 'android:thumb="@drawable/w_sw_thumb"',
             'android:track="@drawable/w_sw_track"', 'android:switchMinWidth="48dp"', 'android:showText="false"',
             'android:text=""']
check("A4 widget_sw: the 1.1.0 in-row switch's attributes (48 dp, lane T's w_sw_thumb / w_sw_track, not focusable)",
      all(a in rt for a in OLD_ATTRS), [a for a in OLD_ATTRS if a not in rt])
check("A5 widget_sw: exactly one view", len(re.findall(r"<[A-Za-z]", sw)) == 1)

for n, box, slot, ring, locked in (("widget_row", 'android:id="@+id/w_row_swbox"', "w_row_swslot", "w_row_ring", "w_row_locked"),
                                   ("widget_row_sh", 'android:id="@+id/w_row_swbox"', "w_row_swslot", "w_row_ring", "w_row_locked"),
                                   ("widget_group_row", None, "w_grp_swslot", "w_grp_ring", "w_grp_locked"),
                                   ("widget_group_row_sh", None, "w_grp_swslot", "w_grp_ring", "w_grp_locked")):
    x = strip_comments(lay(n))
    check("A6 %s: no Switch in the row layout (the switch is widget_sw)" % n, "<Switch" not in x)
    m = re.search(r'<FrameLayout android:id="@\+id/%s" android:layout_width="48dp" android:layout_height="match_parent"\s*/>' % slot, x)
    check("A7 %s: an empty 48 dp slot FrameLayout %s" % (n, slot), m is not None)
    if m:
        after = x[m.end():]
        before = x[:m.start()]
        # the slot is the FIRST child of its switch box: the box's opening tag is the last tag before it, and the outline
        # and the locked picture follow it (drawn above the switch, as in 1.1.0)
        last_open = re.findall(r"<FrameLayout[^>]*>", before)
        check("A8 %s: %s is the first child of the switch box, then %s, then %s" % (n, slot, ring, locked),
              bool(last_open) and before.rstrip().endswith(last_open[-1]) and (box is None or box in last_open[-1]) and
              0 <= after.find('@+id/%s"' % ring) < after.find('@+id/%s"' % locked) and
              after.find('@+id/%s"' % locked) < after.find("</FrameLayout>"),
              last_open[-1] if last_open else "")

all_layouts = sorted(f[:-4] for f in os.listdir(LAY) if f.endswith(".xml")) if os.path.isdir(LAY) else []
widget_layouts = [n for n in all_layouts if n.startswith(("widget_", "clocks_wg"))]
check("A9 widget layouts found", len(widget_layouts) >= 20, len(widget_layouts))
n_sw = 0
for n in widget_layouts:
    x = strip_comments(lay(n))
    for tag in re.findall(r"<Switch\b[^>]*>", x, re.S):
        n_sw += 1
        if "android:id=" in tag:
            check("A10 %s: Switch with an id has saveEnabled=false" % n, 'android:saveEnabled="false"' in tag, tag[:160])
        else:
            check("A10 %s: id-less Switch (a static preview, or widget_sw: id from RemoteViews)" % n,
                  n == "widget_sw" or n.endswith("_preview"), tag[:160])
check("A11 Switches found in the widget layouts (widget_sw, Next 2x2 / 4x2 + shadow copies, previews)", n_sw >= 6, n_sw)
for n in ("widget_next_2", "widget_next_2_sh", "widget_next_4", "widget_next_4_sh"):
    x = strip_comments(lay(n))
    tags = re.findall(r"<Switch\b[^>]*>", x, re.S)
    check("A12 %s: one switch, w_n_sw, saveEnabled=false" % n,
          len(tags) == 1 and 'android:id="@+id/w_n_sw"' in tags[0] and 'android:saveEnabled="false"' in tags[0], tags)

ids_x = rd(os.path.join(RES, "values/ids_111sw.xml"))
decl = re.findall(r'<item name="([a-z0-9_]+)" type="id"\s*/>', ids_x)
want_row = ["w_row_sw_%d" % i for i in range(48)]
want_grp = ["w_grp_sw_%d" % i for i in range(16)]
check("A13 ids_111sw.xml declares w_row_sw_0..47, w_row_sw_l / _x, w_grp_sw_0..15, w_grp_sw_l / _x (and nothing else)",
      decl == want_row + ["w_row_sw_l", "w_row_sw_x"] + want_grp + ["w_grp_sw_l", "w_grp_sw_x"], decl[:5])
other_ids = set()
for d in sorted(os.listdir(RES)) if os.path.isdir(RES) else []:
    if not d.startswith("values"):
        continue
    for f in sorted(os.listdir(os.path.join(RES, d))):
        if f.endswith(".xml") and f != "ids_111sw.xml":
            other_ids.update(re.findall(r'<item name="([a-z0-9_]+)" type="id"', rd(os.path.join(RES, d, f))))
for n in all_layouts:
    other_ids.update(re.findall(r'@\+id/([a-z0-9_]+)"', lay(n)))
check("A14 the shared ids w_row_sw / w_grp_sw are gone from res/, the pool ids are declared nowhere else",
      "w_row_sw" not in other_ids and "w_grp_sw" not in other_ids and not (set(decl) & other_ids),
      sorted(set(decl) & other_ids)[:5] + [i for i in ("w_row_sw", "w_grp_sw") if i in other_ids])

# ---- Part B: Kotlin -----------------------------------------------------------------------------------------------
ids_kt = kt("WidgetSwitchIds")
def pool(name):
    m = re.search(r"val %s: IntArray = intArrayOf\(([^)]*)\)" % name, ids_kt, re.S)
    return [s.strip().replace("R.id.", "") for s in m.group(1).split(",")] if m else []
ROW, GROUP = pool("ROW"), pool("GROUP")
check("B1 WidgetSwitchIds.ROW = R.id.w_row_sw_0..47 in order", ROW == want_row, ROW[:3])
check("B2 WidgetSwitchIds.GROUP = R.id.w_grp_sw_0..15 in order", GROUP == want_grp, GROUP[:3])
for v, idn in (("ROW_LIST", "w_row_sw_l"), ("ROW_OVERFLOW", "w_row_sw_x"), ("GROUP_LIST", "w_grp_sw_l"), ("GROUP_OVERFLOW", "w_grp_sw_x")):
    check("B3 WidgetSwitchIds.%s = R.id.%s" % (v, idn), "val %s: Int = R.id.%s" % (v, idn) in ids_kt)
check("B4 WidgetSwitchIds.row / group: < 0 = the list id, past the pool = the overflow id",
      "fun row(slot: Int): Int = if (slot < 0) ROW_LIST else ROW.getOrElse(slot) { ROW_OVERFLOW }" in ids_kt and
      "fun group(slot: Int): Int = if (slot < 0) GROUP_LIST else GROUP.getOrElse(slot) { GROUP_OVERFLOW }" in ids_kt)
check("B5 WidgetSwitchIds.view = RemoteViews(pkg, R.layout.widget_sw, id) (API 31 root-id constructor)",
      "fun view(ctx: Context, id: Int): RemoteViews = RemoteViews(ctx.packageName, R.layout.widget_sw, id)" in ids_kt)

rows = kt("WidgetRows")
row_fn = fun_body(rows, "fun row(ctx: Context, ink: Ink, d: WidgetData, v: AlarmView, spec: Spec, inList: Boolean, slot: Int): RemoteViews")
check("B6 WidgetRows.row(..., inList, slot)", bool(row_fn))
check("B7 row(): its own switch id + widget_sw, only when the row shows a switch",
      "val swId = WidgetSwitchIds.row(if (inList) -1 else slot)" in row_fn and
      "val sw = if (spec.switch) WidgetSwitchIds.view(ctx, swId) else null" in row_fn)
check("B8 row(): Ink.switchSlot on the row's switch (swRv = sw, id swId)",
      "ink.switchSlot(rv, swId, R.id.w_row_ring, R.id.w_row_locked, checked = on, locked = locked," in row_fn and
      "swRv = sw)" in row_fn)
# 1.1.1 R-M1 (review): static = a pending-intent response on the row's own switch RemoteViews (sw); list = the fill-in
# response on the list ITEM (rv), after the add, aimed at swId (the adapter flags only the item; API 31/32 never pass
# FLAG_WIDGET_IS_COLLECTION_CHILD to a nested RemoteViews). Part E models why.
check("B9 row(): static = toggle PI on the row's own switch (sw); list = fill-in OP_TOGGLE on the item (rv) at swId",
      "sw.setOnCheckedChangeResponse(swId,\n                RemoteViews.RemoteResponse.fromPendingIntent(WidgetIntents.toggle(ctx, id)))" in row_fn and
      "if (inList && !locked && sw != null) rv.setOnCheckedChangeResponse(swId,\n            RemoteViews.RemoteResponse.fromFillInIntent(WidgetIntents.fill(WidgetIntents.OP_TOGGLE, id)))" in row_fn and
      not re.search(r"sw\.setOnCheckedChangeResponse\(swId,\s*RemoteViews\.RemoteResponse\.fromFillInIntent", row_fn))
i_rm = row_fn.find("rv.removeAllViews(R.id.w_row_swslot)"); i_add = row_fn.find("if (sw != null) rv.addView(R.id.w_row_swslot, sw)")
i_fill = row_fn.find("rv.setOnCheckedChangeResponse(swId,")
check("B10 row(): the slot emptied, then the switch added after every action ON it, then the item's fill-in response",
      0 <= i_rm < i_add < i_fill and all(row_fn.rfind(s) < i_rm for s in ("sw.setOnCheckedChangeResponse", "ink.switchSlot(")))
grp_fn = fun_body(rows, "fun groupRow(")
check("B11 WidgetRows.groupRow(..., lineH, slot)", "lineH: Int, slot: Int): RemoteViews {" in grp_fn)
check("B12 groupRow(): own id + widget_sw, switchSlot + static PI on sw, slot emptied, added, then the list fill-in on rv",
      "val swId = WidgetSwitchIds.group(if (inList) -1 else slot)" in grp_fn and
      "val sw = WidgetSwitchIds.view(ctx, swId)" in grp_fn and "swRv = sw)" in grp_fn and
      grp_fn.count("sw.setOnCheckedChangeResponse(swId,") == 1 and
      "if (!inList) sw.setOnCheckedChangeResponse(swId,\n            RemoteViews.RemoteResponse.fromPendingIntent(WidgetIntents.groupToggle(ctx, g.id)))" in grp_fn and
      "if (inList) rv.setOnCheckedChangeResponse(swId,\n            RemoteViews.RemoteResponse.fromFillInIntent(WidgetIntents.fill(WidgetIntents.OP_GROUP, g.id)))" in grp_fn and
      0 <= grp_fn.rfind("sw.setOnCheckedChangeResponse") < grp_fn.find("rv.removeAllViews(R.id.w_grp_swslot)") <
      grp_fn.find("rv.addView(R.id.w_grp_swslot, sw)") < grp_fn.find("rv.setOnCheckedChangeResponse(swId,"))

ink = kt("Ink")
ss = fun_body(ink, "fun switchSlot(")
check("B13 Ink.switchSlot(..., swRv: RemoteViews = rv)",
      "fun switchSlot(rv: RemoteViews, sw: Int, ringId: Int, offId: Int, checked: Boolean, locked: Boolean, desc: String,\n                   swRv: RemoteViews = rv)" in ss)
sw_calls = re.findall(r"(\w+)\.\w+\(sw,", ss)
check("B14 Ink.switchSlot: every action on the switch goes on swRv (visibility, drawables, checked x2, description)",
      len(sw_calls) == 7 and set(sw_calls) == {"swRv"}, sw_calls)
check("B15 Ink.switchSlot: outline + locked picture stay on rv",
      all(re.findall(r"(\w+)\.\w+\(%s," % a, ss) and set(re.findall(r"(\w+)\.\w+\(%s," % a, ss)) == {"rv"} for a in ("ringId", "offId")))

callers = {n: kt(n) for n in ("WidgetAlarms", "WidgetAlarmsSL")}
alls = "".join(callers.values())
static_row = re.findall(r"WidgetRows\.row\([^;]*?inList = false, slot = (\w+)\)", alls, re.S)
list_row = re.findall(r"WidgetRows\.row\([^;]*?inList = true, slot = (-?\w+)\)", alls, re.S)
static_grp = re.findall(r"WidgetRows\.groupRow\([^;]*?inList = false,[^;]*?slot = (\w+)\)", alls, re.S)
list_grp = re.findall(r"WidgetRows\.groupRow\([^;]*?inList = true,[^;]*?slot = (-?\w+)\)", alls, re.S)
check("B16 callers: 3 static row sites pass their own index, 1 list site -1",
      static_row == ["i", "i", "i"] and list_row == ["-1"], (static_row, list_row))
check("B17 callers: 1 static group site passes its own index, 1 list site -1",
      static_grp == ["i"] and list_grp == ["-1"], (static_grp, list_grp))
check("B18 every static row / group site numbers its rows with withIndex()",
      alls.count("for ((i, v) in list.take(n).withIndex()) rv.addView(R.id.w_rows, WidgetRows.row(") == 3 and
      "for ((i, gi) in gs.withIndex())" in callers["WidgetAlarms"], alls.count(".withIndex()"))
check("B19 WidgetRows.row / groupRow called nowhere else", len(re.findall(r"WidgetRows\.(?:row|groupRow)\(", alls)) == 6 and
      not any(re.search(r"WidgetRows\.(?:row|groupRow)\(", kt(n)) for n in ("WidgetNext", "WidgetClock", "WidgetHost", "WidgetPill")))
java_all = ""
for dp, _, fs in os.walk(os.path.join(ROOT, "app/src/main/java")):
    for f in fs:
        if f.endswith(".kt"):
            java_all += rd(os.path.join(dp, f))
check("B20 no source references R.id.w_row_sw / R.id.w_grp_sw (the shared ids)",
      not re.search(r"R\.id\.w_(?:row|grp)_sw\b(?!_)", java_all))
nx = kt("WidgetNext")
check("B21 WidgetNext keeps its one switch w_n_sw (Ink.switchSlot default swRv = rv)",
      "ink.switchSlot(rv, R.id.w_n_sw, R.id.w_n_ring, R.id.w_n_locked, checked = d.isOn(v), locked = locked," in nx)

# ---- Part C: every static widget tree's switch ids are distinct -----------------------------------------------------
def py_row(slot):
    if slot < 0:
        return "w_row_sw_l"
    return ROW[slot] if slot < len(ROW) else "w_row_sw_x"


def py_grp(slot):
    if slot < 0:
        return "w_grp_sw_l"
    return GROUP[slot] if slot < len(GROUP) else "w_grp_sw_x"


# the tallest phone widget: a whole workspace page ~ 900 dp; the 2x2's compact rows are >= ROW_S_MIN (30) dp
wa = kt("WidgetAlarms")
m = re.search(r"const val ROW_S_MIN = (\d+)", wa)
row_s_min = int(m.group(1)) if m else 30
MAX_TALL_DP = 1200
max_rows = MAX_TALL_DP // row_s_min
check("C1 the row pool covers the tallest widget's compact rows (%d dp / %d dp = %d <= %d)" % (MAX_TALL_DP, row_s_min, max_rows, len(ROW)),
      len(ROW) >= max_rows and len(ROW) > 0)
trees = []
for n in range(0, max_rows + 1):
    trees.append(("Alarms 2x2 / M, %d static rows" % n, [py_row(i) for i in range(n)]))
for n in range(0, 7):
    for g in range(0, len(GROUP) + 1):
        trees.append(("gallery grouped, %d rows + %d groups" % (n, g), [py_row(i) for i in range(n)] + [py_grp(i) for i in range(g)]))
trees.append(("Next 2x2 / 4x2", ["w_n_sw"]))
ok_trees = sum(1 for _, ids in trees if len(ids) == len(set(ids)) and all(ids))
bad = [t for t, ids in trees if not (len(ids) == len(set(ids)) and all(ids))]
check("C2 every static widget tree: switch ids pairwise distinct (%d trees)" % len(trees), not bad and len(trees) > 100, bad[:3])
check("C3 alarm-row and group-row pools disjoint, list / overflow ids outside both",
      bool(ROW) and bool(GROUP) and not (set(ROW) & set(GROUP)) and
      not ({"w_row_sw_l", "w_row_sw_x", "w_grp_sw_l", "w_grp_sw_x"} & (set(ROW) | set(GROUP))))


# ---- Part D: the AOSP save / restore model ------------------------------------------------------------------------
class V:
    """A view: id (None = NO_ID), save_enabled, children, adapter (AdapterView: freezes only itself), checked (Switch)."""
    def __init__(self, vid=None, save=True, children=(), adapter=False, switch=False, checked=False, on_toggle=None):
        self.id, self.save, self.children, self.adapter = vid, save, list(children), adapter
        self.switch, self.checked, self.on_toggle = switch, checked, on_toggle

    def dispatch_save(self, c):
        if self.id is not None and self.save:
            c[self.id] = ("sw", self.checked) if self.switch else ("view",)
        if not self.adapter:                      # AdapterView.dispatchSaveInstanceState = dispatchFreezeSelfOnly
            for ch in self.children:
                ch.dispatch_save(c)

    def dispatch_restore(self, c):
        if self.id is not None and self.id in c:  # View.dispatchRestoreInstanceState: container.get(mID), no flag check
            st = c[self.id]
            if self.switch and st[0] == "sw":
                self.set_checked(st[1])           # CompoundButton.onRestoreInstanceState -> setChecked
        if not self.adapter:                      # AdapterView.dispatchRestoreInstanceState = dispatchThawSelfOnly
            for ch in self.children:
                ch.dispatch_restore(c)

    def set_checked(self, v):
        if v != self.checked:                     # CompoundButton.setChecked: listener only on a change
            self.checked = v
            if self.on_toggle:
                self.on_toggle()


def alarms_widget(states, model, toggles, inlist=False):
    """The Alarms widget tree as the host inflates it for [states] (bind: setCompoundButtonChecked detaches the
    response, so the bind itself never fires). model 110 = shared id + save on; 111 = per-row ids + save off;
    111ids = per-row ids, save on."""
    rows = []
    for i, on in enumerate(states):
        def hit(i=i):
            toggles.append(i)
        if model == "110":
            sid, save = "w_row_sw", True
        else:
            sid, save = (py_row(-1) if inlist else py_row(i)), (model != "111")
        s = V(sid, save, switch=True, checked=on)
        s.on_toggle = hit                         # attached after the bind
        rows.append(V("w_row", True, [V("w_row_tap"), V("w_row_swbox", True, [V("w_row_swslot", True, [s]), V("w_row_ring"), V("w_row_locked")])]))
    body = V("w_list", True, rows, adapter=True) if inlist else V("w_rows", True, rows)
    return V("background", True, [V("w_head"), body])


def next_widget(on, model, toggles):
    s = V("w_n_sw", model == "110" or model == "111ids", switch=True, checked=on)
    s.on_toggle = lambda: toggles.append(0)
    return V("background", True, [V("w_n_time"), V("w_n_swbox", True, [s, V("w_n_ring"), V("w_n_locked")])])


def host_cycle(build, before, after, model):
    """AppWidgetHostView: save (jailed per widget) with the views bound to [before], activity re-created, fresh views
    bound to [after], restore. Returns the restore-driven toggles."""
    t = []
    jail = {}
    build(before, model, t).dispatch_save(jail)
    t.clear()
    build(after, model, t).dispatch_restore(jail)
    return list(t)


rnd = random.Random(111)
tot = {"110": 0, "111": 0, "111ids": 0}
tot_stale = {"110": 0, "111": 0, "111ids": 0}
tot_list = {"110": 0, "111": 0}
N = 4000
for k in range(N):
    n = rnd.randint(1, 26)
    v = [rnd.random() < 0.5 for _ in range(n)]
    # same state at save and restore (font scale / dark mode / launcher re-creation)
    for m in tot:
        tot[m] += len(host_cycle(lambda s, mm, t: alarms_widget(s, mm, t), v, v, m))
    # stale: the app changed some alarms between the save and the restore (rows re-bound to the new state)
    w = [x if rnd.random() < 0.7 else (not x) for x in v]
    for m in tot_stale:
        tot_stale[m] += len(host_cycle(lambda s, mm, t: alarms_widget(s, mm, t), v, w, m))
    for m in tot_list:
        tot_list[m] += len(host_cycle(lambda s, mm, t: alarms_widget(s, mm, t, inlist=True), v, w, m))
check("D1 model 1.1.1, same state at save + restore: 0 restore-driven toggles over %d widgets" % N, tot["111"] == 0, tot["111"])
check("D2 model 1.1.1, STALE saved state: 0 restore-driven toggles over %d widgets" % N, tot_stale["111"] == 0, tot_stale["111"])
check("D3 model 1.1.0 (shared w_row_sw), same state: > 0 toggles (the F6 bug, reproduced in the model)", tot["110"] > 0, tot["110"])
check("D4 model 1.1.0, stale: > 0 toggles", tot_stale["110"] > 0, tot_stale["110"])
check("D5 per-row ids alone (save on), same state: 0 toggles", tot["111ids"] == 0, tot["111ids"])
check("D6 per-row ids alone (save on), STALE, host without AOSP's inflation-id gate: > 0 toggles (why saveEnabled=false is part of the fix)", tot_stale["111ids"] > 0, tot_stale["111ids"])
check("D7 the large list (AdapterView freezes only itself): 0 toggles in both models", tot_list["110"] == 0 and tot_list["111"] == 0, tot_list)
nxt = {m: sum(len(host_cycle(lambda s, mm, t: next_widget(s[0], mm, t), [a], [b], m)) for a in (False, True) for b in (False, True))
       for m in ("110", "111")}
check("D8 Next 2x2 / 4x2 one switch, stale state: 1.1.0 model toggles, 1.1.1 (saveEnabled=false) never", nxt["110"] == 2 and nxt["111"] == 0, nxt)
# the exact F6 shape: rows ON, ON, OFF -> the last saved (OFF) lands on every row -> rows 0 and 1 toggle (1.1.0)
f6 = {m: host_cycle(lambda s, mm, t: alarms_widget(s, mm, t), [True, True, False], [True, True, False], m) for m in ("110", "111")}
check("D9 F6 shape ON, ON, OFF: 1.1.0 model toggles rows 0 and 1 (the last row's OFF everywhere), 1.1.1 none",
      f6["110"] == [0, 1] and f6["111"] == [], f6)
# the layout facts the model rests on, read from this tree: the model's 1.1.1 = what the layouts say
check("D10 the model's 1.1.1 switch = the tree's widget_sw (save off) and pools (per-row ids)",
      'android:saveEnabled="false"' in rt and ROW == want_row)


# ---- Part E: the tap model (review R-M1 / R-S1): does a tap on a widget switch reach the app on API 31..36? -----------
RESP = re.compile(r"(\w+)\.setOnCheckedChangeResponse\(\s*(\w+),\s*RemoteViews\.RemoteResponse\.(fromFillInIntent|fromPendingIntent)\("
                  r"WidgetIntents\.(fill\(WidgetIntents\.(OP_\w+)|\w+\(ctx)")


def responses(fn, add_pat):
    """[(holder, target, kind, op, pos)] for every checked-change response in [fn]; pos relative to the addView of the
    switch into its slot (< 0 = before it). kind fill = list path only, pending = static path only (how the app uses
    them; a fill-in response on a static row could never fire: no template)."""
    i_add = fn.find(add_pat)
    out = []
    for m in RESP.finditer(fn):
        kind = "fill" if m.group(3) == "fromFillInIntent" else "pending"
        out.append((m.group(1), m.group(2), kind, m.group(5) or m.group(4), m.start() - i_add if i_add >= 0 else None))
    return out


def tap_fires(resps, api, in_list):
    """The model: the list item = rv (flagged FLAG_WIDGET_IS_COLLECTION_CHILD by the adapter); sw = the nested
    RemoteViews added into rv's slot: flagged only when api >= 33 propagates it. Static widgets: nothing flagged."""
    fired = []
    for holder, target, kind, op, pos in resps:
        if kind == "fill" and not in_list:
            continue
        if kind == "pending" and in_list:
            continue
        flagged = in_list and (holder == "rv" or (holder == "sw" and api >= 33))
        if kind == "fill" and not flagged:
            continue                    # Log.e "setOnCheckedChangeFillInIntent is available only from RemoteViewsFactory"
        if kind == "pending" and flagged:
            continue                    # the pending-intent branch refuses inside a collection
        if target != "swId":
            continue
        if holder == "rv" and (pos is None or pos < 0):
            continue                    # applied before the switch exists: findViewById(swId) = null, nothing attached
        if holder not in ("rv", "sw"):
            continue
        fired.append(op)
    return fired


row_resps = responses(row_fn, "rv.addView(R.id.w_row_swslot, sw)")
grp_resps = responses(grp_fn, "rv.addView(R.id.w_grp_swslot, sw)")
check("E1 row(): 2 checked-change responses parsed (1 list fill-in, 1 static pending)",
      sorted(r[2] for r in row_resps) == ["fill", "pending"], row_resps)
check("E2 groupRow(): 2 checked-change responses parsed (1 list fill-in, 1 static pending)",
      sorted(r[2] for r in grp_resps) == ["fill", "pending"], grp_resps)
bad_e = []
for api in range(31, 37):
    lr, lg = tap_fires(row_resps, api, True), tap_fires(grp_resps, api, True)
    sr, sg = tap_fires(row_resps, api, False), tap_fires(grp_resps, api, False)
    if lr != ["OP_TOGGLE"]: bad_e.append(("list row", api, lr))
    if lg != ["OP_GROUP"]: bad_e.append(("list group", api, lg))
    if sr != ["toggle(ctx"]: bad_e.append(("static row", api, sr))
    if sg != ["groupToggle(ctx"]: bad_e.append(("static group", api, sg))
check("E3 API 31..36: a tap on a list row / list group / static row / static group switch fires exactly its own op",
      not bad_e and bool(row_resps) and bool(grp_resps), bad_e[:6])
check("E4 API 31/32 (minSdk 31): no fill-in response is held by a RemoteViews that goes into addView (it never fires)",
      not [r for r in row_resps + grp_resps if r[2] == "fill" and r[0] != "rv"], [r for r in row_resps + grp_resps if r[2] == "fill"])
# every other widget source: no fill-in response or fill-in click on a RemoteViews that is passed to addView
nested_fill = []
for n in sorted(os.listdir(W_DIR)):
    if not n.endswith(".kt"):
        continue
    src = rd(os.path.join(W_DIR, n))
    added = set(re.findall(r"\.addView\([^,]+,\s*(\w+)\)", src))
    for m in re.finditer(r"(\w+)\.(setOnClickFillInIntent|setOnCheckedChangeResponse\([^)]*fromFillInIntent|setOnClickResponse\([^)]*fromFillInIntent)", src):
        if m.group(1) in added and m.group(1) != "rv":
            nested_fill.append((n, m.group(1)))
check("E5 no widget source puts a fill-in action on a RemoteViews it adds with addView (nested = unflagged on API 31/32)",
      not nested_fill, nested_fill)

print("V10 ROWSW cases=%d passed=%d failures=%d" % (cases, cases - len(fails), len(fails)))
print("MODEL toggles: same-state 1.1.0=%d 1.1.1=%d ids-only=%d | stale 1.1.0=%d 1.1.1=%d ids-only=%d | list 1.1.0=%d 1.1.1=%d | next %s"
      % (tot["110"], tot["111"], tot["111ids"], tot_stale["110"], tot_stale["111"], tot_stale["111ids"], tot_list["110"], tot_list["111"], nxt))
print("TAP model (API 31..36): list row %s | list group %s | static row %s | static group %s" % (
    tap_fires(row_resps, 31, True), tap_fires(grp_resps, 31, True), tap_fires(row_resps, 31, False), tap_fires(grp_resps, 31, False)))
print("RESULT", "OK" if not fails else "FAIL %d" % len(fails))
sys.exit(0 if not fails else 1)

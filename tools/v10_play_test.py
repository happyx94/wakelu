#!/usr/bin/env python3
"""Wakelu 1.0 lane P: JVM-suite-style tests for the Play flavor (no kotlinc; python on tools/env.sh).
Run by tools/v10_play_test.sh from the tree root. Results: build-jvm/v10-play/results/summary.txt.

  P1  staging this tree works and removes exactly the 3 network permissions, the Play-services query and the 4 Link
      components - every other manifest element (tag, name, attributes) is unchanged
  P2  staged sources: no link/push/, the LinkClient stub opens nothing (no URL / connection / host), LinkExec /
      LinkLocalExec / LinkUiExec kept verbatim, PushClients -> NoPushClient, BuildFlavor LINK true -> false (that one
      line only); every other .kt file byte-identical
  P3  the play resource overlay only overrides existing strings (same qualifier dir), EN + zh both present for every
      string, no Firebase wording in the overlay; no lane P resource file in main (no new resource type: the 0.x
      backup alarm channel stores its sound by numeric raw id, so household resource ids must not move)
  P4  guard witnesses at the Link entry points (Link.kt x4, LinkSettingsActivity.onCreate, Settings row) and
      BuildFlavor is the source constant LINK = true (household)
  P5  manifests: play permission list = household minus exactly the 3 network permissions; play exported list =
      household minus exactly LinkPushReceiver; household lists unchanged from 0.4.0 vc23
  P6  negative: the manifest transform refuses a manifest that lacks an element it must remove (no silent pass)
  P7  1.1 lane PL: REQUEST_IGNORE_BATTERY_OPTIMIZATIONS - the household manifest declares it exactly once, the staged
      Play manifest not at all; the household BuildFlavor has BATTERY_REQUEST = true and the stage false (that line
      only, with LINK); every app source use of ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS is guarded by
      BuildFlavor.batteryRequest() (2 sites, alarm/HealthChecks.kt), the Play branch opens the permission-free list with
      "Open settings"; the play manifest's list has 11 permissions without it, household 15 with it; negatives: the
      transforms refuse a manifest without it and a BuildFlavor without the BATTERY_REQUEST line
"""
import os, re, shutil, subprocess, sys, tempfile
import xml.etree.ElementTree as ET

ROOT = os.getcwd()
sys.path.insert(0, os.path.join(ROOT, "tools"))
import play_flavor as pf  # noqa: E402

OUT = os.path.join(ROOT, "build-jvm/v10-play/results")
os.makedirs(OUT, exist_ok=True)
cases, fails = 0, []


def check(name, cond, detail=""):
    global cases
    cases += 1
    if not cond:
        fails.append("%s %s" % (name, detail))
        print("FAIL " + name + (" - " + detail if detail else ""))
    else:
        print("ok   " + name)


A = pf.A
J = os.path.join(ROOT, pf.J)


def elems(path):
    root = ET.parse(path).getroot()
    out = []
    for e in root.iter():
        out.append((e.tag, e.get(A + "name"), tuple(sorted(e.attrib.items()))))
    return out


# P1 / P2 - stage into a temp base
base = tempfile.mkdtemp(prefix="db-play-test-")
os.environ["DB_PLAY_STAGE_BASE"] = base
st = os.path.join(base, "s", "wakelu-clock")
r = subprocess.run([sys.executable, "tools/play_flavor.py", "stage", ROOT, st], capture_output=True, text=True)
check("P1 stage exit 0", r.returncode == 0, r.stderr.strip()[-300:])
if r.returncode == 0:
    a = elems(os.path.join(ROOT, "app/src/main/AndroidManifest.xml"))
    b = elems(os.path.join(st, "app/src/main/AndroidManifest.xml"))
    gone = [x for x in a if x not in b]
    extra = [x for x in b if x not in a]
    want = sorted([("uses-permission", p) for p in pf.PLAY_REMOVED_PERMS] + [("package", pf.GMS_QUERY)]
                  + [(t, n) for n, t in pf.LINK_COMPONENTS.items()])
    got = sorted((t, n) for t, n, _ in gone if t in ("uses-permission", "package", "activity", "service", "receiver"))
    check("P1 removed exactly perms (3 network + REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)+query+4 components", got == want, "got %s" % got)
    # children of removed components (intent-filter, meta-data, action) go with them; nothing else may change
    others = [x for x in gone if (x[0], x[1]) not in want and x[0] not in ("intent-filter", "action", "meta-data")]
    check("P1 nothing else removed", not others, str(others[:5]))
    check("P1 nothing added or changed", not extra, str(extra[:5]))
    check("P1 component count", len([x for x in b if x[0] in ("activity", "activity-alias", "service", "receiver")])
          == len([x for x in a if x[0] in ("activity", "activity-alias", "service", "receiver")]) - 4)
    sj = os.path.join(st, pf.J)
    check("P2 no link/push in the stage", not os.path.exists(os.path.join(sj, "link/push")))
    cl = open(os.path.join(sj, "link/LinkClient.kt"), encoding="utf-8").read()
    code = re.sub(r"/\*.*?\*/|//[^\n]*|^import .*$", "", cl, flags=re.S | re.M)
    for bad in ("openConnection", "URL(", "wakelu-api", "LinkCreds.host", "HttpsURLConnection", "CookieHandler", "Socket"):
        check("P2 stub code has no %s" % bad, bad not in code)
    orig = open(os.path.join(J, "link/LinkClient.kt"), encoding="utf-8").read()
    tail_o = orig[orig.index("object LinkExec"):]
    tail_s = cl[cl.index("object LinkExec"):]
    check("P2 executors verbatim", tail_o == tail_s)
    check("P2 head (package + imports + file comment) verbatim", orig[:orig.index("object LinkClient")] == cl[:cl.index("object LinkClient")])
    fac = open(os.path.join(sj, "link/PushClientFactory.kt"), encoding="utf-8").read()
    check("P2 factory -> NoPushClient", "= NoPushClient" in fac and "FcmPushClient\n" not in fac)
    bo_ = open(os.path.join(J, "BuildFlavor.kt"), encoding="utf-8").read()
    bs_ = open(os.path.join(sj, "BuildFlavor.kt"), encoding="utf-8").read()
    check("P2 BuildFlavor: only the LINK + BATTERY_REQUEST lines change, true -> false",
          bo_.replace(pf.FLAVOR_OLD, pf.FLAVOR_NEW).replace(pf.FLAVOR_BATT_OLD, pf.FLAVOR_BATT_NEW) == bs_ and bo_ != bs_
          and "private const val LINK = false" in bs_ and "private const val LINK = true" not in bs_
          and "private const val BATTERY_REQUEST = false" in bs_ and "private const val BATTERY_REQUEST = true" not in bs_)
    diff = []
    for dp, _, fs in os.walk(J):
        for f in fs:
            p = os.path.join(dp, f)
            rel = os.path.relpath(p, J)
            if rel.startswith("link/push/") or rel in ("link/LinkClient.kt", "link/PushClientFactory.kt", "BuildFlavor.kt"):
                continue
            q = os.path.join(sj, rel)
            if not os.path.exists(q) or open(p, "rb").read() != open(q, "rb").read():
                diff.append(rel)
    check("P2 every other source byte-identical", not diff, str(diff[:5]))
    check("P2 res byte-identical", subprocess.run(["diff", "-r", "-q", os.path.join(ROOT, "app/src/main/res"),
                                                   os.path.join(st, "app/src/main/res")]).returncode == 0)

# P3 overlay
ov = os.path.join(ROOT, "app/src/play/res")
main = os.path.join(ROOT, "app/src/main/res")
names = {}
for d in sorted(os.listdir(ov)):
    for f in sorted(os.listdir(os.path.join(ov, d))):
        for e in ET.parse(os.path.join(ov, d, f)).getroot():
            names.setdefault(d, []).append((e.tag, e.get("name"), (e.text or "")))
for d, items in names.items():
    mains = {}
    for f in os.listdir(os.path.join(main, d)):
        if f.endswith(".xml"):
            for e in ET.parse(os.path.join(main, d, f)).getroot():
                mains[(e.tag, e.get("name"))] = e.text or ""
    for tag, n, text in items:
        check("P3 %s/%s %s overrides an existing %s" % (d, n, tag, tag), (tag, n) in mains)
        check("P3 %s/%s no Firebase / FCM wording" % (d, n), not re.search(r"(?i)firebase|fcm|google", text))
        if tag == "string":
            check("P3 %s/%s differs from main" % (d, n), mains.get((tag, n)) != text)
en = {n for t, n, _ in names.get("values", []) if t == "string"}
zh = {n for t, n, _ in names.get("values-zh-rTW", []) if t == "string"}
check("P3 EN and zh override the same strings", en == zh and en, "%s vs %s" % (en, zh))
check("P3 zh overlay uses 晨曦時鐘 (Wakelu only inside 'Wakelu Link')",
      all("晨曦時鐘" in x for t, n, x in names.get("values-zh-rTW", []) if t == "string")
      and all(not re.search(r"Wakelu(?! Link)", x) for t, n, x in names.get("values-zh-rTW", [])))
check("P3 overlay declares strings only", all(t == "string" for d in names for t, _, _ in names[d]),
      str(sorted({t for d in names for t, _, _ in names[d]})))
check("P3 no lane P resource file in main res (no bool / new type)",
      not any("10play" in f or re.match(r"bools?\.xml$", f) for dp, _, fs in os.walk(main) for f in fs))
check("P3 no bool resource anywhere in main res",
      not any("<bool " in open(os.path.join(dp, f), encoding="utf-8").read()
              for dp, _, fs in os.walk(main) for f in fs if f.endswith(".xml")))

# P4 guards
G = "if (!com.lulabs.wakelu.BuildFlavor.link("
link = open(os.path.join(J, "link/Link.kt"), encoding="utf-8").read()
for fn in ("onProcessStart", "onUnlocked", "onLocalChange", "onAppOpen"):
    m = re.search(r"fun %s\(ctx: Context\) \{\n(.*)\n" % fn, link)
    check("P4 Link.%s first line is the flavor guard" % fn, m is not None and m.group(1).strip().startswith(G + "ctx)) return"),
          m.group(1).strip() if m else "no function")
lsa = open(os.path.join(J, "ui/link/LinkSettingsActivity.kt"), encoding="utf-8").read()
m = re.search(r"override fun onCreate\(savedInstanceState: Bundle\?\) \{\n\s*super\.onCreate\(savedInstanceState\)\n(.*)\n", lsa)
check("P4 LinkSettingsActivity.onCreate finishes in the Play build",
      m is not None and m.group(1).strip().startswith(G + "this)) { finish(); return }"), m.group(1).strip() if m else "no onCreate")
sa = open(os.path.join(J, "ui/SettingsActivity.kt"), encoding="utf-8").read()
rows = [l for l in sa.splitlines() if "R.string.link_settings_row)" in l]
check("P4 Settings Link row only when BuildFlavor.link(this)",
      len(rows) == 1 and rows[0].strip().startswith("if (com.lulabs.wakelu.BuildFlavor.link(this)) linkRow(more, getString(R.string.link_settings_row)"),
      rows[0].strip()[:120] if rows else "no row")
bf = open(os.path.join(J, "BuildFlavor.kt"), encoding="utf-8").read()
check("P4 BuildFlavor is the source constant LINK = true (household), no resource read",
      bf.count(pf.FLAVOR_OLD) == 1 and "fun link(ctx: Context): Boolean = LINK" in bf and "R." not in bf)
n_guard = sum(open(os.path.join(dp, f), encoding="utf-8").read().count("BuildFlavor.link(")
              for dp, _, fs in os.walk(J) for f in fs if f.endswith(".kt") and f != "BuildFlavor.kt")
check("P4 exactly 6 guard call sites", n_guard == 6, "found %d" % n_guard)

# P5 permission / exported lists, read straight from the household manifest and the staged Play manifest
def lines(kind, flavor):
    path = os.path.join(ROOT if flavor == "household" else st, "app/src/main/AndroidManifest.xml")
    try:
        root = ET.parse(path).getroot()
    except Exception:
        return 1, []
    if kind == "--print-perms":
        return 0, sorted(e.get(A + "name") for e in root.findall("uses-permission"))
    app = root.find("application")
    return 0, sorted(e.get(A + "name") for e in app if e.get(A + "exported") == "true")


rc1, hp = lines("--print-perms", "household")
rc2, pp = lines("--print-perms", "play")
check("P5 --print-perms works", rc1 == 0 and rc2 == 0 and hp and pp)
VC23 = ["android.permission.ACCESS_NETWORK_STATE", "android.permission.FOREGROUND_SERVICE",
        "android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK", "android.permission.FOREGROUND_SERVICE_SYSTEM_EXEMPTED",
        "android.permission.INTERNET", "android.permission.POST_NOTIFICATIONS", "android.permission.POST_PROMOTED_NOTIFICATIONS",
        "android.permission.RECEIVE_BOOT_COMPLETED", "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
        "android.permission.SCHEDULE_EXACT_ALARM", "android.permission.USE_EXACT_ALARM", "android.permission.USE_FULL_SCREEN_INTENT",
        "android.permission.VIBRATE", "android.permission.WAKE_LOCK", "com.google.android.c2dm.permission.RECEIVE"]
check("P5 household permissions = 0.4.0 vc23 list (15)", hp == VC23, str(hp))
check("P5 play permissions = household minus the 3 network ones and REQUEST_IGNORE_BATTERY_OPTIMIZATIONS (11)",
      pp == [p for p in VC23 if p not in pf.PLAY_REMOVED_PERMS] and len(pp) == 11, str(pp))
rc3, he = lines("--print-exported", "household")
rc4, pe = lines("--print-exported", "play")
check("P5 --print-exported works", rc3 == 0 and rc4 == 0 and he and pe)
# 1.1 lane P: 17 -> 18 (+ .widget.NextCompactWidgetProvider, the 2x1 "Next alarm (compact)" pill widget)
check("P5 household exported list has 18 entries incl. LinkPushReceiver", len(he) == 18 and ".link.push.LinkPushReceiver" in he, str(len(he)))
check("P5 play exported = household minus LinkPushReceiver", pe == [x for x in he if x != ".link.push.LinkPushReceiver"], str(pe))

# P6 negative
neg = os.path.join(base, "neg.xml")
txt = open(os.path.join(ROOT, "app/src/main/AndroidManifest.xml"), encoding="utf-8").read()
txt = txt.replace('<uses-permission android:name="android.permission.INTERNET" />', "")
open(neg, "w", encoding="utf-8").write(txt)
r = subprocess.run([sys.executable, "tools/play_flavor.py", "manifest", neg, neg + ".out"], capture_output=True, text=True)
check("P6 transform refuses a manifest without INTERNET", r.returncode != 0 and "INTERNET" in r.stderr, r.stderr.strip()[-200:])
txt2 = open(os.path.join(ROOT, "app/src/main/AndroidManifest.xml"), encoding="utf-8").read().replace(
    'android:name=".link.LinkJobService"', 'android:name=".link.LinkJobServiceX"')
open(neg, "w", encoding="utf-8").write(txt2)
r = subprocess.run([sys.executable, "tools/play_flavor.py", "manifest", neg, neg + ".out"], capture_output=True, text=True)
check("P6 transform refuses a renamed Link component", r.returncode != 0, r.stderr.strip()[-200:])

# P7 1.1 lane PL: REQUEST_IGNORE_BATTERY_OPTIMIZATIONS is household-only
BATT = "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"
check("P7 PLAY_POLICY_PERMS is exactly REQUEST_IGNORE_BATTERY_OPTIMIZATIONS", tuple(pf.PLAY_POLICY_PERMS) == (BATT,), str(pf.PLAY_POLICY_PERMS))
def perm_elems(path):
    return [e for e in ET.parse(path).getroot().findall("uses-permission") if e.get(A + "name") == BATT]
check("P7 household manifest declares REQUEST_IGNORE_BATTERY_OPTIMIZATIONS exactly once",
      len(perm_elems(os.path.join(ROOT, "app/src/main/AndroidManifest.xml"))) == 1)
if os.path.isdir(st):
    smf = os.path.join(st, "app/src/main/AndroidManifest.xml")
    check("P7 Play (staged) manifest has no REQUEST_IGNORE_BATTERY_OPTIMIZATIONS element", len(perm_elems(smf)) == 0)
    check("P7 Play (staged) manifest text never names REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
          "REQUEST_IGNORE_BATTERY_OPTIMIZATIONS" not in open(smf, encoding="utf-8").read())
    stage_txt = open(os.path.join(st, "PLAY_STAGE.txt"), encoding="utf-8").read()
    check("P7 PLAY_STAGE.txt records the removal", "manifest: removed uses-permission " + BATT in stage_txt)
    bsf = open(os.path.join(st, pf.J, "BuildFlavor.kt"), encoding="utf-8").read()
    check("P7 staged BuildFlavor: batteryRequest() returns BATTERY_REQUEST = false",
          "fun batteryRequest(): Boolean = BATTERY_REQUEST" in bsf and bsf.count("private const val BATTERY_REQUEST = false") == 1)
else:
    check("P7 stage exists for the Play manifest checks", False, "no stage (P1 failed)")
bfh = open(os.path.join(J, "BuildFlavor.kt"), encoding="utf-8").read()
check("P7 household BuildFlavor: BATTERY_REQUEST = true, batteryRequest() returns it, no parameter / resource read",
      bfh.count(pf.FLAVOR_BATT_OLD) == 1 and "fun batteryRequest(): Boolean = BATTERY_REQUEST\n" in bfh)
# every app source use of the direct-request action is guarded; the Play branch is the permission-free list
REQ = "Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"
uses, unguarded = [], []
for dp, _, fs in os.walk(J):
    for f in fs:
        if not f.endswith(".kt"):
            continue
        rel = os.path.relpath(os.path.join(dp, f), J)
        code = re.sub(r"/\*.*?\*/", lambda m: "\n" * m.group(0).count("\n"), open(os.path.join(dp, f), encoding="utf-8").read(), flags=re.S)
        lines_ = [re.sub(r"//[^\n]*", "", l) for l in code.split("\n")]
        for i, l in enumerate(lines_):
            if REQ in l or "REQUEST_IGNORE_BATTERY_OPTIMIZATIONS\"" in l:
                uses.append("%s:%d" % (rel, i + 1))
                # guarded = the guard on this line, or on the line just before when that line ends with "," (the same
                # guarded call's argument list continues here, e.g. battery()'s `else if (...batteryRequest()) item(...,`)
                prev = lines_[i - 1].rstrip() if i else ""
                if "BuildFlavor.batteryRequest()" not in l and not ("BuildFlavor.batteryRequest()" in prev and prev.endswith(",")):
                    unguarded.append("%s:%d" % (rel, i + 1))
check("P7 ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS used at exactly 2 sites, both in alarm/HealthChecks.kt",
      len(uses) == 2 and all(u.startswith("alarm/HealthChecks.kt:") for u in uses), str(uses))
check("P7 every ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS use is guarded by BuildFlavor.batteryRequest() (same line or its call's previous line)", not unguarded, str(unguarded))
n_bg = sum(open(os.path.join(dp, f), encoding="utf-8").read().count("BuildFlavor.batteryRequest(")
           for dp, _, fs in os.walk(J) for f in fs if f.endswith(".kt") and f != "BuildFlavor.kt")
check("P7 exactly 2 BuildFlavor.batteryRequest() call sites", n_bg == 2, "found %d" % n_bg)
hc = open(os.path.join(J, "alarm/HealthChecks.kt"), encoding="utf-8").read()
mb = re.search(r"\n    fun battery\(ctx: Context\): HealthItem \{\n(.*?)\n    \}\n", hc, re.S)
body = mb.group(1) if mb else ""
hh = re.search(r"else if \(com\.lulabs\.wakelu\.BuildFlavor\.batteryRequest\(\)\) item\([^\n]*R\.string\.h_batt_d\),\n\s*Intent\(Settings\.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkgUri\(ctx\)\), R\.string\.h_fix_allow\)", body)
pl = re.search(r"\n\s*else item\(ctx, \"battery\", HealthStatus\.WARN, R\.string\.h_batt_warn_t, ctx\.getString\(R\.string\.h_batt_d\),\n\s*Intent\(Settings\.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS\), R\.string\.h_fix_open\)$", body)
check("P7 battery(): household branch = the one-tap request + Allow (unchanged)", hh is not None, body[:300])
check("P7 battery(): Play branch = ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS (no package uri) + Open settings", pl is not None, body[-300:])
mo = re.search(r"firstResolvable\(ctx, miBattery, ([^\n]*)\) \{", hc)
check("P7 oem() HyperOS battery fallback: request only when batteryRequest(), else null (= app details)",
      mo is not None and mo.group(1) == "if (com.lulabs.wakelu.BuildFlavor.batteryRequest()) Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkgUri(ctx)) else null",
      mo.group(1) if mo else "no miBattery call")
check("P7 household --print-perms has REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, play doesn't", BATT in hp and BATT not in pp)
# Play overlay: h_batt_d (Alarm check battery text) points at the list, EN + zh
ovt = {}
for d in ("values", "values-zh-rTW"):
    for f in os.listdir(os.path.join(ov, d)):
        for e in ET.parse(os.path.join(ov, d, f)).getroot():
            ovt[(d, e.get("name"))] = e.text or ""
check("P7 play overlay overrides h_batt_d in EN + zh (the list hint)",
      ("values", "h_batt_d") in ovt and ("values-zh-rTW", "h_batt_d") in ovt
      and "show all apps" in ovt[("values", "h_batt_d")] and "所有應用程式" in ovt[("values-zh-rTW", "h_batt_d")],
      str({k: v for k, v in ovt.items() if k[1] == "h_batt_d"}))
# negatives
neg2 = os.path.join(base, "neg2.xml")
open(neg2, "w", encoding="utf-8").write(open(os.path.join(ROOT, "app/src/main/AndroidManifest.xml"), encoding="utf-8").read().replace(
    '<uses-permission android:name="android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS" />', ""))
r = subprocess.run([sys.executable, "tools/play_flavor.py", "manifest", neg2, neg2 + ".out"], capture_output=True, text=True)
check("P7 transform refuses a manifest without REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
      r.returncode != 0 and "REQUEST_IGNORE_BATTERY_OPTIMIZATIONS" in r.stderr, r.stderr.strip()[-200:])
negbf = os.path.join(base, "BuildFlavor.kt")
open(negbf, "w", encoding="utf-8").write(bfh.replace(pf.FLAVOR_BATT_OLD, ""))
try:
    pf.transform_flavor(negbf); refused = False
except SystemExit:
    refused = True
check("P7 flavor transform refuses a BuildFlavor without the BATTERY_REQUEST = true line", refused)

shutil.rmtree(base, ignore_errors=True)
summary = "V10 PLAY cases=%d passed=%d failures=%d\n%s\nRESULT %s\n" % (
    cases, cases - len(fails), len(fails), "\n".join("FAIL " + f for f in fails), "OK" if not fails else "FAILED")
open(os.path.join(OUT, "summary.txt"), "w").write(summary)
print(summary)
sys.exit(0 if not fails else 1)

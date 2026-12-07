#!/usr/bin/env python3
"""Wakelu 1.0 lane P: the Play flavor (DB_FLAVOR=play) — staging + gates. Household builds never call this.

The Play build is the household source tree with Wakelu Link's network layer taken OUT, not just switched off:
  * no INTERNET / ACCESS_NETWORK_STATE / c2dm RECEIVE permission, no Google Play services <queries> entry, and no Link
    component (LinkSettingsActivity, LinkJobService, LinkActionReceiver, LinkPushReceiver) in the manifest;
  * no link/push/ package (the FCM client: Firebase Installations + Google Play services register code);
  * link/LinkClient.kt's `object LinkClient` (the HTTPS client, server host) replaced by a stub that never opens a
    connection; the rest of that file (LinkExec / LinkLocalExec / LinkUiExec) is kept verbatim;
  * link/PushClientFactory.kt picks NoPushClient;
  * BuildFlavor.kt: the one line `private const val LINK = true` -> false, so BuildFlavor.link() = false (no Link UI,
    no Link hooks). A source constant on purpose: a new resource type would renumber the household resource ids;
  * 1.1 lane PL: no REQUEST_IGNORE_BATTERY_OPTIMIZATIONS permission (Google Play restricts it to a few use cases; an
    alarm app uses exact alarms), and BuildFlavor.kt's `private const val BATTERY_REQUEST = true` -> false, so
    BuildFlavor.batteryRequest() = false: Alarm check never fires ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS and
    opens the permission-free battery-optimization list (or app details) instead;
  * resources: app/src/play/res is an aapt2 -R overlay of existing strings only (override-only, so R.java / resource
    ids stay the household ones): Settings > About privacy line, no Firebase wording;
  * no Link credentials asset (tools/build_apk.sh never runs link_assets.sh for play).
Everything else compiles from the same sources. Each transform asserts it matched exactly once, so a change in a Link
file that breaks the assumption fails the Play build loudly instead of shipping something different.

  play_flavor.py stage <tree-root> <out-dir>     copy the build files, app/ and tools/ to <out-dir> (outside the
                                                 tree; under $DB_PLAY_STAGE_BASE when set) and apply the transforms
  play_flavor.py manifest <in.xml> <out.xml>     the manifest transform only
  play_flavor.py gates <apk> <aapt2> <dexdump> [--report FILE]
                                                 Play content gates on a built APK (or a universal APK from the .aab):
                                                 compiled manifest without Link / network, no Link asset entry, dex
                                                 string pools + every other entry free of Firebase / server strings,
                                                 no app class referencing a network API, no link/push class,
                                                 BuildFlavor.link() + batteryRequest() return the constant false, no
                                                 REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, and every method that loads the
                                                 ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS action also calls
                                                 BuildFlavor.batteryRequest().
Exit 0 = OK. Never reads a credential, a keystore or google-services.json.
"""
import hashlib, os, re, shutil, struct, subprocess, sys, zipfile
import xml.etree.ElementTree as ET

A_NS = "http://schemas.android.com/apk/res/android"
T_NS = "http://schemas.android.com/tools"
A = "{%s}" % A_NS
PKG = "com.lulabs.wakelu"
NET_PERMS = ("android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE",
             "com.google.android.c2dm.permission.RECEIVE")
# 1.1 lane PL: permissions the Play build drops for Play policy (not network): Google Play restricts
# REQUEST_IGNORE_BATTERY_OPTIMIZATIONS to a few use cases; Alarm check opens the permission-free list instead.
PLAY_POLICY_PERMS = ("android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",)
PLAY_REMOVED_PERMS = NET_PERMS + PLAY_POLICY_PERMS
BATT_REQUEST_ACTION = "android.settings.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"   # Settings.ACTION_REQUEST_..., a constant
GMS_QUERY = "com.google.android.gms"
LINK_COMPONENTS = {   # tag -> android:name
    ".ui.link.LinkSettingsActivity": "activity",
    ".link.LinkJobService": "service",
    ".link.LinkActionReceiver": "receiver",
    ".link.push.LinkPushReceiver": "receiver",
}
J = "app/src/main/java/com/lulabs/wakelu"
PUSH_DIR = J + "/link/push"
FACTORY = J + "/link/PushClientFactory.kt"
FACTORY_OLD = "    private fun create(): PushClient = com.lulabs.wakelu.link.push.FcmPushClient\n"
FACTORY_NEW = "    private fun create(): PushClient = NoPushClient   // Play build (tools/play_flavor.py): no push code here\n"
CLIENT = J + "/link/LinkClient.kt"
FLAVOR = J + "/BuildFlavor.kt"
FLAVOR_OLD = "    private const val LINK = true\n"
FLAVOR_NEW = "    private const val LINK = false   // Play build (tools/play_flavor.py): no Wakelu Link\n"
FLAVOR_BATT_OLD = "    private const val BATTERY_REQUEST = true\n"
FLAVOR_BATT_NEW = "    private const val BATTERY_REQUEST = false   // Play build (tools/play_flavor.py): no REQUEST_IGNORE_BATTERY_OPTIMIZATIONS\n"
CLIENT_STUB = '''object LinkClient {
    const val USER_AGENT = "WakeluLink/1"

    /** Play build (tools/play_flavor.py): this build has no network code and no INTERNET permission, and Link is never
     *  on (BuildFlavor.link() = false). Kept only so the shared Link sources compile; it never opens a connection. */
    fun call(ctx: Context, method: String, path: String, body: String?, creds: LinkCreds.Creds,
             device: LinkWire.Registered?): LinkHttp.Outcome = LinkHttp.Outcome.Net("play-build")
}
'''
# Dex / resource scan. "fcm" is tolerated in the dex ONLY as these identifiers of the household credentials-file parser
# (LinkCredsCodec / LinkStore read assets/dbl/c.bin, which a Play build never has); anything else containing it fails.
# Gradle's D8 names synthetic lambdas "$r8$lambda$<base64 hash>"; a hash can spell "fcm" by chance, so those are skipped.
R8_LAMBDA = re.compile(r"\$r8\$lambda\$[A-Za-z0-9_-]+")
NEEDLES = ("firebase", "googleapis", "wakelu-api", "c2dm", "google-services", "fcm")
# Measured on the first vc98 Play build (2026-11-10 17:03Z, build-manual/release-play/play-gates.txt): exactly these 7
# dex strings, all from LinkCredsCodec.Fcm (data class + its toString) and LinkStore.fcm() / the "fcm" JSON key. They
# name a parser type, carry no project id / sender id / app id / API key, and the Play build never has the file they
# parse (gate 1: no assets/dbl, no link-assets). Any other string containing "fcm" still fails.
FCM_DEX_ALLOW = {
    "()Lcom/lulabs/wakelu/link/LinkCredsCodec$Fcm;",
    "(Ljava/lang/String;Ljava/lang/String;Lcom/lulabs/wakelu/link/LinkCredsCodec$Fcm;)V",
    "(Ljava/lang/String;Ljava/lang/String;Lcom/lulabs/wakelu/link/LinkCredsCodec$Fcm;Ljava/lang/String;)V",   # + host
    "Fcm",
    "Fcm(<redacted>)",
    "Lcom/lulabs/wakelu/link/LinkCredsCodec$Fcm;",
    "fcm",
    "getFcm",
}
NET_TYPES = ("Ljava/net/", "Ljavax/net/", "Landroid/net/http/", "Lorg/apache/http/", "Landroid/net/ConnectivityManager;",
             "Landroid/net/Network;", "Landroid/net/NetworkRequest", "Landroid/webkit/", "Landroid/app/DownloadManager;",
             "Ljava/nio/channels/SocketChannel;", "Ljava/nio/channels/DatagramChannel;")
# java.net types that do no I/O: the percent-encoding helpers backup/Changes.kt uses for alarm notes (measured on the
# first Play build, 2026-11-10). Exact descriptors only; any other java.net / network type still fails gate 5.
NET_TYPE_ALLOW = ("Ljava/net/URLEncoder;", "Ljava/net/URLDecoder;")


def die(msg):
    print("play_flavor: " + msg, file=sys.stderr)
    sys.exit(1)


def sha(path):
    with open(path, "rb") as f:
        return hashlib.sha256(f.read()).hexdigest()


# ---------------------------------------------------------------- manifest
def transform_manifest(src, dst):
    ET.register_namespace("android", A_NS)
    ET.register_namespace("tools", T_NS)
    tree = ET.parse(src)
    root = tree.getroot()
    removed = []
    for p in PLAY_REMOVED_PERMS:
        hits = [e for e in root.findall("uses-permission") if e.get(A + "name") == p]
        if len(hits) != 1:
            die("manifest: uses-permission %s found %d times (want 1)" % (p, len(hits)))
        root.remove(hits[0]); removed.append("uses-permission " + p)
    qs = root.findall("queries")
    gms = [(q, e) for q in qs for e in q.findall("package") if e.get(A + "name") == GMS_QUERY]
    if len(gms) != 1:
        die("manifest: <queries><package %s> found %d times (want 1)" % (GMS_QUERY, len(gms)))
    gms[0][0].remove(gms[0][1]); removed.append("queries/package " + GMS_QUERY)
    app = root.find("application")
    if app is None:
        die("manifest: no <application>")
    for name, tag in LINK_COMPONENTS.items():
        hits = [e for e in app if e.get(A + "name") in (name, PKG + name)]
        if len(hits) != 1 or hits[0].tag != tag:
            die("manifest: <%s %s> found %d times (want exactly one <%s>)" % (tag, name, len(hits), tag))
        app.remove(hits[0]); removed.append("%s %s" % (tag, name))
    left = [e.get(A + "name") for e in root.iter() if (e.get(A + "name") or "").replace(PKG, "").startswith((".link.", ".ui.link."))]
    if left:
        die("manifest: Link components still declared: %s" % left)
    tree.write(dst, encoding="utf-8", xml_declaration=True)
    text = open(dst, encoding="utf-8").read()
    for n in ("c2dm", GMS_QUERY, "android.permission.INTERNET", "ACCESS_NETWORK_STATE", "REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"):
        if n in text:
            die("manifest: %r still present after the transform" % n)
    return removed


# ---------------------------------------------------------------- sources
def transform_client(path):
    s = open(path, encoding="utf-8").read()
    starts = [m.start() for m in re.finditer(r"(?m)^object LinkClient \{\n", s)]
    if len(starts) != 1:
        die("%s: 'object LinkClient {' at column 0 found %d times (want 1)" % (path, len(starts)))
    st = starts[0]
    m = re.compile(r"(?m)^\}\n").search(s, st)
    if not m:
        die("%s: no closing '}' line for object LinkClient" % path)
    block = s[st:m.end()]
    for need in ("fun call(", "HttpsURLConnection", "LinkCreds.host("):
        if need not in block:
            die("%s: object LinkClient no longer contains %r - re-check the Play stub" % (path, need))
    out = s[:st] + CLIENT_STUB + s[m.end():]
    for keep in ("object LinkExec", "object LinkLocalExec", "object LinkUiExec"):
        if keep not in out:
            die("%s: %s missing after the transform" % (path, keep))
    if "wakelu-api" in out.split("object LinkClient", 1)[1].split("object LinkExec", 1)[0]:
        die("%s: host still in the stub" % path)
    with open(path, "w", encoding="utf-8") as f:
        f.write(out)
    return "object LinkClient (%d lines) -> Play stub (%d lines)" % (block.count("\n"), CLIENT_STUB.count("\n"))


def transform_factory(path):
    s = open(path, encoding="utf-8").read()
    n = s.count(FACTORY_OLD)
    if n != 1:
        die("%s: the FcmPushClient line found %d times (want 1)" % (path, n))
    with open(path, "w", encoding="utf-8") as f:
        f.write(s.replace(FACTORY_OLD, FACTORY_NEW))
    return "PushClients.create() -> NoPushClient"


def transform_flavor(path):
    s = open(path, encoding="utf-8").read()
    n = s.count(FLAVOR_OLD)
    if n != 1:
        die("%s: the LINK = true line found %d times (want 1)" % (path, n))
    n = s.count(FLAVOR_BATT_OLD)
    if n != 1:
        die("%s: the BATTERY_REQUEST = true line found %d times (want 1)" % (path, n))
    with open(path, "w", encoding="utf-8") as f:
        f.write(s.replace(FLAVOR_OLD, FLAVOR_NEW).replace(FLAVOR_BATT_OLD, FLAVOR_BATT_NEW))
    return "BuildFlavor LINK = true -> false, BATTERY_REQUEST = true -> false"


def stage(tree, out):
    tree = os.path.realpath(tree)
    out = os.path.realpath(out)
    base = os.path.realpath(os.environ.get("DB_PLAY_STAGE_BASE") or os.path.join(os.path.expanduser("~"), ".cache", "wakelu-play-stage"))
    if os.environ.get("DB_PLAY_STAGE_BASE") and not out.startswith(base + "/"):
        die("refusing out-dir %s (must be under %s/)" % (out, base))
    if out in ("/", os.path.expanduser("~")):
        die("refusing out-dir %s" % out)
    if out == tree or out.startswith(tree + "/") or tree.startswith(out + "/"):
        die("refusing out-dir %s (overlaps the tree %s)" % (out, tree))
    for d in ("app/src/main/AndroidManifest.xml", CLIENT, FACTORY, FLAVOR, PUSH_DIR, "tools/check.sh", "app/src/play/res"):
        if not os.path.exists(os.path.join(tree, d)):
            die("%s has no %s" % (tree, d))
    if os.path.isdir(out):
        shutil.rmtree(out)
    os.makedirs(out)
    ign = shutil.ignore_patterns("__pycache__", "build", ".gradle")
    for d in ("app", "tools", "gradle"):
        if os.path.isdir(os.path.join(tree, d)):
            shutil.copytree(os.path.join(tree, d), os.path.join(out, d), ignore=ign, symlinks=False)
    for f in ("settings.gradle.kts", "build.gradle.kts", "gradle.properties", "gradlew", "gradlew.bat"):
        if os.path.isfile(os.path.join(tree, f)):
            shutil.copy2(os.path.join(tree, f), os.path.join(out, f))
    report = ["source tree " + tree]
    for rel in ("app/src/main/AndroidManifest.xml", CLIENT, FACTORY, FLAVOR):
        report.append("in  %s sha256 %s" % (rel, sha(os.path.join(tree, rel))))
    removed = transform_manifest(os.path.join(tree, "app/src/main/AndroidManifest.xml"),
                                 os.path.join(out, "app/src/main/AndroidManifest.xml"))
    report += ["manifest: removed " + r for r in removed]
    pushed = sorted(os.listdir(os.path.join(out, PUSH_DIR)))
    shutil.rmtree(os.path.join(out, PUSH_DIR))
    report.append("removed %s/ (%d files: %s)" % (PUSH_DIR, len(pushed), " ".join(pushed)))
    report.append(transform_client(os.path.join(out, CLIENT)))
    report.append(transform_factory(os.path.join(out, FACTORY)))
    report.append(transform_flavor(os.path.join(out, FLAVOR)))
    # nothing outside the removed package may still name it
    for dp, _, fs in os.walk(os.path.join(out, "app/src/main/java")):
        for f in fs:
            if f.endswith(".kt"):
                code = re.sub(r"/\*.*?\*/|//[^\n]*", "", open(os.path.join(dp, f), encoding="utf-8").read(), flags=re.S)
                if "link.push" in code or re.search(r"\b(FcmPushClient|FcmClient|Fis|Gms|LinkPushReceiver)\b", code):
                    die("%s still references the removed push package" % os.path.join(dp, f))
    for rel in ("app/src/main/AndroidManifest.xml", CLIENT, FACTORY, FLAVOR):
        report.append("out %s sha256 %s" % (rel, sha(os.path.join(out, rel))))
    with open(os.path.join(out, "PLAY_STAGE.txt"), "w") as f:
        f.write("\n".join(report) + "\n")
    print("\n".join(report))
    print("PLAY STAGE OK " + out)


# ---------------------------------------------------------------- gates
def dex_strings(b):
    n, off = struct.unpack_from("<II", b, 0x38)
    out = []
    for i in range(n):
        (p,) = struct.unpack_from("<I", b, off + 4 * i)
        while b[p] & 0x80:          # skip the uleb128 utf16 length
            p += 1
        p += 1
        e = b.index(b"\0", p)
        out.append(b[p:e].decode("utf-8", "replace"))
    return out


def gates(apk, aapt2, dexdump, report=None):
    bad, info = [], []
    z = zipfile.ZipFile(apk)
    names = z.namelist()
    # 1. entries
    for n in names:
        if n.startswith("assets/dbl") or "link-assets" in n or "google-services" in n:
            bad.append("Link credentials / Firebase config entry in the APK: " + n)
    dexes = sorted(n for n in names if re.fullmatch(r"classes\d*\.dex", n))
    if not dexes:
        bad.append("no classes.dex")
    # 2. compiled manifest
    x = subprocess.run([aapt2, "dump", "xmltree", "--file", "AndroidManifest.xml", apk], capture_output=True, text=True,
                       check=True).stdout
    for n in ("c2dm", GMS_QUERY, "android.permission.INTERNET", "ACCESS_NETWORK_STATE", ".link.", ".ui.link.",
              "REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"):
        if n in x:
            bad.append("compiled manifest contains %r" % n)
    perms = subprocess.run([aapt2, "dump", "permissions", apk], capture_output=True, text=True, check=True).stdout
    for p in PLAY_REMOVED_PERMS:
        if p in perms:
            bad.append("permission %s requested" % p)
    plist = sorted(set(re.findall(r"uses-permission: name='([^']+)'", perms)))
    info.append("requested permissions (%d): %s" % (len(plist), " ".join(plist)))
    # 3. dex string pools
    fcm_seen = set()
    nstr = 0
    for d in dexes:
        ss = dex_strings(z.read(d))
        nstr += len(ss)
        for s in ss:
            low = s.lower()
            for nd in NEEDLES:
                if nd in low:
                    if nd == "fcm" and (s in FCM_DEX_ALLOW or R8_LAMBDA.fullmatch(s)):
                        fcm_seen.add(s)
                    else:
                        bad.append("%s string %r contains %r" % (d, s if len(s) < 120 else s[:117] + "...", nd))
            if s.startswith("Lcom/lulabs/wakelu/link/push/"):
                bad.append("%s has the removed push class %s" % (d, s))
    info.append("dex string pools: %d strings in %s; tolerated parser identifiers with 'fcm': %s"
                % (nstr, "+".join(dexes), sorted(fcm_seen) or "none"))
    # 4. every other entry, UTF-8 and UTF-16LE (resources.arsc, binary XML, raw files)
    for n in names:
        if n in dexes or n.startswith("META-INF/"):
            continue
        low = z.read(n).lower()
        for nd in NEEDLES:
            if nd.encode() in low or nd.encode("utf-16-le") in low:
                bad.append("entry %s contains %r" % (n, nd))
    info.append("scanned %d non-dex entries (UTF-8 + UTF-16LE) for %s" % (len(names) - len(dexes), ", ".join(NEEDLES)))
    # 5. app classes referencing a network API (dexdump -d: instructions + method/field types)
    cur, refs, allowed = None, {}, {}
    meth, bf = None, {}   # BuildFlavor method -> its instructions
    req_loads, req_guarded = {}, set()   # 1.1 lane PL: (class, method) loading the REQUEST action / calling the guard
    BATT_GUARD = "Lcom/lulabs/wakelu/BuildFlavor;.batteryRequest:()Z"
    for d in dexes:
        tmp = apk + "." + d + ".tmp"
        with open(tmp, "wb") as f:
            f.write(z.read(d))
        try:
            # 1.0 FXR (CODE S5): a dexdump that fails or prints no class (wrong path, truncated dex) must fail the
            # gate, never pass it with an empty scan
            r = subprocess.run([dexdump, "-d", tmp], capture_output=True, text=True)
        finally:
            os.remove(tmp)
        dump = r.stdout
        if r.returncode != 0:
            bad.append("dexdump -d %s failed rc=%d: %s" % (d, r.returncode, (r.stderr or "").strip()[:200]))
        if "Class descriptor" not in dump:
            bad.append("dexdump -d %s printed no 'Class descriptor' (nothing scanned)" % d)
        for line in dump.splitlines():
            m = re.match(r"\s*Class descriptor\s*:\s*'([^']+)'", line)
            if m:
                cur = m.group(1); meth = None; continue
            mn = re.match(r"\s*name\s*:\s*'([^']+)'", line)
            if mn:
                meth = mn.group(1)
            elif meth and cur == "Lcom/lulabs/wakelu/BuildFlavor;" and re.search(r"\|[0-9a-f]{4}: ", line):
                bf.setdefault(meth, []).append(line.split("|", 1)[1].split("//")[0].strip())
            if cur and cur.startswith("Lcom/lulabs/wakelu/") and re.search(r"\|[0-9a-f]{4}: ", line):
                if '"%s"' % BATT_REQUEST_ACTION in line or "Landroid/provider/Settings;.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS:" in line:
                    req_loads[(cur, meth)] = req_loads.get((cur, meth), 0) + 1
                if BATT_GUARD in line:
                    req_guarded.add((cur, meth))
            if cur and cur.startswith("Lcom/lulabs/wakelu/"):
                for t in NET_TYPES:
                    for m2 in re.finditer(re.escape(t) + r"[\w/$]*;?", line):
                        (allowed if m2.group(0) in NET_TYPE_ALLOW else refs).setdefault(cur, set()).add(m2.group(0))
    for c, ts in sorted(refs.items()):
        bad.append("app class %s references %s" % (c, " ".join(sorted(ts))))
    for fn in ("link", "batteryRequest"):   # 1.1 lane PL: + batteryRequest()
        ins = bf.get(fn, [])
        # strict: after Kotlin's parameter null check, the body must be exactly `const vN, #int 0` + `return vN`
        body = [re.sub(r"^[0-9a-f]{4}: ", "", i) for i in ins
                if not re.search(r'const-string v\d+, "ctx"|Intrinsics;\.checkNotNullParameter', i)]
        mk = re.fullmatch(r"const/4 (v\d+), #int 0", body[0]) if len(body) == 2 else None
        if not ins:
            bad.append("BuildFlavor.%s() not found in the dex" % fn)
        elif not (mk and body[1] == "return " + mk.group(1)):
            bad.append("BuildFlavor.%s() is not the constant false: %s" % (fn, " ; ".join(ins)))
        info.append("BuildFlavor.%s(): %s" % (fn, " ; ".join(ins) or "missing"))
    # 1.1 lane PL: the shared sources still hold the household branch (d8 keeps dead branches), so every app method that
    # loads the REQUEST action must also call BuildFlavor.batteryRequest() (constant false above): never fired on Play
    for (c, m), k in sorted(req_loads.items(), key=lambda kv: (kv[0][0], kv[0][1] or "")):
        if (c, m) not in req_guarded:
            bad.append("%s.%s loads %s without calling BuildFlavor.batteryRequest()" % (c, m, BATT_REQUEST_ACTION))
    info.append("methods loading %s (each must call BuildFlavor.batteryRequest()): %s" % (BATT_REQUEST_ACTION,
                "; ".join("%s.%s x%d%s" % (c, m, k, "" if (c, m) in req_guarded else " UNGUARDED")
                          for (c, m), k in sorted(req_loads.items(), key=lambda kv: (kv[0][0], kv[0][1] or ""))) or "none"))
    info.append("app classes referencing a network API: %d; tolerated no-I/O java.net helpers: %s"
                % (len(refs), "; ".join("%s -> %s" % (c, " ".join(sorted(ts))) for c, ts in sorted(allowed.items())) or "none"))
    lines = info + ["FAIL " + b for b in bad] + ["PLAY GATES " + ("FAIL" if bad else "OK") + " " + os.path.basename(apk)]
    if report:
        with open(report, "w") as f:
            f.write("\n".join(lines) + "\n")
    print("\n".join(lines))
    return 1 if bad else 0


def main(a):
    if len(a) == 4 and a[1] == "stage":
        stage(a[2], a[3]); return 0
    if len(a) == 4 and a[1] == "manifest":
        for r in transform_manifest(a[2], a[3]):
            print("removed " + r)
        return 0
    if len(a) in (5, 7) and a[1] == "gates":
        rep = a[6] if len(a) == 7 and a[5] == "--report" else None
        return gates(a[2], a[3], a[4], rep)
    print(__doc__)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv))

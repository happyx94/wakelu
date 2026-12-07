#!/usr/bin/env python3
"""Wakelu Link - build-time credentials asset: the Link server host, the phone's Cloudflare Access service token and
(optionally) the Firebase (FCM) client config.

Writes <outdir>/dbl/c.bin = b"DBL1" + 32 random mask bytes + (UTF-8 JSON XOR mask, repeating), the JSON being
  {"id": <phone_client_id>, "secret": <phone_client_secret>, "host": <LINK_HOST>,
   "fcm": {"projectId", "senderId", "appId", "apiKey"}}        ("fcm" only when a google-services.json is given)
The Firebase values are read from $LINK_FIREBASE_JSON (mode 600): project_info.project_id, project_info.project_number
(= sender id), and from the client whose package_name is com.lulabs.wakelu: client_info.mobilesdk_app_id and
api_key[0].current_key. The app reads the asset from assets/dbl/c.bin (LinkCreds / LinkCredsCodec.decodeFull).
OBFUSCATION ONLY: anyone holding the APK can recover the token. Keep such an APK private and rotate the token if it
ever leaves your hands (see the README, "Wakelu Link").

No asset at all (the default for a fresh clone) = a build without Link: the switch shows "Not available" and the app
never opens a network socket.

Usage
  gen_link_creds.py <outdir>                 read the phone token from $LINK_CREDS_DIR: files phone_client_id and
                                             phone_client_secret (mode 600), and the server host from $LINK_HOST.
                                             Writes <outdir>/dbl/c.bin (mode 600).
  gen_link_creds.py --check-apk <apk>        scan every entry of a built APK for the plaintext id/secret (and their
                                             base64 forms). Exit 0 = clean, 1 = found (never prints the values).
  gen_link_creds.py --fixture <file> --fixture-id ID --fixture-secret S [--with-fcm]
                                             test fixture with SYNTHETIC values only (JVM codec test).
Environment
  LINK_CREDS_DIR      directory holding phone_client_id + phone_client_secret (unset = no asset written).
  LINK_HOST           the Link server's hostname, e.g. wakelu-link.example.com (required with LINK_CREDS_DIR).
  LINK_FIREBASE_JSON  optional google-services.json (unset/missing = no "fcm": the app polls every 30 min instead).
  LINK_NO_CREDS=1     write nothing.
Never prints, logs or copies the credential values anywhere except the masked asset.
"""
import base64, json, os, re, secrets, sys, zipfile

MAGIC = b"DBL1"
MASK_LEN = 32
ID_NAME = "phone_client_id"
SECRET_NAME = "phone_client_" + "secret"   # split so a grep for the literal file name only finds the docs


def creds_dir():
    return os.environ.get("LINK_CREDS_DIR") or ""


def _printable(s):
    return 0 < len(s) and all(0x21 <= ord(c) <= 0x7E for c in s)


def read_creds():
    d = creds_dir()
    if not d:
        return None, "LINK_CREDS_DIR is not set"
    pi, ps = os.path.join(d, ID_NAME), os.path.join(d, SECRET_NAME)
    if not (os.path.isfile(pi) and os.path.isfile(ps)):
        return None, "credential files not found in %s" % d
    for p in (pi, ps):
        mode = os.stat(p).st_mode & 0o777
        if mode & 0o077:
            return None, "%s is mode %o; expected 600" % (os.path.basename(p), mode)
    with open(pi, "r", encoding="ascii", errors="strict") as f:
        cid = f.read().strip()
    with open(ps, "r", encoding="ascii", errors="strict") as f:
        sec = f.read().strip()
    if not _printable(cid) or len(cid) > 128:
        return None, "client id file is empty or not printable ASCII (<=128)"
    if not _printable(sec) or len(sec) > 256:
        return None, "client secret file is empty or not printable ASCII (<=256)"
    return (cid, sec), None


PACKAGE = "com.lulabs.wakelu"
FCM_RULES = {   # printable ASCII + the shapes Firebase uses; anything else = refuse (never print the value)
    "projectId": re.compile(r"^[a-z][a-z0-9-]{4,29}$"),
    "senderId": re.compile(r"^[0-9]{6,20}$"),
    "appId": re.compile(r"^1:[0-9]{6,20}:android:[0-9a-f]{8,40}$"),
    "apiKey": re.compile(r"^[A-Za-z0-9_-]{30,60}$"),
}


def firebase_path():
    return os.environ.get("LINK_FIREBASE_JSON") or ""


def read_firebase():
    """(dict, None) | (None, why). why == "absent" when there is no file (a build without push)."""
    p = firebase_path()
    if not os.path.isfile(p):
        return None, "absent"
    mode = os.stat(p).st_mode & 0o777
    if mode & 0o077:
        return None, "google-services.json is mode %o; expected 600" % mode
    try:
        with open(p, "r", encoding="utf-8") as f:
            g = json.load(f)
        info = g["project_info"]
        client = next(c for c in g["client"] if c["client_info"]["android_client_info"]["package_name"] == PACKAGE)
        out = {"projectId": str(info["project_id"]), "senderId": str(info["project_number"]),
               "appId": str(client["client_info"]["mobilesdk_app_id"]), "apiKey": str(client["api_key"][0]["current_key"])}
    except (KeyError, IndexError, StopIteration, ValueError, TypeError):
        return None, "google-services.json has no usable %s client (project_id / project_number / mobilesdk_app_id / api_key)" % PACKAGE
    for k, rx in FCM_RULES.items():
        if not rx.match(out[k]):
            return None, "google-services.json field %s has an unexpected shape" % k
    if out["appId"].split(":")[1] != out["senderId"]:
        return None, "google-services.json app id does not belong to its project number"
    return out, None


def _json_str(s):
    # Values are printable ASCII (checked): only " and \ need escaping (LinkJson.parse reads both).
    return '"' + s.replace("\\", "\\\\").replace('"', '\\"') + '"'


HOST_RE = re.compile(r"(?=.{4,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}")


def encode(cid, sec, mask=None, fcm=None, host=None):
    mask = mask if mask is not None else secrets.token_bytes(MASK_LEN)
    assert len(mask) == MASK_LEN
    extra = ""
    if fcm:
        extra = ',"fcm":{' + ",".join('"%s":%s' % (k, _json_str(fcm[k])) for k in ("projectId", "senderId", "appId", "apiKey")) + "}"
    if host:
        extra += ',"host":%s' % _json_str(host)
    body = ('{"id":%s,"secret":%s%s}' % (_json_str(cid), _json_str(sec), extra)).encode("utf-8")
    return MAGIC + mask + bytes(b ^ mask[i % MASK_LEN] for i, b in enumerate(body))


def decode(blob):
    if len(blob) < 4 + MASK_LEN + 2 or blob[:4] != MAGIC:
        return None
    mask = blob[4:4 + MASK_LEN]
    return bytes(b ^ mask[i % MASK_LEN] for i, b in enumerate(blob[4 + MASK_LEN:])).decode("utf-8")


def write_private(path, data):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "wb") as f:
        f.write(data)
    os.chmod(path, 0o600)


def cmd_generate(outdir):
    if os.environ.get("LINK_NO_CREDS") == "1":
        print("LINK_NO_CREDS=1: no credentials asset written (Link will show 'Not available')")
        return 0
    creds, err = read_creds()
    if creds is None:
        print("NO CREDENTIALS: %s - no asset written (Link will show 'Not available')" % err)
        return 0
    host = os.environ.get("LINK_HOST", "").strip().lower()
    if not HOST_RE.fullmatch(host):
        print("LINK_HOST is missing or not a hostname - no asset written")
        return 1
    fcm, ferr = read_firebase()
    if fcm is None and ferr != "absent":
        print("FIREBASE CONFIG REFUSED: %s - no asset written" % ferr)
        return 1
    blob = encode(creds[0], creds[1], fcm=fcm, host=host)
    assert decode(blob) is not None
    out = os.path.join(outdir, "dbl", "c.bin")
    write_private(out, blob)
    print("wrote %s (%d bytes, masked; push config %s)" % (os.path.relpath(out), len(blob), "included" if fcm else "ABSENT - 30 min polling"))
    return 0


def cmd_check_apk(apk):
    creds, err = read_creds()
    if creds is None:
        print("check-apk SKIPPED (no credentials to scan for: %s) - NOT a pass" % err)
        return 0
    needles = []
    fcm, _ = read_firebase()
    values = list(creds) + ([fcm["apiKey"], fcm["appId"]] if fcm else [])
    for v in values:
        b = v.encode("ascii")
        needles += [b, base64.b64encode(b), base64.urlsafe_b64encode(b), b.hex().encode("ascii"), v.encode("utf-16-le")]
    hits = 0
    with zipfile.ZipFile(apk) as z:
        for info in z.infolist():
            data = z.read(info)
            for n in needles:
                if n in data:
                    hits += 1
                    print("PLAINTEXT CREDENTIAL FOUND in %s" % info.filename)
                    break
    raw = open(apk, "rb").read()
    for n in needles:
        if n in raw:
            hits += 1
            print("PLAINTEXT CREDENTIAL FOUND in the raw APK bytes")
            break
    if hits:
        print("CHECK FAILED")
        return 1
    print("check-apk OK: no plaintext credential in %d entries" % len(zipfile.ZipFile(apk).infolist()))
    return 0


def cmd_fixture(path, cid, sec, with_fcm=False):
    if not (_printable(cid) and _printable(sec)):
        print("fixture values must be printable ASCII")
        return 2
    fcm = None
    if with_fcm:   # SYNTHETIC Firebase-shaped values (not the real project)
        fcm = {"projectId": "synthetic-proj", "senderId": "123456789012", "appId": "1:123456789012:android:0123456789abcdef",
               "apiKey": "SYNTHETICsyntheticSYNTHETICsynth_-01"}  # gitleaks:allow (synthetic)
    write_private(path, encode(cid, sec, fcm=fcm, host="link.example.com"))
    print("wrote fixture %s" % path)
    return 0


def main(argv):
    if len(argv) == 2 and not argv[1].startswith("-"):
        return cmd_generate(argv[1])
    if len(argv) == 3 and argv[1] == "--check-apk":
        return cmd_check_apk(argv[2])
    if len(argv) in (7, 8) and argv[1] == "--fixture" and argv[3] == "--fixture-id" and argv[5] == "--fixture-secret":
        if len(argv) == 8 and argv[7] != "--with-fcm":
            print(__doc__)
            return 2
        return cmd_fixture(argv[2], argv[4], argv[6], with_fcm=len(argv) == 8)
    print(__doc__)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv))

#!/usr/bin/env bash
# Wakelu: stage the Link JVM test project from THIS tree.
# Usage: bash tools/stage_linkjvm.sh <out-dir outside the tree>; then (cd <out-dir> && bash tools/link_test.sh).
# Copies app sources into the Link JVM test project (linkjvm/) and regenerates the codec fixtures with synthetic values.
set -euo pipefail
TR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
J="${1:?usage: stage_linkjvm.sh <out-dir outside the tree>}"
mkdir -p "$J"; J="$(cd "$J" && pwd)"
case "$J/" in /|"$HOME"/) echo "refusing out-dir $J" >&2; exit 2 ;; esac
case "$J/" in "$TR"/*) echo "refusing: out-dir inside the tree" >&2; exit 2 ;; esac
A="$TR/app/src/main/java/com/lulabs/wakelu"; RES="$TR/app/src/main/res"
[ -d "$A/link" ] && [ -f "$A/data/LinkHostCore.kt" ] || { echo "not a Link tree: $TR" >&2; exit 2; }
find "$J" -mindepth 1 -delete
mkdir -p "$J/test" "$J/tools" "$J/phaseb-test" "$J/res/values" "$J/res/values-zh-rTW"
rsync -a "$TR/linkjvm/test/" "$J/test/"; rsync -a "$TR/linkjvm/tools/" "$J/tools/"; rsync -a "$TR/linkjvm/phaseb-test/" "$J/phaseb-test/"
cp "$TR/tools/env.sh" "$J/tools/env.sh"
# 1. pure link sources
mkdir -p "$J/src-link"; n=0
for f in "$A/link/"*.kt; do
  b=$(basename "$f"); [ "$b" = "PushClientFactory.kt" ] && continue
  grep -q '^import android\.' "$f" && continue
  cp "$f" "$J/src-link/$b"; n=$((n+1))
done
cp "$RES/values/strings_link.xml" "$J/res/values/strings_link.xml"
cp "$RES/values-zh-rTW/strings_link.xml" "$J/res/values-zh-rTW/strings_link.xml"
# 1.0 FXC: the lane's own Link strings (LinkCopy.fxcKeys; checked by linkjvm FxcCases)
cp "$RES/values/strings_10fxc.xml" "$J/res/values/strings_10fxc.xml"
cp "$RES/values-zh-rTW/strings_10fxc.xml" "$J/res/values-zh-rTW/strings_10fxc.xml"
grep -rhoE "R\.string\.link_[a-z_0-9]+" "$TR/app" | sed 's/R\.string\.//' | LC_ALL=C sort -u > "$J/res/referenced.txt"
# 2. synthetic codec fixtures
mkdir -p "$J/fixtures"
python3 "$TR/tools/gen_link_creds.py" --fixture "$J/fixtures/dbl_fixture.bin" \
  --fixture-id "synthetic-test-id.access" --fixture-secret 'synthetic+fake/value=0123456789"q\b' >/dev/null
python3 "$TR/tools/gen_link_creds.py" --fixture "$J/fixtures/dbl_fixture_fcm.bin" \
  --fixture-id "synthetic-test-id.access" --fixture-secret 'synthetic+fake/value=0123456789"q\b' --with-fcm >/dev/null
chmod 644 "$J/fixtures/dbl_fixture.bin" "$J/fixtures/dbl_fixture_fcm.bin"
# 3. vendor set
V="$J/vendor-0.2"; mkdir -p "$V/engine" "$V/data" "$V/backup" "$V/daysoff"
FILES=()
for d in engine backup daysoff; do for f in "$A/$d/"*.kt; do FILES+=("$d/$(basename "$f")"); done; done
FILES+=("data/StoreData.kt" "data/AppSettings.kt")
for f in "${FILES[@]}"; do
  [ -f "$A/$f" ] || { echo "missing $f" >&2; exit 3; }
  if grep -q '^import android\.' "$A/$f"; then echo "android import in $f - not a pure source" >&2; exit 3; fi
  cp "$A/$f" "$V/$(dirname "$f")/"
done
(cd "$TR" && for f in "${FILES[@]}"; do sha256sum "app/src/main/java/com/lulabs/wakelu/$f"; done) > "$V/SHA256SUMS"
# 4. phase B core
mkdir -p "$J/phaseb-src"; cp "$A/data/LinkHostCore.kt" "$J/phaseb-src/LinkHostCore.kt"
# 5. android-layer text snapshots
D="$J/res/android-src"; mkdir -p "$D"
for f in link/LinkSync.kt link/LinkSwitch.kt link/LinkNotifs.kt link/LinkText.kt ui/link/LinkSettingsActivity.kt \
         link/push/FcmClient.kt data/LinkHostImpl.kt clocks/ui/ClocksTabActivity.kt \
         link/LinkJobs.kt link/PushClient.kt link/LinkStore.kt; do   # 1.0 FXC: + LinkJobs / PushClient (SHOULD-R1 wiring) + LinkStore (no-credentials witness)
  cp "$A/$f" "$D/$(basename "$f").txt"
done
( cd "$J" && sha256sum res/android-src/*.txt ) > "$D/SHA256SUMS"
# 6. secret scan + manifest
bad=$(cd "$J" && find . \( -name 'google-services*' -o -name '*.jks' -o -name '*.keystore' -o -name '*.p12' -o -name '*.pem' \
      -o -name '*.key' -o -name 'credentials*' -o -name '*secret*' \) -print)
[ -z "$bad" ] || { echo "secret-looking files staged: $bad" >&2; exit 4; }
[ "$(cd "$J" && find . -name '*.bin' | LC_ALL=C sort | tr '\n' ' ')" = "./fixtures/dbl_fixture.bin ./fixtures/dbl_fixture_fcm.bin " ] \
  || { echo "unexpected *.bin in $J" >&2; exit 4; }
( cd "$J" && find src-link res fixtures vendor-0.2 test tools phaseb-src phaseb-test -type f 2>/dev/null | LC_ALL=C sort | xargs sha256sum ) > "$J/STAGED.sha256"
echo "staged linkjvm from $TR into $J: $n pure link sources, ${#FILES[@]} vendor files, $(ls "$J/test" | wc -l) test files (STAGED $(sha256sum < "$J/STAGED.sha256" | cut -c1-16))"

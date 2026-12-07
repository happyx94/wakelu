#!/usr/bin/env bash
# Wakelu: Timer / Stopwatch / World clock + their picker previews.
# Usage: bash tools/v10_wc_test.sh (from the tree root; toolchain from tools/env.sh). Exit 0 = all passed.
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source "$ROOT/tools/env.sh"
MAIN="com.lulabs.wakelu.test.v10wc.MainKt"
OUT="$ROOT/build-jvm/v10-wc"; rm -rf "$OUT/classes"; mkdir -p "$OUT/classes" "$OUT/results"
SRCS=()
for f in "$ROOT/test/jvm/v10_wc"/*.kt; do [ -f "$f" ] && SRCS+=("$f"); done
[ ${#SRCS[@]} -ge 2 ] || { echo "FAIL: test/jvm/v10_wc sources missing"; exit 3; }
if grep -l '^import android\.\|^import org\.json' "${SRCS[@]}" 2>/dev/null; then echo "FAIL: android/org.json import in a pure source (above)"; exit 3; fi
echo "host $(hostname) module v10-wc compiling ${#SRCS[@]} files"
T=$(date +%s)
nice -n 10 "$KOTLINC" $KJ "${SRCS[@]}" -classpath "$ANNOT" -jvm-target 1.8 -d "$OUT/classes" > "$OUT/kotlinc.log" 2>&1
rc=$?
grep -E 'error:|warning:' "$OUT/kotlinc.log" | sed "s#$ROOT/##" | head -80
[ $rc -eq 0 ] || { echo "FAIL: kotlinc rc=$rc"; exit 1; }
echo "kotlinc $(( $(date +%s) - T )) s"
java -Xmx700m -Dwakelu.root="$ROOT" -cp "$OUT/classes:$KSTDLIB" "$MAIN" "$OUT/results" "$@"
rc=$?
[ $rc -eq 0 ] && echo "V10 WC TESTS OK" || { echo "V10 WC TESTS FAILED rc=$rc"; exit 1; }

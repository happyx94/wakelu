#!/bin/bash
# Wakelu: JVM tests for the PURE Bedtime reminder planner (clocks/bed/BedtimePlan.kt), remote
# Usage: bash tools/clocks_bed_test.sh (from the tree root; toolchain from tools/env.sh). Exit 0 = all passed.
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source "$ROOT/tools/env.sh"
J="$ROOT/app/src/main/java/com/lulabs/wakelu"
FILES=("$J/clocks/bed/BedtimePlan.kt")
MAIN="com.lulabs.wakelu.test.clocks.bed.MainKt"
OUT="$ROOT/build-jvm/clocks-bed"; rm -rf "$OUT/classes"; mkdir -p "$OUT/classes" "$OUT/results"
SRCS=()
for f in "${FILES[@]}" "$ROOT/test/jvm/clocks_bed"/*.kt; do [ -f "$f" ] && SRCS+=("$f"); done
[ -f "$J/clocks/bed/BedtimePlan.kt" ] || { echo "FAIL: no clocks/bed/BedtimePlan.kt in this tree"; exit 3; }
if grep -l '^import android\.\|^import org\.json' "${SRCS[@]}" 2>/dev/null; then echo "FAIL: android/org.json import in a pure source (above)"; exit 3; fi
echo "host $(hostname) module clocks-bed compiling ${#SRCS[@]} files"
T=$(date +%s)
nice -n 10 "$KOTLINC" $KJ "${SRCS[@]}" -classpath "$ANNOT" -jvm-target 1.8 -d "$OUT/classes" > "$OUT/kotlinc.log" 2>&1
rc=$?
grep -E 'error:|warning:' "$OUT/kotlinc.log" | sed "s#$ROOT/##" | head -80
[ $rc -eq 0 ] || { echo "FAIL: kotlinc rc=$rc"; exit 1; }
echo "kotlinc $(( $(date +%s) - T )) s"
T=$(date +%s)
java -Xmx700m -Dwakelu.root="$ROOT" -cp "$OUT/classes:$KSTDLIB" "$MAIN" "$OUT/results" "$@"
rc=$?
echo "run $(( $(date +%s) - T )) s"
[ $rc -eq 0 ] && echo "CLOCKS bed TESTS OK" || { echo "CLOCKS bed TESTS FAILED rc=$rc"; exit 1; }

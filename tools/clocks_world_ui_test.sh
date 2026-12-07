#!/bin/bash
# Wakelu: JVM tests for the World clock's PURE UI text + strip + list helpers:
# Usage: bash tools/clocks_world_ui_test.sh (from the tree root; toolchain from tools/env.sh). Exit 0 = all passed.
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source "$ROOT/tools/env.sh"
J="$ROOT/app/src/main/java/com/lulabs/wakelu"
PURE=("$J/clocks/ui/world/WorldText.kt" "$J/clocks/ui/world/StripModel.kt" "$J/clocks/ui/world/ListMath.kt")
MAIN="com.lulabs.wakelu.test.clocks.world_ui.MainKt"
OUT="$ROOT/build-jvm/clocks-world-ui"; rm -rf "$OUT/classes"; mkdir -p "$OUT/classes" "$OUT/results"
SRCS=()
for f in "${PURE[@]}" "$J/clocks/world"/*.kt "$ROOT/test/jvm/clocks_world_ui"/*.kt; do
  [ -f "$f" ] || { echo "FAIL: missing $f"; exit 2; }
  SRCS+=("$f")
done
if grep -l '^import android\.\|^import org\.json' "${SRCS[@]}" 2>/dev/null; then echo "FAIL: android/org.json import in a pure source (above)"; exit 3; fi
echo "host $(hostname) module clocks-world-ui compiling ${#SRCS[@]} files"
T=$(date +%s)
nice -n 10 "$KOTLINC" $KJ "${SRCS[@]}" -classpath "$ANNOT" -jvm-target 1.8 -d "$OUT/classes" > "$OUT/kotlinc.log" 2>&1
rc=$?
grep -E 'error:|warning:' "$OUT/kotlinc.log" | sed "s#$ROOT/##" | head -80
[ $rc -eq 0 ] || { echo "FAIL: kotlinc rc=$rc"; exit 1; }
echo "kotlinc $(( $(date +%s) - T )) s"
java -Xmx700m -cp "$OUT/classes:$KSTDLIB" "$MAIN" "$OUT/results" "$ROOT"
rc=$?
[ $rc -eq 0 ] && echo "CLOCKS WORLD UI TESTS OK" || { echo "CLOCKS WORLD UI TESTS FAILED rc=$rc"; exit 1; }

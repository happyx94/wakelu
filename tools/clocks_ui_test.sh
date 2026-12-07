#!/bin/bash
# Wakelu: JVM tests for the PURE Timer / Stopwatch tab models
# Usage: bash tools/clocks_ui_test.sh (from the tree root; toolchain from tools/env.sh). Exit 0 = all passed.
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source "$ROOT/tools/env.sh"
J="$ROOT/app/src/main/java/com/lulabs/wakelu"
FILES=("$J/engine"/*.kt "$J/data/StoreData.kt" "$J/data/AppSettings.kt" "$J/backup"/*.kt "$J/daysoff"/*.kt
       "$J/quickadd"/*.kt "$J/clocks/timer"/*.kt "$J/clocks/ui/timer"/*Model.kt "$J/clocks/ui/stopwatch"/*Model.kt)
MAIN="com.lulabs.wakelu.test.clocks.ui.MainKt"
OUT="$ROOT/build-jvm/clocks-ui"; rm -rf "$OUT/classes"; mkdir -p "$OUT/classes" "$OUT/results"
SRCS=()
for f in "${FILES[@]}" "$ROOT/test/jvm/clocks_ui"/*.kt; do [ -f "$f" ] && SRCS+=("$f"); done
if grep -l '^import android\.\|^import org\.json' "${SRCS[@]}" 2>/dev/null; then echo "FAIL: android/org.json import in a pure source (above)"; exit 3; fi
ls "$J/clocks/ui/timer"/*Model.kt "$J/clocks/ui/stopwatch"/*Model.kt >/dev/null 2>&1 || { echo "FAIL: no clocks/ui/*/*Model.kt in this tree"; exit 3; }
echo "host $(hostname) module clocks-ui compiling ${#SRCS[@]} files"
T=$(date +%s)
nice -n 10 "$KOTLINC" $KJ "${SRCS[@]}" -classpath "$ANNOT" -jvm-target 1.8 -d "$OUT/classes" > "$OUT/kotlinc.log" 2>&1
rc=$?
grep -E 'error:|warning:' "$OUT/kotlinc.log" | sed "s#$ROOT/##" | head -80
[ $rc -eq 0 ] || { echo "FAIL: kotlinc rc=$rc"; exit 1; }
echo "kotlinc $(( $(date +%s) - T )) s"
T=$(date +%s)
java -Xmx700m -cp "$OUT/classes:$KSTDLIB" "$MAIN" "$OUT/results" "$@"
rc=$?
echo "run $(( $(date +%s) - T )) s"
[ $rc -eq 0 ] && echo "CLOCKS ui TESTS OK" || { echo "CLOCKS ui TESTS FAILED rc=$rc"; exit 1; }

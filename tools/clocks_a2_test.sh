#!/bin/bash
# Wakelu: JVM tests for lane A2's PURE files
# Usage: bash tools/clocks_a2_test.sh (from the tree root; toolchain from tools/env.sh). Exit 0 = all passed.
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source "$ROOT/tools/env.sh"
J="$ROOT/app/src/main/java/com/lulabs/wakelu"
FILES=("$J/engine"/*.kt "$J/data/StoreData.kt" "$J/data/AppSettings.kt" "$J/backup"/*.kt "$J/daysoff"/*.kt
       "$J/quickadd"/*.kt "$J/clocks/timer"/*.kt "$J/clocks/rt/ClocksBackupCore.kt" "$J/clocks/rt/QuickTimerModel.kt")
MAIN="com.lulabs.wakelu.test.clocks.a2.MainKt"
OUT="$ROOT/build-jvm/clocks-a2"; rm -rf "$OUT/classes"; mkdir -p "$OUT/classes" "$OUT/results"
SRCS=()
for f in "${FILES[@]}" "$ROOT/test/jvm/clocks_a2"/*.kt; do [ -f "$f" ] && SRCS+=("$f"); done
if grep -l '^import android\.\|^import org\.json' "${SRCS[@]}" 2>/dev/null; then echo "FAIL: android/org.json import in a pure source (above)"; exit 3; fi
for f in "$J/clocks/rt/ClocksBackupCore.kt" "$J/clocks/rt/QuickTimerModel.kt" "$J/clocks/timer/TimerPhrase.kt" "$J/clocks/timer/ClocksCodec.kt"; do
  [ -f "$f" ] || { echo "FAIL: missing $f in this tree"; exit 3; }
done
echo "host $(hostname) module clocks-a2 compiling ${#SRCS[@]} files"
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
[ $rc -eq 0 ] && echo "CLOCKS a2 TESTS OK" || { echo "CLOCKS a2 TESTS FAILED rc=$rc"; exit 1; }

#!/bin/bash
# Wakelu: JVM tests for the PURE runtime rules in clocks/rt (no android.*, no org.json)
# Usage: bash tools/clocks_rt_test.sh (from the tree root; toolchain from tools/env.sh). Exit 0 = all passed.
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source "$ROOT/tools/env.sh"
J="$ROOT/app/src/main/java/com/lulabs/wakelu"
RT_PURE=(ClocksTypes RtCodes RtDoc RtOps TimerNotifPlan RingPlan TimerIntentRules RingButtonPlan)   # +RingButtonPlan: 1.0 FXA
FILES=("$J/engine"/*.kt "$J/data/StoreData.kt" "$J/data/AppSettings.kt" "$J/backup"/*.kt "$J/daysoff"/*.kt
       "$J/quickadd"/*.kt "$J/clocks/timer"/*.kt)
for f in "${RT_PURE[@]}"; do FILES+=("$J/clocks/rt/$f.kt"); done
MAIN="com.lulabs.wakelu.test.clocks.rt.MainKt"
OUT="$ROOT/build-jvm/clocks-rt"; rm -rf "$OUT/classes"; mkdir -p "$OUT/classes" "$OUT/results"
SRCS=()
for f in "${FILES[@]}" "$ROOT/test/jvm/clocks_rt"/*.kt; do [ -f "$f" ] && SRCS+=("$f"); done
for f in "${RT_PURE[@]}"; do [ -f "$J/clocks/rt/$f.kt" ] || { echo "FAIL: missing pure source clocks/rt/$f.kt"; exit 3; }; done
if grep -l '^import android\.\|^import org\.json' "${SRCS[@]}" 2>/dev/null; then echo "FAIL: android/org.json import in a pure source (above)"; exit 3; fi
echo "host $(hostname) module clocks-rt compiling ${#SRCS[@]} files"
T=$(date +%s)
nice -n 10 "$KOTLINC" $KJ "${SRCS[@]}" -classpath "$ANNOT" -jvm-target 1.8 -d "$OUT/classes" > "$OUT/kotlinc.log" 2>&1
rc=$?
grep -E 'error:|warning:' "$OUT/kotlinc.log" | sed "s#$ROOT/##" | head -80
[ $rc -eq 0 ] || { echo "FAIL: kotlinc rc=$rc"; exit 1; }
echo "kotlinc $(( $(date +%s) - T )) s"
java -Xmx700m -Dwakelu.root="$ROOT" -cp "$OUT/classes:$KSTDLIB" "$MAIN" "$OUT/results" "$@"
rc=$?
[ $rc -eq 0 ] && echo "CLOCKS RT TESTS OK" || { echo "CLOCKS RT TESTS FAILED rc=$rc"; exit 1; }

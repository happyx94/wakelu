#!/usr/bin/env bash
# Wakelu: JVM tests for the PURE rules the fixes added or changed, remote only via
# Usage: bash tools/v10_fxr_test.sh (from the tree root; toolchain from tools/env.sh). Exit 0 = all passed.
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source "$ROOT/tools/env.sh"
J="$ROOT/app/src/main/java/com/lulabs/wakelu"
RT_PURE=(ClocksTypes RtCodes RtDoc RtOps TimerNotifPlan RingPlan TimerIntentRules RingButtonPlan OvertimeFit)
FILES=("$J/engine"/*.kt "$J/data/StoreData.kt" "$J/data/AppSettings.kt" "$J/backup"/*.kt "$J/daysoff"/*.kt
       "$J/quickadd"/*.kt "$J/clocks/timer"/*.kt "$J/alarm/EventGuards.kt")
for f in "${RT_PURE[@]}"; do FILES+=("$J/clocks/rt/$f.kt"); done
MAIN="com.lulabs.wakelu.test.v10fxr.MainKt"
OUT="$ROOT/build-jvm/v10-fxr"; rm -rf "$OUT/classes"; mkdir -p "$OUT/classes" "$OUT/results"
SRCS=()
for f in "${FILES[@]}" "$ROOT/test/jvm/v10_fxr"/*.kt; do [ -f "$f" ] && SRCS+=("$f"); done
for f in "${RT_PURE[@]}"; do [ -f "$J/clocks/rt/$f.kt" ] || { echo "FAIL: missing pure source clocks/rt/$f.kt"; exit 3; }; done
[ -f "$J/alarm/EventGuards.kt" ] || { echo "FAIL: missing alarm/EventGuards.kt"; exit 3; }
if grep -l '^import android\.\|^import org\.json' "${SRCS[@]}" 2>/dev/null; then echo "FAIL: android/org.json import in a pure source (above)"; exit 3; fi
echo "host $(hostname) module v10-fxr compiling ${#SRCS[@]} files"
T=$(date +%s)
nice -n 10 "$KOTLINC" $KJ "${SRCS[@]}" -classpath "$ANNOT" -jvm-target 1.8 -d "$OUT/classes" > "$OUT/kotlinc.log" 2>&1
rc=$?
grep -E 'error:|warning:' "$OUT/kotlinc.log" | sed "s#$ROOT/##" | head -80
[ $rc -eq 0 ] || { echo "FAIL: kotlinc rc=$rc"; exit 1; }
echo "kotlinc $(( $(date +%s) - T )) s"
java -Xmx700m -Dwakelu.root="$ROOT" -cp "$OUT/classes:$KSTDLIB" "$MAIN" "$OUT/results" "$@"
rc=$?
[ $rc -eq 0 ] && echo "V10 FXR TESTS OK" || { echo "V10 FXR TESTS FAILED rc=$rc"; exit 1; }

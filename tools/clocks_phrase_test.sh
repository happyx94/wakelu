#!/bin/bash
# Wakelu: JVM tests for the PURE quick-add timer phrases (clocks/timer/TimerPhrase*.kt), remote
# Usage: bash tools/clocks_phrase_test.sh (from the tree root; toolchain from tools/env.sh). Exit 0 = all passed.
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source "$ROOT/tools/env.sh"
J="$ROOT/app/src/main/java/com/lulabs/wakelu"
FILES=("$J/engine"/*.kt "$J/quickadd"/*.kt "$J/clocks/timer"/TimerPhrase*.kt "$ROOT/test/jvm/quickadd"/*.kt)
MAIN="com.lulabs.wakelu.test.clocks.phrase.MainKt"
OUT="$ROOT/build-jvm/clocks-phrase"; rm -rf "$OUT/classes"; mkdir -p "$OUT/classes" "$OUT/results"
SRCS=()
for f in "${FILES[@]}" "$ROOT/test/jvm/clocks_phrase"/*.kt; do [ -f "$f" ] && SRCS+=("$f"); done
if grep -l '^import android\.\|^import org\.json' "${SRCS[@]}" 2>/dev/null; then echo "FAIL: android/org.json import in a pure source (above)"; exit 3; fi
ls "$J/clocks/timer"/TimerPhrase*.kt >/dev/null 2>&1 || { echo "FAIL: no clocks/timer/TimerPhrase*.kt in this tree"; exit 3; }
echo "host $(hostname) module clocks-phrase compiling ${#SRCS[@]} files"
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
[ $rc -eq 0 ] && echo "CLOCKS phrase TESTS OK" || { echo "CLOCKS phrase TESTS FAILED rc=$rc"; exit 1; }

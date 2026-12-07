#!/bin/bash
# Wakelu: compiles app/.../engine/*.kt + test/jvm/engine/*.kt and runs
# Usage: bash tools/jvm_test.sh (from the tree root; toolchain from tools/env.sh). Exit 0 = all passed.
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source "$ROOT/tools/env.sh"
OUT="$ROOT/build-jvm/engine"; rm -rf "$OUT/classes"; mkdir -p "$OUT/classes" "$OUT/results"
SRCS=()
for f in "$ROOT/app/src/main/java/com/lulabs/wakelu/engine"/*.kt "$ROOT/test/jvm/engine"/*.kt; do [ -f "$f" ] && SRCS+=("$f"); done
if grep -l '^import android\.' "${SRCS[@]}" 2>/dev/null; then echo "FAIL: android import in a pure source (above)"; exit 3; fi
echo "host $(hostname) compiling ${#SRCS[@]} files"
T=$(date +%s)
nice -n 10 "$KOTLINC" $KJ "${SRCS[@]}" -classpath "$ANNOT" -jvm-target 1.8 -d "$OUT/classes" > "$OUT/kotlinc.log" 2>&1
rc=$?
grep -E 'error:|warning:' "$OUT/kotlinc.log" | sed "s#$ROOT/##" | head -80
[ $rc -eq 0 ] || { echo "FAIL: kotlinc rc=$rc"; exit 1; }
echo "kotlinc $(( $(date +%s) - T )) s"
java -Xmx700m -cp "$OUT/classes:$KSTDLIB" com.lulabs.wakelu.test.engine.MainKt "$OUT/results" "$@"
rc=$?
[ $rc -eq 0 ] && echo "JVM TESTS OK" || { echo "JVM TESTS FAILED rc=$rc"; exit 1; }

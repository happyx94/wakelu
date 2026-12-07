#!/bin/bash
# Wakelu Link 0.3 - JVM tests of the pure Link module.
# Usage: bash tools/stage_linkjvm.sh <out-dir> && (cd <out-dir> && bash tools/link_test.sh)
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source "$ROOT/tools/env.sh"
OUT="$ROOT/build-jvm"; rm -rf "$OUT/classes"; mkdir -p "$OUT/classes" "$OUT/results"
SRCS=()
for d in vendor-0.2/engine vendor-0.2/data vendor-0.2/backup vendor-0.2/daysoff src-link test phaseb-src phaseb-test; do
  for f in "$ROOT/$d"/*.kt; do [ -f "$f" ] && SRCS+=("$f"); done
done
if grep -l '^import android\.\|^import org\.json' "${SRCS[@]}" 2>/dev/null; then echo "FAIL: android/org.json import in a pure source (above)"; exit 3; fi
echo "host $(hostname) $(uname -m) compiling ${#SRCS[@]} files (staged tree $(sha256sum < "$ROOT/STAGED.sha256" | cut -c1-16))"
T=$(date +%s)
nice -n 10 "$KOTLINC" $KJ "${SRCS[@]}" -classpath "$ANNOT" -jvm-target 1.8 -d "$OUT/classes" > "$OUT/results/kotlinc.log" 2>&1
rc=$?
grep -E 'error:|warning:' "$OUT/results/kotlinc.log" | sed "s#$ROOT/##" | grep -v "is never used\|Parameter '.*' is never" | head -80
[ $rc -eq 0 ] || { echo "FAIL: kotlinc rc=$rc"; exit 1; }
echo "kotlinc $(( $(date +%s) - T )) s"
[ -f "$ROOT/phaseb-src/LinkHostCore.kt" ] && [ -f "$ROOT/phaseb-test/PhaseBHostCases.kt" ] || { echo "FAIL: phaseb-src/phaseb-test not staged (tools/stage_phaseb.sh)"; exit 3; }
java -Xmx700m -cp "$OUT/classes:$KSTDLIB" com.lulabs.wakelu.test.link.MainKt "$OUT/results" "$ROOT"
rc=$?
java -Xmx700m -cp "$OUT/classes:$KSTDLIB" com.lulabs.wakelu.test.phaseb.PhaseBHostCasesKt "$OUT/results" "$ROOT"
rc2=$?
[ $rc -eq 0 ] && echo "LINK JVM TESTS OK" || echo "LINK JVM TESTS FAILED rc=$rc"
[ $rc2 -eq 0 ] && echo "PHASEB JVM TESTS OK" || echo "PHASEB JVM TESTS FAILED rc=$rc2"
[ $rc -eq 0 ] && [ $rc2 -eq 0 ] || exit 1

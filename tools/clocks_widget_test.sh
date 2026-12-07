#!/bin/bash
# Wakelu: JVM tests of the PURE widget rules (no android.*, no org.json):
# Usage: bash tools/clocks_widget_test.sh (from the tree root; toolchain from tools/env.sh). Exit 0 = all passed.
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source "$ROOT/tools/env.sh"
J="$ROOT/app/src/main/java/com/lulabs/wakelu"
FILES=("$J/engine"/*.kt "$J/data/StoreData.kt" "$J/data/AppSettings.kt" "$J/backup"/*.kt "$J/daysoff"/*.kt
       "$J/quickadd"/*.kt "$J/clocks/timer"/*.kt "$J/clocks/world"/*.kt
       "$J/clocks/widget/ClocksWidgetRules.kt" "$J/clocks/widget/ClocksWidgetContrast.kt")
MAIN="com.lulabs.wakelu.test.clocks.widget.MainKt"
OUT="$ROOT/build-jvm/clocks-widget"; rm -rf "$OUT/classes"; mkdir -p "$OUT/classes" "$OUT/results"
SRCS=()
for f in "${FILES[@]}" "$ROOT/test/jvm/clocks_widget"/*.kt; do [ -f "$f" ] && SRCS+=("$f"); done
if grep -l '^import android\.\|^import org\.json' "${SRCS[@]}" 2>/dev/null; then echo "FAIL: android/org.json import in a pure source (above)"; exit 3; fi
echo "host $(hostname) module clocks-widget compiling ${#SRCS[@]} files"
T=$(date +%s)
nice -n 10 "$KOTLINC" $KJ "${SRCS[@]}" -classpath "$ANNOT" -jvm-target 1.8 -d "$OUT/classes" > "$OUT/kotlinc.log" 2>&1
rc=$?
grep -E 'error:|warning:' "$OUT/kotlinc.log" | sed "s#$ROOT/##" | head -80
[ $rc -eq 0 ] || { echo "FAIL: kotlinc rc=$rc"; exit 1; }
echo "kotlinc $(( $(date +%s) - T )) s"
java -Xmx700m -cp "$OUT/classes:$KSTDLIB" "$MAIN" "$OUT/results" "$ROOT"
rc=$?
[ $rc -eq 0 ] && echo "CLOCKS widget TESTS OK" || { echo "CLOCKS widget TESTS FAILED rc=$rc"; exit 1; }

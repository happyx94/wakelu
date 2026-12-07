#!/bin/bash
# Wakelu: JVM tests for one pure module, compiled against the LIVE engine (app/.../engine/*.kt).
# Usage: bash tools/pure_test.sh (from the tree root; toolchain from tools/env.sh). Exit 0 = all passed.
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source "$ROOT/tools/env.sh"
MOD="${1:?module: quickadd|calendar|data|compat01}"; shift
J="$ROOT/app/src/main/java/com/lulabs/wakelu"
MAIN="com.lulabs.wakelu.test.$MOD.MainKt"
case "$MOD" in
  quickadd) FILES=("$J/quickadd"/*.kt) ;;
  calendar) FILES=("$J/daysoff"/*.kt) ;;
  data)     FILES=("$J/data/StoreData.kt" "$J/data/AppSettings.kt" "$J/backup"/*.kt "$J/daysoff"/*.kt) ;;
  compat01) FILES=(); MAIN="com.lulabs.wakelu.test.engine.MainKt" ;;
  *) echo "unknown module $MOD"; exit 2 ;;
esac
OUT="$ROOT/build-jvm/$MOD"; rm -rf "$OUT/classes"; mkdir -p "$OUT/classes" "$OUT/results"
SRCS=()
for f in "$J/engine"/*.kt; do [ -f "$f" ] && SRCS+=("$f"); done
for f in "${FILES[@]}"; do [ -f "$f" ] && SRCS+=("$f"); done
for f in "$ROOT/test/jvm/$MOD"/*.kt; do [ -f "$f" ] && SRCS+=("$f"); done
if grep -l '^import android\.\|^import org\.json' "${SRCS[@]}" 2>/dev/null; then echo "FAIL: android/org.json import in a pure source (above)"; exit 3; fi
echo "host $(hostname) module $MOD engine=live compiling ${#SRCS[@]} files"
T=$(date +%s)
nice -n 10 "$KOTLINC" $KJ "${SRCS[@]}" -classpath "$ANNOT" -jvm-target 1.8 -d "$OUT/classes" > "$OUT/kotlinc.log" 2>&1
rc=$?
grep -E 'error:|warning:' "$OUT/kotlinc.log" | sed "s#$ROOT/##" | head -80
[ $rc -eq 0 ] || { echo "FAIL: kotlinc rc=$rc"; exit 1; }
echo "kotlinc $(( $(date +%s) - T )) s"
java -Xmx700m -cp "$OUT/classes:$KSTDLIB" "$MAIN" "$OUT/results" "$@"
rc=$?
[ $rc -eq 0 ] && echo "JVM TESTS OK" || { echo "JVM TESTS FAILED rc=$rc"; exit 1; }

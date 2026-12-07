#!/usr/bin/env bash
# Wakelu: run every JVM test suite in sequence (no Gradle, no device). Toolchain from tools/env.sh.
# Usage: bash tools/run_all_tests.sh [--skip-app2]
#   Runs the engine, pure-module, clocks, v10 and Link suites, then (unless --skip-app2) tools/check.sh all
#   followed by the app2 + c2 suites that need the compiled app classes.
#   SUITES=engine,data,...  runs only the named suites. Prints one line per suite and exits non-zero if any failed.
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"; cd "$ROOT"
OUT="$ROOT/build-jvm/all"; rm -rf "$OUT"; mkdir -p "$OUT"
declare -a NAMES CMDS
add() { NAMES+=("$1"); CMDS+=("$2"); }
add engine   "bash tools/jvm_test.sh 6000 20261108 all"
add compat01 "bash tools/pure_test.sh compat01 6000 20261108"
add data     "bash tools/pure_test.sh data"
add calendar "bash tools/pure_test.sh calendar"
add quickadd "bash tools/pure_test.sh quickadd"
add c-timer  "bash tools/clocks_test.sh timer"
add c-world  "bash tools/clocks_test.sh world"
add c-backup "bash tools/clocks_test.sh backup"
for r in clocks_phrase clocks_rt clocks_ui clocks_world_ui clocks_widget clocks_bed clocks_a2; do
  [ -f "tools/${r}_test.sh" ] && add "${r/clocks_/c-}" "bash tools/${r}_test.sh"
done
for f in tools/v10_*_test.sh; do b=$(basename "$f" _test.sh); add "v10-${b#v10_}" "bash $f"; done
LT="$(mktemp -d)"; trap 'rm -rf "$LT"' EXIT   # stage_linkjvm refuses an out-dir inside the tree
add link "bash tools/stage_linkjvm.sh $LT/linkjvm && (cd $LT/linkjvm && bash tools/link_test.sh; rc=\$?; cp -r build-jvm $OUT/linkjvm-logs 2>/dev/null; exit \$rc)"
if [ "${1:-}" != "--skip-app2" ]; then
  add check "bash tools/check.sh all"
  add app2  "bash tools/app2_test.sh all"
  add c-c2  "bash tools/c2_test.sh all"
fi
want() { [ -z "${SUITES:-}" ] && return 0; case ",$SUITES,"  in *",$1,"*) return 0 ;; esac; return 1; }
fail=0; n=0
for i in "${!NAMES[@]}"; do
  s="${NAMES[$i]}"; want "$s" || continue; n=$((n+1))
  bash -c "${CMDS[$i]}" > "$OUT/$s.log" 2>&1 </dev/null; rc=$?
  [ $rc -eq 0 ] || fail=$((fail+1))
  printf '%-14s rc=%d  %s\n' "$s" "$rc" "$(grep -E 'RESULT|passed=|failures=|TESTS OK|FAILED|TOTAL|checks, |OK$' "$OUT/$s.log" | grep -v warning: | tail -2 | tr '\n' ' ' | cut -c1-160)"
done
echo "suites: $n, failed: $fail (logs: build-jvm/all/)"
[ $fail -eq 0 ]

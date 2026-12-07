#!/usr/bin/env bash
# Wakelu: aapt2 + kotlinc against android.jar (tools/env.sh).
# Usage: bash tools/check.sh [tag]   DB_FILTER=<path substring> limits printed errors. Exit 0 = the tree compiles.
# Output: build-manual/check-<tag>/ (classes.jar is used by tools/app2_test.sh and tools/c2_test.sh).
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source "$ROOT/tools/env.sh"
TAG="${1:-check}"; [[ "$TAG" =~ ^[a-z0-9_-]+$ ]] || { echo "bad tag"; exit 2; }
D="build-manual/check-$TAG"; B="$ROOT/$D"
PROJ="$ROOT/app/src/main"
rm -rf "$B"; mkdir -p "$B/compiled" "$B/gen" "$B/sdk"
# 1.0 FXR (CODE S7): aapt2 + the tree hash come from tools/tree_hash.sh, shared with suites10.sh's stale-jar gate
# (tree_rjava also does CODE S2's `mkdir -p app/src/main/assets`, which git can't carry)
source "$ROOT/tools/tree_hash.sh"
tree_rjava "$ROOT" "$B"; ARC=$?
[ $ARC -eq 1 ] && { cat "$B/aapt2.log"; echo "AAPT2 COMPILE FAILED"; exit 1; }
[ $ARC -eq 0 ] || { cat "$B/aapt2.log"; echo "AAPT2 LINK FAILED"; exit 1; }
grep -v '^$' "$B/aapt2.log" | grep -vi "warn: .*is not a valid" | head -20 || true
RJ="$B/gen/$PKG_PATH/R.java"
cp "$ANDROID_JAR" "$B/sdk/android.jar"
AJ_SHA=$(sha256sum "$ANDROID_JAR" | cut -c1-64)
mapfile -t SRCS < <(cd "$ROOT" && find app/src/main/java -name '*.kt' | LC_ALL=C sort)
TREE=$(tree_hash "$ROOT" "$RJ")
echo "aapt2 OK; ${#SRCS[@]} kotlin files; tree $TREE"
{
  mkdir -p "$B/classes"; ABS=(); for f in "${SRCS[@]}"; do ABS+=("$ROOT/$f"); done
  nice -n 5 "$KOTLINC" $KJ "${ABS[@]}" "$RJ" -classpath "$ANDROID_JAR:$ANNOT" -jvm-target 1.8 -d "$B/classes" > "$B/kotlinc.log" 2>&1
  RC=$?
  grep -E 'error:' "$B/kotlinc.log" | sed "s#$ROOT/##" | grep -F -- "${DB_FILTER:-}" | head -150
  [ $RC -eq 0 ] && (cd "$B/classes" && jar cf "$B/classes.jar" .) && echo "$TREE" > "$B/classes.tree" && echo "CHECK OK"
  exit $RC
}

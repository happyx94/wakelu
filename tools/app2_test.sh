#!/bin/bash
# Wakelu: compile + run test/app2/App2Test.kt
# Usage: bash tools/app2_test.sh (from the tree root; toolchain from tools/env.sh). Exit 0 = all passed.
set -uo pipefail
ROOT="$(pwd)"
source "$ROOT/tools/env.sh"
TAG="${1:?check tag}"; [[ "$TAG" =~ ^[a-z0-9_-]+$ ]] || { echo "bad tag"; exit 2; }
CJ="$ROOT/build-manual/check-$TAG/classes.jar"
[ -f "$CJ" ] || { echo "NO classes.jar (run tools/check.sh $TAG first)"; exit 2; }
echo "classes.jar sha256 $(sha256sum "$CJ" | cut -c1-16)"
OUT="$(mktemp -d)"
"$KOTLINC" $KJ -cp "$CJ:$ANDROID_JAR:$ANNOT" test/app2/App2Test.kt -include-runtime -d "$OUT/t.jar" 2>&1 | grep -v "^warning" | head -40
[ -f "$OUT/t.jar" ] || { echo "COMPILE FAILED"; exit 1; }
"$JAVA_HOME/bin/java" -cp "$OUT/t.jar:$CJ:$ANDROID_JAR" App2TestKt
RC=$?
rm -rf "$OUT"
exit $RC

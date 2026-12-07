#!/bin/bash
# Wakelu 1.1 code-review fixes
# Usage: bash tools/v10_crfix_test.sh (from the tree root; toolchain from tools/env.sh). Exit 0 = all passed.
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
mkdir -p build-jvm/v10-crfix/results
echo "host $(hostname) $(python3 --version 2>&1)"
python3 tools/v10_crfix_test.py > build-jvm/v10-crfix/results/summary.txt 2>&1
rc=$?
cat build-jvm/v10-crfix/results/summary.txt
[ $rc -eq 0 ] && echo "V10 CRFIX TESTS OK" || { echo "V10 CRFIX TESTS FAILED rc=$rc"; exit 1; }

#!/bin/bash
# Wakelu: layout + source witnesses, the composed
# Usage: bash tools/v10_rowsw_test.sh (from the tree root; toolchain from tools/env.sh). Exit 0 = all passed.
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
mkdir -p build-jvm/v10-rowsw/results
echo "host $(hostname) $(python3 --version 2>&1)"
python3 tools/v10_rowsw_test.py > build-jvm/v10-rowsw/results/summary.txt 2>&1
rc=$?
cat build-jvm/v10-rowsw/results/summary.txt
[ $rc -eq 0 ] && echo "V10 ROWSW TESTS OK" || { echo "V10 ROWSW TESTS FAILED rc=$rc"; exit 1; }

#!/bin/bash
# Wakelu: source / resource witnesses for the Alarms s/m/l, Next 1x1/2x1/2x2 and
# Usage: bash tools/v10_wa_test.sh (from the tree root; toolchain from tools/env.sh). Exit 0 = all passed.
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
echo "host $(hostname) $(python3 --version 2>&1)"
python3 tools/v10_wa_test.py
rc=$?
[ $rc -eq 0 ] && echo "V10 WA TESTS OK" || { echo "V10 WA TESTS FAILED rc=$rc"; exit 1; }

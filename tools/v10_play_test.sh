#!/bin/bash
# Wakelu: Play flavor tests (python only, no kotlinc)
# Usage: bash tools/v10_play_test.sh (from the tree root; toolchain from tools/env.sh). Exit 0 = all passed.
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
echo "host $(hostname) $(python3 --version 2>&1)"
python3 tools/v10_play_test.py
rc=$?
[ $rc -eq 0 ] && echo "V10 PLAY TESTS OK" || { echo "V10 PLAY TESTS FAILED rc=$rc"; exit 1; }

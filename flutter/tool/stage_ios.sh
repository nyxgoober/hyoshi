#!/usr/bin/env bash
# Flattens the core into flutter/build/ios-python, the app folder serious_python packages.
set -euo pipefail
cd "$(dirname "$0")/.."
OUT=build/ios-python
rm -rf "$OUT" && mkdir -p "$OUT"
cp -r ../core/hyoshi ../core/gs6_api.py ../core/upstream/*.py ../core/upstream/bases ../core/shims/*.py "$OUT/"
printf 'from hyoshi.ios import main\n\nmain()\n' > "$OUT/main.py"

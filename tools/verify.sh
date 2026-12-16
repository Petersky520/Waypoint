#!/usr/bin/env bash
# Run from any directory. Machine-readable summary is written to build/verification.json.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build
rm -f build/verification.json
"${GRADLE_BIN:-./gradlew}" "$@" :app:assembleDebug :app:testDebugUnitTest :sandbox:testDebugUnitTest \
  :app:lintDebug :sandbox:lintDebug :probe:lintDebug
if [[ "${RUN_UI:-0}" == 1 ]]; then
  python3 tests/ui.py
fi
python3 tools/check_apk.py

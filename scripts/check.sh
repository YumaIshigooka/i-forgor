#!/usr/bin/env bash
# Run the same checks as CI, locally. Usage: scripts/check.sh [extra gradle args]
set -euo pipefail
cd "$(dirname "$0")/.."
exec ./gradlew lintDebug testDebugUnitTest assembleDebug "$@"

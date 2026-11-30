#!/bin/sh
set -eu
# long: 构建入口固定到本工程，避免从相邻仓库误执行 wrapper 或遗漏回归检查。
TASK_ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
cd "$TASK_ROOT"
exec sh ./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug "$@"

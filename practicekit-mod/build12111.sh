#!/bin/bash
# Build the isolated stable Minecraft 1.21.11 target.
set -euo pipefail
ROOT=$(cd "$(dirname "$0")" && pwd)
export GRADLE_USER_HOME="$ROOT/.gradle-user-home"
cd "$ROOT"
./gradlew -p versions/1.21.11 build --no-daemon -q
ls versions/1.21.11/build/libs

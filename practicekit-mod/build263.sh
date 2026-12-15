#!/bin/bash
# Kept for old instructions: the 26.3 jar now comes from the shared multi-version build (tools/mcver/build.sh).
exec "$(cd "$(dirname "$0")" && pwd)/../tools/mcver/build.sh" "$(cd "$(dirname "$0")" && pwd)" 26.3

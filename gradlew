#!/bin/sh
# BuildDesk launches "sh gradlew --no-daemon assembleDebug" from the repository root.
set -eu
cd "$(dirname "$0")/android"
exec sh ./gradlew "$@"

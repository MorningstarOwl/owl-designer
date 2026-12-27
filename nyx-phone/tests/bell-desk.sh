#!/bin/bash
# Desk test for the crash-safe alarm list: no Android SDK or phone needed.
set -euo pipefail
cd "$(dirname "$0")/.."
JAVA_HOME=${JAVA_HOME:-$(ls -d "$HOME"/.local/jdk/jdk-21* 2>/dev/null | head -1)}
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
"$JAVA_HOME/bin/javac" -encoding UTF-8 -d "$OUT" app/src/house/owl/nyx/brain/SafeFile.java tests/BellMain.java
"$JAVA_HOME/bin/java" -cp "$OUT" house.owl.nyx.brain.BellMain

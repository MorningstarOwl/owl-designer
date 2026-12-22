#!/bin/bash
# Desk tests for the accelerometer posture classifier: no Android SDK or phone needed.
set -euo pipefail
cd "$(dirname "$0")/.."
JAVA_HOME=${JAVA_HOME:-$(ls -d "$HOME"/.local/jdk/jdk-21* 2>/dev/null | head -1)}
JAVAC=$JAVA_HOME/bin/javac
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
"$JAVAC" -encoding UTF-8 -d "$OUT" \
    app/src/house/owl/nyx/face/Posture.java \
    tests/PostureMain.java
"$JAVA_HOME/bin/java" -cp "$OUT" PostureMain